package com.banking.accountservice.infrastructure.adapter.out.postgres;

import java.util.UUID;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Row of {@code account_holders}. The key is (account, customer); rows are inserted and deleted,
 * never updated.
 */
@Table("account_holders")
public record AccountHolderRow(UUID accountId, UUID customerId, boolean isPrimary) {}
