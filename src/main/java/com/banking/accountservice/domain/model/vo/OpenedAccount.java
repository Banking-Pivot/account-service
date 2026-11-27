package com.banking.accountservice.domain.model.vo;

import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.Movement;
import java.util.Optional;

/** A new account and, when the initial deposit is positive, its OPENING_DEPOSIT movement. */
public record OpenedAccount(Account account, Optional<Movement> openingMovement) {}
