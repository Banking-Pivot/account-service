-- A reversal returns to an account the amount and the fee of one of its withdrawals, when the
-- payment that withdrawal was made for could not be completed. It is one more operation with
-- its own idempotency key and its own movement, a credit that is free and stays outside the
-- monthly quota and limit.
ALTER TABLE operations ADD COLUMN reversed_operation_id UUID;

ALTER TABLE operations DROP CONSTRAINT ck_operations_type;
ALTER TABLE operations ADD CONSTRAINT ck_operations_type CHECK (
    operation_type IN ('OPENING_DEPOSIT', 'DEPOSIT', 'WITHDRAWAL', 'TRANSFER', 'REVERSAL'));

ALTER TABLE operations ADD CONSTRAINT ck_operations_reversed_operation CHECK (
    (operation_type = 'REVERSAL') = (reversed_operation_id IS NOT NULL));
ALTER TABLE operations ADD CONSTRAINT fk_operations_reversed_operation
    FOREIGN KEY (reversed_operation_id) REFERENCES operations (id);

-- A withdrawal is reversed at most once: a second reversal waits here for the first one and
-- fails if it committed.
CREATE UNIQUE INDEX uk_operations_reversed_operation ON operations (reversed_operation_id);

ALTER TABLE account_movements DROP CONSTRAINT ck_account_movements_type;
ALTER TABLE account_movements ADD CONSTRAINT ck_account_movements_type CHECK (
    movement_type IN ('OPENING_DEPOSIT', 'DEPOSIT', 'WITHDRAWAL', 'TRANSFER_IN', 'TRANSFER_OUT', 'REVERSAL'));
