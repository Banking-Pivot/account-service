package com.banking.accountservice.support;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plays a service that sends commands (Transaction Service, Card Service) against the real broker:
 * sends commands to the topic of the service and reads everything the service answers on one reply
 * topic.
 */
public final class KafkaProbe {

  public static final String CORRELATION_HEADER = "X-Correlation-ID";

  private static final Duration PATIENCE = Duration.ofSeconds(30);

  private final KafkaProducer<String, String> producer;
  private final KafkaConsumer<String, String> consumer;
  private final String commandsTopic;
  private final List<Reply> received = new ArrayList<>();
  private final JsonMapper json = JsonMapper.builder().build();

  private KafkaProbe(String bootstrapServers, String commandsTopic, String repliesTopic) {
    this.commandsTopic = commandsTopic;
    producer =
        new KafkaProducer<>(
            Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrapServers,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class));
    consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrapServers,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class));
    // Every partition from its start, without a consumer group: nothing to rebalance or commit.
    List<TopicPartition> partitions =
        consumer.partitionsFor(repliesTopic).stream()
            .map(info -> new TopicPartition(info.topic(), info.partition()))
            .toList();
    consumer.assign(partitions);
    consumer.seekToBeginning(partitions);
  }

  /** Connects once the service has created its topics. */
  public static KafkaProbe connect(
      String bootstrapServers, String commandsTopic, String repliesTopic) {
    return new KafkaProbe(bootstrapServers, commandsTopic, repliesTopic);
  }

  /** Sends a command as JSON, keyed by its account like Transaction Service does. */
  public void send(Map<String, Object> command, String correlationId) {
    sendRaw(
        String.valueOf(command.get("accountId")), json.writeValueAsString(command), correlationId);
  }

  /** Sends any value to the command topic; {@code correlationId} null sends no header. */
  public void sendRaw(String key, String value, String correlationId) {
    ProducerRecord<String, String> message = new ProducerRecord<>(commandsTopic, key, value);
    if (correlationId != null) {
      message.headers().add(CORRELATION_HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
    }
    try {
      producer.send(message).get();
    } catch (Exception exception) {
      throw new IllegalStateException("The command could not be sent.", exception);
    }
  }

  /** Waits until the transaction has at least {@code count} answers and returns all of them. */
  public List<Reply> awaitReplies(UUID transactionId, int count) {
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    while (true) {
      List<Reply> found = repliesOf(transactionId);
      if (found.size() >= count) {
        return found;
      }
      if (System.nanoTime() > deadline) {
        throw new AssertionError(
            "Expected " + count + " answers for " + transactionId + " but got " + found);
      }
      poll(Duration.ofMillis(200));
    }
  }

  /** Waits for the only answer of a transaction. */
  public Reply awaitReply(UUID transactionId) {
    return awaitReplies(transactionId, 1).get(0);
  }

  /** The answers of the transaction that arrive within the given time. */
  public List<Reply> repliesWithin(UUID transactionId, Duration wait) {
    long deadline = System.nanoTime() + wait.toNanos();
    while (System.nanoTime() < deadline) {
      poll(Duration.ofMillis(100));
    }
    return repliesOf(transactionId);
  }

  private List<Reply> repliesOf(UUID transactionId) {
    return received.stream().filter(reply -> transactionId.equals(reply.transactionId())).toList();
  }

  private void poll(Duration wait) {
    for (ConsumerRecord<String, String> message : consumer.poll(wait)) {
      Header header = message.headers().lastHeader(CORRELATION_HEADER);
      Body body = json.readValue(message.value(), Body.class);
      received.add(
          new Reply(
              message.key(),
              message.value(),
              header == null ? null : new String(header.value(), StandardCharsets.UTF_8),
              body));
    }
  }

  /**
   * One answer of the service.
   *
   * @param key key of the Kafka message
   * @param json the value exactly as it was sent
   * @param correlationId value of the X-Correlation-ID header, null when absent
   */
  public record Reply(String key, String json, String correlationId, Body body) {

    public UUID transactionId() {
      return body.transactionId();
    }

    public String type() {
      return body.type();
    }

    public String code() {
      return body.code();
    }
  }

  /** The fields of an answer; the ones its type does not use are null. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Body(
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
      String message) {}
}
