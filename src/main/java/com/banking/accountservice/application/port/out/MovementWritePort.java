package com.banking.accountservice.application.port.out;

import com.banking.accountservice.domain.model.Movement;
import reactor.core.publisher.Mono;

/** Appends entries to the account history. History is never updated or deleted. */
public interface MovementWritePort {

  Mono<Void> append(Movement movement);
}
