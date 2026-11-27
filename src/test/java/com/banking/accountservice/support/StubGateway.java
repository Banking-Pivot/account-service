package com.banking.accountservice.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Stand-in for the API Gateway in front of Customer Service, Credit Service, Product Service and
 * Auth Service.
 *
 * <p>{@code POST /api/v1/auth/service-token} answers like Auth Service: 200 with a new token for
 * the client ID and secret of Account Service, 401 with code INVALID_CLIENT for anything else. The
 * other routes answer 401 with code UNAUTHORIZED to a call without one of the tokens issued here
 * and still valid, as the real Gateway does. Tokens outlive {@link #reset()}: the service keeps the
 * one it has from one test to the next.
 *
 * <p>{@code GET /api/v1/customers/{id}} answers like {@code customer-api.yml}: 200 with the full
 * CustomerResponse (extra fields included) or 404 with code CUSTOMER_NOT_FOUND. {@code GET
 * /api/v1/credits} answers the two calls {@code CreditServiceClient} makes, both with customerId
 * (400 otherwise): with type=CREDIT_CARD and status=ACTIVE it returns a credit page whose
 * totalElements is 1 for a card holder and 0 for any other customer; with overdue=true, a page
 * whose totalElements is 1 for a customer with overdue debt and 0 for any other. {@code GET
 * /api/v1/products/{code}} answers like {@code product-api.yml}: 200 with the full ProductResponse
 * or 404 with code PRODUCT_NOT_FOUND. It starts every test with the five products of the bank,
 * ACTIVE, which a test can rewrite, retire or remove. Faults per route simulate a failing, slow or
 * misrouted dependency.
 */
public final class StubGateway {

  public static final String CUSTOMERS = "/api/v1/customers";
  public static final String CREDITS = "/api/v1/credits";
  public static final String PRODUCTS = "/api/v1/products";
  public static final String SERVICE_TOKEN = "/api/v1/auth/service-token";

  /** Secret of the client account-service; the tests store it in Vault. */
  public static final String CLIENT_SECRET = "account-service-test-secret";

  /** Lifetime of every token issued here, in seconds. */
  public static final long TOKEN_LIFETIME = 3600;

  private static final String PERSONAL =
      "{\"customerTypes\":[\"PERSONAL\"],\"requiresCreditCard\":false}";

  /** The catalog the bank starts with: the terms of the default products of Product Service. */
  private static final Map<String, String> DEFAULT_PRODUCTS =
      Map.of(
          "SAVINGS",
              product(
                  "SAVINGS",
                  "SAVINGS",
                  PERSONAL,
                  """
                  {"openingMinimum":{"PEN":0.00,"USD":0.00},"freeMonthlyMovements":5,\
                  "movementFee":{"PEN":2.50,"USD":0.75},"monthlyMovementLimit":10}\
                  """),
          "VIP_SAVINGS",
              product(
                  "VIP_SAVINGS",
                  "SAVINGS",
                  "{\"customerTypes\":[\"PERSONAL\"],\"requiredProfile\":\"VIP\",\"requiresCreditCard\":true}",
                  """
                  {"openingMinimum":{"PEN":1000.00,"USD":300.00},"freeMonthlyMovements":10,\
                  "movementFee":{"PEN":1.50,"USD":0.50},"monthlyMovementLimit":20,\
                  "minimumDailyAverageBalance":{"PEN":1000.00,"USD":300.00}}\
                  """),
          "CHECKING",
              product(
                  "CHECKING",
                  "CHECKING",
                  "{\"customerTypes\":[\"PERSONAL\",\"BUSINESS\"],\"requiresCreditCard\":false}",
                  """
                  {"openingMinimum":{"PEN":0.00,"USD":0.00},"freeMonthlyMovements":20,\
                  "movementFee":{"PEN":1.00,"USD":0.30},"monthlyMaintenanceFee":{"PEN":12.00,"USD":4.00}}\
                  """),
          "SME_CHECKING",
              product(
                  "SME_CHECKING",
                  "CHECKING",
                  "{\"customerTypes\":[\"BUSINESS\"],\"requiredProfile\":\"SME\",\"requiresCreditCard\":true}",
                  """
                  {"openingMinimum":{"PEN":0.00,"USD":0.00},"freeMonthlyMovements":50,\
                  "movementFee":{"PEN":0.80,"USD":0.25}}\
                  """),
          "FIXED_TERM",
              product(
                  "FIXED_TERM",
                  "FIXED_TERM",
                  PERSONAL,
                  """
                  {"openingMinimum":{"PEN":1000.00,"USD":300.00},"freeMonthlyMovements":1,\
                  "movementFee":{"PEN":0.00,"USD":0.00},"operationDayOfMonth":15}\
                  """));

  private final HttpServer server;
  private final Map<UUID, Customer> customers = new ConcurrentHashMap<>();
  private final Set<UUID> cardHolders = ConcurrentHashMap.newKeySet();
  private final Set<UUID> overdueDebtors = ConcurrentHashMap.newKeySet();
  private final AtomicInteger cardQueries = new AtomicInteger();
  private final AtomicInteger overdueQueries = new AtomicInteger();
  private final AtomicInteger documents = new AtomicInteger(10_000_000);
  private final Map<String, String> products = new ConcurrentHashMap<>(DEFAULT_PRODUCTS);
  private final Map<String, Fault> faults = new ConcurrentHashMap<>();
  private final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
  private final Map<String, List<String>> correlationIds = new ConcurrentHashMap<>();

  private final Map<String, List<String>> authorizations = new ConcurrentHashMap<>();
  private final Set<String> validTokens = ConcurrentHashMap.newKeySet();
  private final AtomicInteger issuedTokens = new AtomicInteger();

  private StubGateway() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
    server.setExecutor(Executors.newCachedThreadPool());
    server.createContext("/", this::handle);
    server.start();
  }

  public static StubGateway start() {
    return new StubGateway();
  }

  /** Every token issued so far stops being accepted, as when Auth Service changes its key. */
  public void revokeTokens() {
    validTokens.clear();
  }

  /** Tokens issued since the stub started. */
  public int tokensIssued() {
    return issuedTokens.get();
  }

  /** The Authorization header of every call received on the route; "null" when it had none. */
  public List<String> authorizations(String route) {
    return List.copyOf(authorizations.getOrDefault(route, List.of()));
  }

  public String url() {
    return "http://localhost:" + server.getAddress().getPort();
  }

  /** Registers a customer and returns its ID. */
  public UUID addCustomer(String type, String profile, boolean active) {
    UUID id = UUID.randomUUID();
    customers.put(
        id,
        new Customer(
            type,
            profile,
            active ? "ACTIVE" : "INACTIVE",
            String.valueOf(documents.incrementAndGet())));
    return id;
  }

  public void deactivate(UUID customerId) {
    customers.computeIfPresent(
        customerId,
        (id, customer) ->
            new Customer(
                customer.type(), customer.profile(), "INACTIVE", customer.documentNumber()));
  }

  /** Customer Service no longer knows the customer: 404 with code CUSTOMER_NOT_FOUND. */
  public void removeCustomer(UUID customerId) {
    customers.remove(customerId);
  }

  /** Number of the identity document of the customer; its type is always DNI. */
  public String documentNumberOf(UUID customerId) {
    return customers.get(customerId).documentNumber();
  }

  /** The customer is answered without identity document, which is outside the contract. */
  public void removeDocument(UUID customerId) {
    customers.computeIfPresent(
        customerId,
        (id, customer) ->
            new Customer(customer.type(), customer.profile(), customer.status(), null));
  }

  public void giveCreditCard(UUID customerId) {
    cardHolders.add(customerId);
  }

  /** The customer has a credit with debt past its due date. */
  public void giveOverdueDebt(UUID customerId) {
    overdueDebtors.add(customerId);
  }

  /** The customer paid: none of its credits is overdue any more. */
  public void clearOverdueDebt(UUID customerId) {
    overdueDebtors.remove(customerId);
  }

  /** Calls that asked for the active credit cards of a customer. */
  public int cardQueries() {
    return cardQueries.get();
  }

  /** Calls that asked for the overdue credits of a customer. */
  public int overdueQueries() {
    return overdueQueries.get();
  }

  /** Rewrites the JSON the catalog answers for a product, for example a fee or who can open it. */
  public void changeProduct(String code, UnaryOperator<String> change) {
    String changed = change.apply(products.get(code));
    if (changed.equals(products.get(code))) {
      throw new IllegalArgumentException("The change did not alter product " + code + ".");
    }
    products.put(code, changed);
  }

  /** The bank stops offering the product; the catalog keeps answering with its terms. */
  public void retireProduct(String code) {
    changeProduct(code, json -> json.replace("\"status\":\"ACTIVE\"", "\"status\":\"RETIRED\""));
  }

  /** The catalog no longer knows the product: 404 with code PRODUCT_NOT_FOUND. */
  public void removeProduct(String code) {
    products.remove(code);
  }

  /** Every call to the route answers this status with a JSON body without a code. */
  public void fail(String route, int status) {
    faults.put(route, new Fault(status, Duration.ZERO, null));
  }

  /** The next {@code times} calls to the route answer this status; the ones after, normally. */
  public void failTimes(String route, int status, int times) {
    faults.put(route, new Fault(status, Duration.ZERO, new AtomicInteger(times)));
  }

  /** Every call to the route waits before answering normally. */
  public void delay(String route, Duration delay) {
    faults.put(route, new Fault(0, delay, null));
  }

  /** The route answers normally again. */
  public void recover(String route) {
    faults.remove(route);
  }

  /** The Gateway has no route: 404 in the Gateway's own format, without CUSTOMER_NOT_FOUND. */
  public void misroute(String route) {
    fail(route, 404);
  }

  public int calls(String route) {
    AtomicInteger count = calls.get(route);
    return count == null ? 0 : count.get();
  }

  /** The X-Correlation-ID of every call received on the route; "null" when a call had none. */
  public List<String> correlationIds(String route) {
    return List.copyOf(correlationIds.getOrDefault(route, List.of()));
  }

  public void reset() {
    customers.clear();
    cardHolders.clear();
    overdueDebtors.clear();
    cardQueries.set(0);
    overdueQueries.set(0);
    products.clear();
    products.putAll(DEFAULT_PRODUCTS);
    faults.clear();
    calls.clear();
    correlationIds.clear();
    authorizations.clear();
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      String path = exchange.getRequestURI().getPath();
      String route =
          Stream.of(CUSTOMERS, CREDITS, PRODUCTS, SERVICE_TOKEN)
              .filter(path::startsWith)
              .findFirst()
              .orElse(path);
      String authorization = exchange.getRequestHeaders().getFirst("Authorization");
      calls.computeIfAbsent(route, key -> new AtomicInteger()).incrementAndGet();
      correlationIds
          .computeIfAbsent(route, key -> new CopyOnWriteArrayList<>())
          .add(String.valueOf(exchange.getRequestHeaders().getFirst("X-Correlation-ID")));
      authorizations
          .computeIfAbsent(route, key -> new CopyOnWriteArrayList<>())
          .add(String.valueOf(authorization));
      if (!route.equals(SERVICE_TOKEN) && !isAuthorized(authorization)) {
        exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer");
        respond(
            exchange,
            401,
            "{\"code\":\"UNAUTHORIZED\",\"message\":\"A valid access token is required.\"}");
        return;
      }

      Fault fault = faults.get(route);
      if (fault != null && fault.applies()) {
        sleep(fault.delay());
        if (fault.status() > 0) {
          respond(
              exchange,
              fault.status(),
              "{\"timestamp\":\"2026-11-16T15:00:00Z\",\"status\":"
                  + fault.status()
                  + ",\"error\":\"Gateway error\",\"path\":\""
                  + path
                  + "\"}");
          return;
        }
      }
      if (route.equals(CUSTOMERS)) {
        customer(exchange, path.substring(CUSTOMERS.length() + 1));
      } else if (route.equals(CREDITS)) {
        credits(exchange);
      } else if (route.equals(PRODUCTS)) {
        product(exchange, path.substring(PRODUCTS.length() + 1));
      } else if (route.equals(SERVICE_TOKEN)) {
        serviceToken(exchange);
      } else {
        respond(exchange, 404, "{\"status\":404,\"error\":\"Not Found\"}");
      }
    } catch (IOException clientGone) {
      // The caller timed out and closed the connection; nothing to answer.
    }
  }

  private boolean isAuthorized(String authorization) {
    return authorization != null
        && authorization.startsWith("Bearer ")
        && validTokens.contains(authorization.substring("Bearer ".length()));
  }

  private void serviceToken(HttpExchange exchange) throws IOException {
    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    boolean known =
        "POST".equals(exchange.getRequestMethod())
            && body.contains("\"clientId\":\"account-service\"")
            && body.contains("\"clientSecret\":\"" + CLIENT_SECRET + "\"");
    if (!known) {
      respond(
          exchange,
          401,
          "{\"code\":\"INVALID_CLIENT\",\"message\":\"The client credentials are not valid.\"}");
      return;
    }
    String token = "stub-token-" + issuedTokens.incrementAndGet();
    validTokens.add(token);
    respond(
        exchange,
        200,
        "{\"accessToken\":\""
            + token
            + "\",\"tokenType\":\"Bearer\",\"expiresIn\":"
            + TOKEN_LIFETIME
            + ",\"roles\":[\"SERVICE\"]}");
  }

  private void customer(HttpExchange exchange, String rawId) throws IOException {
    Customer customer = customers.get(UUID.fromString(rawId));
    if (customer == null) {
      respond(
          exchange,
          404,
          "{\"code\":\"CUSTOMER_NOT_FOUND\",\"message\":\"The customer does not exist.\","
              + "\"timestamp\":\"2026-11-16T15:00:00Z\",\"path\":\"/api/v1/customers/"
              + rawId
              + "\",\"traceId\":\"stub\"}");
      return;
    }
    respond(
        exchange,
        200,
        "{\"id\":\""
            + rawId
            + "\",\"type\":\""
            + customer.type()
            + "\",\"profile\":\""
            + customer.profile()
            + "\","
            + document(customer)
            + "\"name\":\"Test Customer\",\"status\":\""
            + customer.status()
            + "\","
            + "\"createdAt\":\"2026-01-01T00:00:00Z\",\"updatedAt\":\"2026-01-01T00:00:00Z\"}");
  }

  private static String document(Customer customer) {
    return customer.documentNumber() == null
        ? ""
        : "\"documentType\":\"DNI\",\"documentNumber\":\"" + customer.documentNumber() + "\",";
  }

  private void product(HttpExchange exchange, String code) throws IOException {
    String product = products.get(code);
    if (product == null) {
      respond(
          exchange,
          404,
          "{\"code\":\"PRODUCT_NOT_FOUND\",\"message\":\"The product does not exist.\","
              + "\"timestamp\":\"2026-11-16T15:00:00Z\",\"path\":\"/api/v1/products/"
              + code
              + "\",\"traceId\":\"stub\"}");
      return;
    }
    respond(exchange, 200, product);
  }

  private static String product(String code, String family, String eligibility, String terms) {
    return "{\"code\":\""
        + code
        + "\",\"name\":\"Test "
        + code
        + "\",\"family\":\""
        + family
        + "\",\"eligibility\":"
        + eligibility
        + ",\"terms\":"
        + terms
        + ",\"status\":\"ACTIVE\","
        + "\"createdAt\":\"2026-01-01T00:00:00Z\",\"updatedAt\":\"2026-01-01T00:00:00Z\"}";
  }

  private void credits(HttpExchange exchange) throws IOException {
    Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
    boolean asksForCards =
        "CREDIT_CARD".equals(query.get("type")) && "ACTIVE".equals(query.get("status"));
    boolean asksForOverdue = "true".equals(query.get("overdue")) && query.get("type") == null;
    if (query.get("customerId") == null
        || !"1".equals(query.get("size"))
        || asksForCards == asksForOverdue) {
      respond(exchange, 400, "{\"code\":\"INVALID_REQUEST\"}");
      return;
    }
    UUID customerId = UUID.fromString(query.get("customerId"));
    boolean found;
    String item;
    if (asksForCards) {
      cardQueries.incrementAndGet();
      found = cardHolders.contains(customerId);
      item = "\"type\":\"CREDIT_CARD\",\"status\":\"ACTIVE\",\"overdue\":false";
    } else {
      overdueQueries.incrementAndGet();
      found = overdueDebtors.contains(customerId);
      item =
          "\"type\":\"PERSONAL_LOAN\",\"status\":\"ACTIVE\","
              + "\"dueDate\":\"2026-10-15\",\"overdue\":true";
    }
    String items =
        found
            ? "[{\"id\":\""
                + UUID.randomUUID()
                + "\",\"customerId\":\""
                + customerId
                + "\","
                + item
                + "}]"
            : "[]";
    int total = found ? 1 : 0;
    respond(
        exchange,
        200,
        "{\"items\":"
            + items
            + ",\"page\":0,\"size\":1,\"totalElements\":"
            + total
            + ",\"totalPages\":"
            + total
            + "}");
  }

  private static Map<String, String> query(String rawQuery) {
    if (rawQuery == null) {
      return Map.of();
    }
    return Arrays.stream(rawQuery.split("&"))
        .map(pair -> pair.split("=", 2))
        .collect(
            Collectors.toMap(
                pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                pair -> pair.length > 1 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "",
                (first, second) -> first));
  }

  private static void respond(HttpExchange exchange, int status, String json) throws IOException {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(body);
    }
  }

  private static void sleep(Duration delay) {
    if (delay.isZero()) {
      return;
    }
    try {
      Thread.sleep(delay.toMillis());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private record Customer(String type, String profile, String status, String documentNumber) {}

  /** {@code left} counts the calls the fault still applies to; null means every call. */
  private record Fault(int status, Duration delay, AtomicInteger left) {

    boolean applies() {
      return left == null || left.getAndDecrement() > 0;
    }
  }
}
