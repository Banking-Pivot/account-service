package com.banking.accountservice.infrastructure.adapter.in.kafka;

import com.banking.accountservice.application.command.DepositCommand;
import com.banking.accountservice.application.command.ReverseWithdrawalCommand;
import com.banking.accountservice.application.command.WithdrawCommand;
import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.port.in.DepositUseCase;
import com.banking.accountservice.application.port.in.GetAccountUseCase;
import com.banking.accountservice.application.port.in.ReverseWithdrawalUseCase;
import com.banking.accountservice.application.port.in.VerifyCustomerUseCase;
import com.banking.accountservice.application.port.in.WithdrawUseCase;
import com.banking.accountservice.application.query.GetAccountQuery;
import com.banking.accountservice.application.query.VerifyCustomerQuery;
import com.banking.accountservice.domain.model.enums.AccountStatus;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.infrastructure.adapter.in.BusinessFailure;
import com.banking.accountservice.infrastructure.config.AccountProperties;
import com.banking.accountservice.infrastructure.correlation.CorrelationId;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives the commands other services send over Kafka and answers each one on the topic of the
 * sender: DEBIT_ACCOUNT is a withdrawal like any other, REVERSE_DEBIT gives one back,
 * CREDIT_ACCOUNT is a deposit like any other and VERIFY_ACCOUNT only tells whether a customer holds
 * an open account, is an active customer and, when the command asks for it, has no overdue debt.
 *
 * <p>The answer goes to the topic the command names in {@code replyTo}, which must be one of {@code
 * account.messaging.reply-topics}, or to the topic of Transaction Service when it names none.
 *
 * <ul>
 *   <li>A command the service refuses (a broken rule, an unknown or closed account) is answered
 *       with a rejection that carries the error code the REST API uses for the same failure.
 *   <li>A command that fails because something did not work (the database, Product Service,
 *       Customer Service, Credit Service, the answer itself) is not answered: the error leaves the
 *       listener and the container handles the command again a few times before it logs and skips
 *       it. The sender sends it again later, and since every command is idempotent by its
 *       operationId, a repeat is answered with the result of the first time.
 *   <li>A message that cannot be answered (not JSON, unknown type, missing fields, an answer topic
 *       that is not allowed) is logged and skipped.
 * </ul>
 */
@Component
public class AccountCommandListener {

  private static final Logger LOG = LoggerFactory.getLogger(AccountCommandListener.class);
  private static final int MAX_DESCRIPTION_LENGTH = 140;

  private final WithdrawUseCase withdraw;
  private final ReverseWithdrawalUseCase reverse;
  private final DepositUseCase deposit;
  private final GetAccountUseCase accounts;
  private final VerifyCustomerUseCase customers;
  private final AccountReplyPublisher replies;
  private final JsonMapper json;
  private final AccountProperties.Messaging messaging;

  /** Creates the listener with the use cases it serves and the publisher of the answers. */
  public AccountCommandListener(
      WithdrawUseCase withdraw,
      ReverseWithdrawalUseCase reverse,
      DepositUseCase deposit,
      GetAccountUseCase accounts,
      VerifyCustomerUseCase customers,
      AccountReplyPublisher replies,
      JsonMapper json,
      AccountProperties properties) {
    this.withdraw = withdraw;
    this.reverse = reverse;
    this.deposit = deposit;
    this.accounts = accounts;
    this.customers = customers;
    this.replies = replies;
    this.json = json;
    this.messaging = properties.messaging();
  }

  /** Topic the commands arrive on; read by the annotation of {@link #onCommand}. */
  public String commandsTopic() {
    return messaging.commandsTopic();
  }

  /**
   * Handles one command and sends its answer.
   *
   * <p>The method waits for the use case and for the answer before it returns. It runs on the
   * consumer thread of Kafka, not on an event loop, so waiting here is what keeps the commands of
   * an account in order and commits the offset only once the answer is out.
   *
   * @param message the message, with the correlation identifier in the {@code X-Correlation-ID}
   *     header
   */
  @KafkaListener(topics = "#{__listener.commandsTopic()}")
  public void onCommand(ConsumerRecord<String, String> message) {
    String correlationId = CorrelationId.accept(correlationIdOf(message));
    try (MDC.MDCCloseable ignored = MDC.putCloseable(CorrelationId.KEY, correlationId)) {
      parse(message).ifPresent(command -> handle(command, correlationId));
    }
  }

  private void handle(AccountCommand command, String correlationId) {
    long startedAt = System.nanoTime();
    AccountReply reply =
        answerTo(command)
            .flatMap(
                answer ->
                    replies
                        .publish(answer, messaging.replyTopicOf(command.replyTo()), correlationId)
                        .thenReturn(answer))
            .doOnError(
                failure ->
                    LOG.warn(
                        "{} could not be handled. transactionId={}, failureType={}",
                        command.type(),
                        command.transactionId(),
                        failure.getClass().getName()))
            .contextWrite(context -> context.put(CorrelationId.KEY, correlationId))
            .block(messaging.handlingTimeout());
    if (LOG.isInfoEnabled()) {
      LOG.info(
          "{} -> {} in {} ms. transactionId={}, code={}",
          command.type(),
          reply.type(),
          (System.nanoTime() - startedAt) / 1_000_000,
          command.transactionId(),
          reply.code());
    }
  }

  private Mono<AccountReply> answerTo(AccountCommand command) {
    return invalid(command)
        .map(refusal -> Mono.just(AccountReply.rejected(command, refusal)))
        .orElseGet(
            () ->
                execute(command)
                    .onErrorResume(
                        failure ->
                            BusinessFailure.of(failure)
                                .map(refusal -> Mono.just(AccountReply.rejected(command, refusal)))
                                .orElseGet(() -> Mono.error(failure))));
  }

  private Mono<AccountReply> execute(AccountCommand command) {
    return switch (command.type()) {
      case AccountCommand.DEBIT_ACCOUNT ->
          Mono.fromCallable(
                  () ->
                      new WithdrawCommand(
                          command.operationId(),
                          command.accountId(),
                          command.amount(),
                          command.description(),
                          currencyOf(command).orElseThrow()))
              .flatMap(withdraw::execute)
              .map(result -> AccountReply.debited(command, result.operation()));
      case AccountCommand.CREDIT_ACCOUNT ->
          Mono.fromCallable(
                  () ->
                      new DepositCommand(
                          command.operationId(),
                          command.accountId(),
                          command.amount(),
                          command.description(),
                          currencyOf(command).orElseThrow()))
              .flatMap(deposit::execute)
              .map(result -> AccountReply.credited(command, result.operation()));
      case AccountCommand.VERIFY_ACCOUNT ->
          Mono.fromCallable(() -> new GetAccountQuery(command.accountId()))
              .flatMap(accounts::execute)
              .flatMap(account -> verification(command, account));
      default ->
          Mono.fromCallable(
                  () ->
                      new ReverseWithdrawalCommand(
                          command.operationId(),
                          command.originalOperationId(),
                          command.accountId(),
                          command.description()))
              .flatMap(reverse::execute)
              .map(result -> AccountReply.reversed(command, result.operation()));
    };
  }

  // Reads only: an open account the customer holds, as primary holder or as one more holder. An
  // authorized signer operates the account but does not own it. The account is checked first, so
  // Customer Service and Credit Service are asked only about a holder.
  private Mono<AccountReply> verification(AccountCommand command, AccountView account) {
    if (account.status() != AccountStatus.ACTIVE) {
      return Mono.just(AccountReply.rejected(command, BusinessFailure.ACCOUNT_CLOSED));
    }
    if (!account.holderIds().contains(command.customerId())) {
      return Mono.just(AccountReply.rejected(command, BusinessFailure.ACCOUNT_NOT_OWNED));
    }
    VerifyCustomerQuery query =
        new VerifyCustomerQuery(
            command.customerId(), Boolean.TRUE.equals(command.requireNoOverdueDebt()));
    return customers.execute(query).map(holder -> AccountReply.verified(command, account, holder));
  }

  // What the REST contract checks before a request reaches a use case.
  private static Optional<BusinessFailure> invalid(AccountCommand command) {
    if (command.description() != null && command.description().length() > MAX_DESCRIPTION_LENGTH) {
      return Optional.of(
          BusinessFailure.invalidRequest(
              "description can have at most " + MAX_DESCRIPTION_LENGTH + " characters."));
    }
    if (command.movesAnAmount() && currencyOf(command).isEmpty()) {
      return Optional.of(
          BusinessFailure.invalidRequest(
              "currency must be one of " + Arrays.toString(CurrencyCode.values()) + "."));
    }
    return Optional.empty();
  }

  private static Optional<CurrencyCode> currencyOf(AccountCommand command) {
    return Arrays.stream(CurrencyCode.values())
        .filter(currency -> currency.name().equals(command.currency()))
        .findFirst();
  }

  // The position of the message only: its content can carry personal data.
  private Optional<AccountCommand> parse(ConsumerRecord<String, String> message) {
    AccountCommand command = read(message.value());
    if (command == null || !command.isComplete()) {
      if (LOG.isWarnEnabled()) {
        LOG.warn(
            "Skipping a message that is not a command: not JSON, unknown type or missing fields."
                + " topic={}, partition={}, offset={}",
            message.topic(),
            message.partition(),
            message.offset());
      }
      return Optional.empty();
    }
    if (!messaging.allowsReplyTo(command.replyTo())) {
      // Not the name of that topic: it is text the sender chose.
      if (LOG.isWarnEnabled()) {
        LOG.warn(
            "Skipping a command that asks for its answer on a topic that is not allowed."
                + " topic={}, partition={}, offset={}",
            message.topic(),
            message.partition(),
            message.offset());
      }
      return Optional.empty();
    }
    return Optional.of(command);
  }

  private AccountCommand read(String value) {
    try {
      return value == null ? null : json.readValue(value, AccountCommand.class);
    } catch (JacksonException unreadable) {
      return null;
    }
  }

  private static String correlationIdOf(ConsumerRecord<String, String> message) {
    Header header = message.headers().lastHeader(CorrelationId.HEADER);
    return header == null || header.value() == null
        ? null
        : new String(header.value(), StandardCharsets.UTF_8);
  }
}
