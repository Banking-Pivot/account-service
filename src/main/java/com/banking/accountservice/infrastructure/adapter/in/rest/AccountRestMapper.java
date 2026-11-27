package com.banking.accountservice.infrastructure.adapter.in.rest;

import com.banking.accountservice.application.command.OpenAccountCommand;
import com.banking.accountservice.application.command.UpdateAccountCommand;
import com.banking.accountservice.application.model.AccountBalanceView;
import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.DailyAverageBalanceView;
import com.banking.accountservice.application.model.MonthlyUsageView;
import com.banking.accountservice.application.model.ProductReport;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.query.ListAccountsQuery;
import com.banking.accountservice.application.query.PageRequest;
import com.banking.accountservice.domain.model.Movement;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountBalanceResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountPageResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountProduct;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountStatus;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountType;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.CurrencyCode;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.CustomerProfile;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.CustomerType;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.DailyAverageBalanceResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.MonthlyUsage;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.MovementPageResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.MovementResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.MovementTotals;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.MovementType;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.OpenAccountRequest;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.OperationResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.OperationType;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.ProductReportLine;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.ProductReportResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.TransferKind;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.UpdateAccountRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebInputException;

/**
 * Translates between generated REST DTOs and application records, and between revisions and strong
 * ETags ({@code "3"}). Generated enums and domain enums share names, so conversion goes through
 * {@code name()}.
 */
@Component
public class AccountRestMapper {

  private static final Pattern STRONG_NUMERIC_ETAG = Pattern.compile("^\"(\\d+)\"$");

  /** Command to open an account. Missing lists of holders and signers become empty. */
  public OpenAccountCommand toCommand(OpenAccountRequest request) {
    return new OpenAccountCommand(
        convert(
            request.getProduct(),
            com.banking.accountservice.domain.model.enums.AccountProduct.class),
        convert(
            request.getCurrency(),
            com.banking.accountservice.domain.model.enums.CurrencyCode.class),
        request.getPrimaryHolderId(),
        toList(request.getHolderIds()),
        toList(request.getAuthorizedSignerIds()),
        request.getInitialDeposit());
  }

  /**
   * Command to replace the participants of the account in the path, conditioned on the revision
   * read from If-Match.
   */
  public UpdateAccountCommand toCommand(
      UUID accountId, long expectedVersion, UpdateAccountRequest request) {
    return new UpdateAccountCommand(
        accountId,
        toList(request.getHolderIds()),
        toList(request.getAuthorizedSignerIds()),
        expectedVersion);
  }

  /**
   * Query for the list of accounts. A missing page or size takes the default of {@link
   * PageRequest}.
   */
  public ListAccountsQuery toQuery(
      Integer page, Integer size, UUID customerId, AccountProduct product, AccountStatus status) {
    return new ListAccountsQuery(
        PageRequest.of(page, size),
        customerId,
        convert(product, com.banking.accountservice.domain.model.enums.AccountProduct.class),
        convert(status, com.banking.accountservice.domain.model.enums.AccountStatus.class));
  }

  /** The account resource, with its instants in UTC. */
  public AccountResponse toResponse(AccountView view) {
    return new AccountResponse()
        .id(view.id())
        .product(convert(view.product(), AccountProduct.class))
        .type(convert(view.type(), AccountType.class))
        .currency(convert(view.currency(), CurrencyCode.class))
        .primaryHolderId(view.primaryHolderId())
        .customerType(convert(view.customerType(), CustomerType.class))
        .customerProfile(convert(view.customerProfile(), CustomerProfile.class))
        .holderIds(view.holderIds())
        .authorizedSignerIds(view.signerIds())
        .balance(view.balance())
        .status(convert(view.status(), AccountStatus.class))
        .openedAt(utc(view.openedAt()))
        .updatedAt(utc(view.updatedAt()))
        .closedAt(utc(view.closedAt()));
  }

  /** Balance of an account with its usage of the current business month. */
  public AccountBalanceResponse toResponse(AccountBalanceView view) {
    return new AccountBalanceResponse()
        .accountId(view.accountId())
        .product(convert(view.product(), AccountProduct.class))
        .currency(convert(view.currency(), CurrencyCode.class))
        .balance(view.balance())
        .status(convert(view.status(), AccountStatus.class))
        .asOf(utc(view.asOf()))
        .monthlyUsage(toResponse(view.usage()))
        .monthlyMaintenanceFee(view.monthlyMaintenanceFee())
        .operationDayOfMonth(view.operationDayOfMonth())
        .nextOperationDate(view.nextOperationDate());
  }

  private MonthlyUsage toResponse(MonthlyUsageView usage) {
    return new MonthlyUsage()
        .period(usage.period().toString())
        .movementsUsed(usage.movementsUsed())
        .freeMovements(usage.freeMovements())
        .freeMovementsRemaining(usage.freeMovementsRemaining())
        .movementLimit(usage.movementLimit())
        .movementsRemaining(usage.movementsRemaining())
        .nextMovementFee(usage.nextMovementFee());
  }

  /**
   * Average daily balance of a month, with the days counted and the minimum the product requires,
   * when it has one.
   */
  public DailyAverageBalanceResponse toResponse(DailyAverageBalanceView view) {
    return new DailyAverageBalanceResponse()
        .accountId(view.accountId())
        .currency(convert(view.currency(), CurrencyCode.class))
        .period(view.period().toString())
        .fromDate(view.fromDate())
        .toDate(view.toDate())
        .daysCounted(view.daysCounted())
        .averageDailyBalance(view.average())
        .requiredMinimum(view.requiredMinimum())
        .meetsRequirement(view.meetsRequirement());
  }

  private MovementResponse toResponse(Movement movement) {
    return new MovementResponse()
        .id(movement.id())
        .accountId(movement.accountId())
        .operationId(movement.operationId())
        .sequence(movement.sequence())
        .type(convert(movement.type(), MovementType.class))
        .amount(movement.amount())
        .fee(movement.fee())
        .balanceAfter(movement.balanceAfter())
        .counterpartyAccountId(movement.counterpartyAccountId())
        .description(movement.description())
        .occurredAt(utc(movement.occurredAt()))
        .businessDate(movement.businessDate());
  }

  /** The leg of the account in the request path. */
  public OperationResponse toResponse(RecordedOperation operation) {
    return new OperationResponse()
        .operationId(operation.operationId())
        .type(convert(operation.type(), OperationType.class))
        .status(OperationResponse.StatusEnum.COMPLETED)
        .accountId(operation.accountId())
        .counterpartyAccountId(operation.counterpartyAccountId())
        .transferKind(convert(operation.transferKind(), TransferKind.class))
        .amount(operation.amount())
        .fee(operation.fee())
        .balanceAfter(operation.balanceAfter())
        .currency(convert(operation.currency(), CurrencyCode.class))
        .description(operation.description())
        .occurredAt(utc(operation.occurredAt()))
        .businessDate(operation.businessDate());
  }

  /** Report by product, one line for every product and currency. */
  public ProductReportResponse toResponse(ProductReport report) {
    return new ProductReportResponse()
        .from(report.from())
        .to(report.to())
        .businessZone(report.businessZone().getId())
        .generatedAt(utc(report.generatedAt()))
        .products(report.lines().stream().map(this::toResponse).toList());
  }

  private ProductReportLine toResponse(ProductReport.Line line) {
    return new ProductReportLine()
        .product(convert(line.product(), AccountProduct.class))
        .currency(convert(line.currency(), CurrencyCode.class))
        .accountsOpened(line.accountsOpened())
        .accountsClosed(line.accountsClosed())
        .activeAccountsAtEnd(line.activeAccountsAtEnd())
        .closingBalanceTotal(line.closingBalanceTotal())
        .totalFees(line.totalFees())
        .movements(
            line.movements().stream()
                .map(
                    totals ->
                        new MovementTotals()
                            .type(convert(totals.type(), MovementType.class))
                            .count(totals.count())
                            .totalAmount(totals.totalAmount())
                            .totalFees(totals.totalFees()))
                .toList());
  }

  /** One page of accounts with the totals of the whole list. */
  public AccountPageResponse toAccountPage(ResultPage<AccountView> page) {
    return new AccountPageResponse()
        .items(page.items().stream().map(this::toResponse).toList())
        .page(page.page())
        .size(page.size())
        .totalElements(page.totalElements())
        .totalPages(page.totalPages());
  }

  /** One page of the history of an account with the totals of the whole history. */
  public MovementPageResponse toMovementPage(ResultPage<Movement> page) {
    return new MovementPageResponse()
        .items(page.items().stream().map(this::toResponse).toList())
        .page(page.page())
        .size(page.size())
        .totalElements(page.totalElements())
        .totalPages(page.totalPages());
  }

  /** Strong entity tag for a revision, quoted as the contract requires. */
  public String toEtag(long version) {
    return "\"" + version + "\"";
  }

  /**
   * Reads the revision from If-Match.
   *
   * @return the revision, or empty when the tag is well formed but can never match one this API
   *     issued (leading zeros such as {@code "03"}, or a value beyond the long range): the caller
   *     must answer 412, not 400.
   * @throws ServerWebInputException when the header is not one quoted number. The generated
   *     controller already validates the pattern; this is a guard.
   */
  public OptionalLong toExpectedVersion(String ifMatch) {
    var matcher = ifMatch == null ? null : STRONG_NUMERIC_ETAG.matcher(ifMatch);
    if (matcher == null || !matcher.matches()) {
      throw new ServerWebInputException("Malformed If-Match header.");
    }
    try {
      long version = Long.parseLong(matcher.group(1));
      return toEtag(version).equals(ifMatch) ? OptionalLong.of(version) : OptionalLong.empty();
    } catch (NumberFormatException beyondLongRange) {
      return OptionalLong.empty();
    }
  }

  private static <E extends Enum<E>> E convert(Enum<?> value, Class<E> type) {
    return value == null ? null : Enum.valueOf(type, value.name());
  }

  private static List<UUID> toList(Collection<UUID> ids) {
    return ids == null ? List.of() : new ArrayList<>(ids);
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
  }
}
