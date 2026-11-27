package com.banking.accountservice.infrastructure.adapter.out.postgres;

import java.util.UUID;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Row of {@code account_signers}. The key is (account, customer); rows are inserted and deleted,
 * never updated.
 */
@Table("account_signers")
public record AccountSignerRow(UUID accountId, UUID customerId) {}
