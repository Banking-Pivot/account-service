package com.banking.accountservice.infrastructure.adapter.in.kafka;

import com.banking.accountservice.infrastructure.correlation.CorrelationId;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends the answers to the service that sent the command: JSON keyed by transaction, so the answers
 * of one transaction keep their order, with the correlation identifier of the command in a header.
 */
@Component
class AccountReplyPublisher {

  private final KafkaTemplate<String, String> kafka;
  private final JsonMapper json;

  AccountReplyPublisher(KafkaTemplate<String, String> kafka, JsonMapper json) {
    this.kafka = kafka;
    this.json = json;
  }

  /**
   * Sends one answer.
   *
   * @param topic topic of the service that waits for the answer
   * @return completion once the broker has acknowledged the message; an error when it has not
   */
  Mono<Void> publish(AccountReply reply, String topic, String correlationId) {
    // The producer can block while it looks for the broker, so it never runs on an event loop.
    return Mono.fromFuture(() -> kafka.send(toRecord(reply, topic, correlationId)))
        .subscribeOn(Schedulers.boundedElastic())
        .then();
  }

  private ProducerRecord<String, String> toRecord(
      AccountReply reply, String topic, String correlationId) {
    ProducerRecord<String, String> message =
        new ProducerRecord<>(
            topic, reply.transactionId().toString(), json.writeValueAsString(reply));
    message.headers().add(CorrelationId.HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
    return message;
  }
}
