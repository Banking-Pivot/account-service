package com.banking.accountservice.infrastructure.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Kafka side of the service: the topics it uses and what happens to a command that fails. The
 * connection, the consumer group and the serializers are {@code spring.kafka} settings.
 */
@Configuration
public class MessagingConfiguration {

  private static final int PARTITIONS = 3;
  private static final int REPLICAS = 1;

  /** Topic of the commands for this service, created at startup when it does not exist. */
  @Bean
  public NewTopic accountCommandsTopic(AccountProperties properties) {
    return topic(properties.messaging().commandsTopic());
  }

  /**
   * Topics of the answers, one per service that sends commands (Transaction Service, Card Service),
   * created at startup when they do not exist.
   */
  @Bean
  public KafkaAdmin.NewTopics replyTopics(AccountProperties properties) {
    return new KafkaAdmin.NewTopics(
        properties.messaging().allReplyTopics().stream()
            .map(MessagingConfiguration::topic)
            .toArray(NewTopic[]::new));
  }

  /**
   * A command whose handling fails is handled again after a short wait, a few times; then it is
   * logged and skipped so the commands behind it are not held up. Transaction Service sends again
   * what got no answer.
   */
  @Bean
  public DefaultErrorHandler commandErrorHandler(AccountProperties properties) {
    AccountProperties.Messaging messaging = properties.messaging();
    return new DefaultErrorHandler(
        new FixedBackOff(messaging.retryInterval().toMillis(), messaging.maxRetries()));
  }

  private static NewTopic topic(String name) {
    return TopicBuilder.name(name).partitions(PARTITIONS).replicas(REPLICAS).build();
  }
}
