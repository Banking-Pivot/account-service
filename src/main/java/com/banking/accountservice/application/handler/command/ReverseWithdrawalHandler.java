package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.command.ReverseWithdrawalCommand;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.OperationResult;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.port.in.ReverseWithdrawalUseCase;
import com.banking.accountservice.application.port.out.OperationLogPort;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import com.banking.accountservice.domain.model.enums.OperationType;
import java.util.Objects;
import reactor.core.publisher.Mono;

/**
 * Reversal of a withdrawal, idempotent by its own operationId.
 *
 * <p>The amount returned is not in the request: it is the amount plus the fee of the recorded
 * withdrawal, read before the transaction. A completed operation never changes, so those figures
 * still hold once the account is locked. That a withdrawal is reversed only once is decided by the
 * operation log when the reversal claims its key.
 */
public class ReverseWithdrawalHandler implements ReverseWithdrawalUseCase {

  private final IdempotentOperationExecutor executor;
  private final SingleAccountPosting posting;
  private final OperationLogPort operations;

  /** Creates the handler with the executor, the posting and the log the withdrawal is read from. */
  public ReverseWithdrawalHandler(
      IdempotentOperationExecutor executor,
      SingleAccountPosting posting,
      OperationLogPort operations) {
    this.executor = Objects.requireNonNull(executor);
    this.posting = Objects.requireNonNull(posting);
    this.operations = Objects.requireNonNull(operations);
  }

  @Override
  public Mono<OperationResult> execute(ReverseWithdrawalCommand command) {
    return operations
        .findById(command.originalOperationId())
        .switchIfEmpty(
            Mono.error(
                () ->
                    new AccountRuleViolationException(
                        RuleViolation.OPERATION_NOT_FOUND,
                        "The operation to reverse does not exist.")))
        .flatMap(
            withdrawal -> {
              OperationRequest request = reversalOf(withdrawal, command);
              return executor.execute(
                  request, () -> Mono.just(withdrawal), found -> posting.reverse(request, found));
            });
  }

  private static OperationRequest reversalOf(
      RecordedOperation withdrawal, ReverseWithdrawalCommand command) {
    if (withdrawal.type() != OperationType.WITHDRAWAL
        || !withdrawal.accountId().equals(command.accountId())) {
      throw new AccountRuleViolationException(
          RuleViolation.OPERATION_NOT_REVERSIBLE,
          "Only a withdrawal of the account can be reversed.");
    }
    return new OperationRequest(
        command.operationId(),
        OperationType.REVERSAL,
        command.accountId(),
        null,
        withdrawal.amount().add(withdrawal.fee()),
        command.description(),
        command.originalOperationId());
  }
}
