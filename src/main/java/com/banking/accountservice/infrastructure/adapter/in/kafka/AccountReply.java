package com.banking.accountservice.infrastructure.adapter.in.kafka;

import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.CustomerSnapshot;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.infrastructure.adapter.in.BusinessFailure;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The answer to a command, as it travels in Kafka: one JSON object for every type, with the fields
 * each type does not use left out.
 *
 * @param type what happened: the account was debited, credited or verified, the debit was reversed,
 *     or the command was refused
 * @param transactionId transaction of the command, also the key of the message
 * @param operationId operationId of the command
 * @param accountId account of the command; only the answers to a deposit and to a verification
 *     carry it
 * @param customerId ACCOUNT_VERIFIED only: the holder the command asked about
 * @param amount amount withdrawn or deposited, or the total returned by a reversal
 * @param fee fee charged with the withdrawal or the deposit
 * @param documentType ACCOUNT_VERIFIED only: type of the identity document of that holder
 * @param documentNumber ACCOUNT_VERIFIED only: number of the identity document of that holder
 * @param code refusals only: the stable error code the REST API answers for the same failure
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record AccountReply(
    String type,
    UUID transactionId,
    UUID operationId,
    UUID accountId,
    UUID customerId,
    BigDecimal amount,
    BigDecimal fee,
    BigDecimal balanceAfter,
    String currency,
    String documentType,
    String documentNumber,
    Instant occurredAt,
    String code,
    String message) {

  static final String ACCOUNT_DEBITED = "ACCOUNT_DEBITED";
  static final String ACCOUNT_DEBIT_REJECTED = "ACCOUNT_DEBIT_REJECTED";
  static final String DEBIT_REVERSED = "DEBIT_REVERSED";
  static final String DEBIT_REVERSAL_REJECTED = "DEBIT_REVERSAL_REJECTED";
  static final String ACCOUNT_CREDITED = "ACCOUNT_CREDITED";
  static final String ACCOUNT_CREDIT_REJECTED = "ACCOUNT_CREDIT_REJECTED";
  static final String ACCOUNT_VERIFIED = "ACCOUNT_VERIFIED";
  static final String ACCOUNT_VERIFICATION_REJECTED = "ACCOUNT_VERIFICATION_REJECTED";

  /** The withdrawal the command asked for, new or repeated. */
  static AccountReply debited(AccountCommand command, RecordedOperation withdrawal) {
    return new AccountReply(
        ACCOUNT_DEBITED,
        command.transactionId(),
        command.operationId(),
        null,
        null,
        withdrawal.amount(),
        withdrawal.fee(),
        withdrawal.balanceAfter(),
        withdrawal.currency().name(),
        null,
        null,
        withdrawal.occurredAt(),
        null,
        null);
  }

  /** The reversal the command asked for, new or repeated. */
  static AccountReply reversed(AccountCommand command, RecordedOperation reversal) {
    return new AccountReply(
        DEBIT_REVERSED,
        command.transactionId(),
        command.operationId(),
        null,
        null,
        reversal.amount(),
        null,
        reversal.balanceAfter(),
        null,
        null,
        null,
        reversal.occurredAt(),
        null,
        null);
  }

  /** The deposit the command asked for, new or repeated. */
  static AccountReply credited(AccountCommand command, RecordedOperation deposit) {
    return new AccountReply(
        ACCOUNT_CREDITED,
        command.transactionId(),
        command.operationId(),
        command.accountId(),
        null,
        deposit.amount(),
        deposit.fee(),
        deposit.balanceAfter(),
        deposit.currency().name(),
        null,
        null,
        deposit.occurredAt(),
        null,
        null);
  }

  /**
   * The account exists, is open and the customer of the command, an active customer, is one of its
   * holders.
   */
  static AccountReply verified(
      AccountCommand command, AccountView account, CustomerSnapshot holder) {
    return new AccountReply(
        ACCOUNT_VERIFIED,
        command.transactionId(),
        null,
        command.accountId(),
        command.customerId(),
        null,
        null,
        null,
        account.currency().name(),
        holder.documentType(),
        holder.documentNumber(),
        null,
        null,
        null);
  }

  /** The command was refused and nothing was written. */
  static AccountReply rejected(AccountCommand command, BusinessFailure failure) {
    boolean namesTheAccount =
        AccountCommand.CREDIT_ACCOUNT.equals(command.type())
            || AccountCommand.VERIFY_ACCOUNT.equals(command.type());
    return new AccountReply(
        rejectionOf(command.type()),
        command.transactionId(),
        command.operationId(),
        namesTheAccount ? command.accountId() : null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        failure.code(),
        failure.message());
  }

  private static String rejectionOf(String commandType) {
    return switch (commandType) {
      case AccountCommand.DEBIT_ACCOUNT -> ACCOUNT_DEBIT_REJECTED;
      case AccountCommand.CREDIT_ACCOUNT -> ACCOUNT_CREDIT_REJECTED;
      case AccountCommand.VERIFY_ACCOUNT -> ACCOUNT_VERIFICATION_REJECTED;
      default -> DEBIT_REVERSAL_REJECTED;
    };
  }
}
