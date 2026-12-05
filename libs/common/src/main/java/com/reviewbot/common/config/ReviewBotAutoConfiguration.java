package com.reviewbot.common.config;

import com.reviewbot.common.idempotency.IdempotencyService;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.outbox.OutboxRelay;
import com.reviewbot.common.outbox.OutboxWriter;
import com.reviewbot.common.persistence.OutboxEntity;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.ExponentialBackOff;

@AutoConfiguration
@EnableScheduling
@EnableConfigurationProperties(ReviewBotProperties.class)
@EntityScan(basePackageClasses = OutboxEntity.class)
@EnableJpaRepositories(basePackageClasses = OutboxEntity.class)
@ConditionalOnClass(KafkaTemplate.class)
@Import({OutboxWriter.class, OutboxRelay.class, IdempotencyService.class})
public class ReviewBotAutoConfiguration {
    private static final Logger log = LoggerFactory.getLogger(ReviewBotAutoConfiguration.class);

    @Bean
    public KafkaAdmin.NewTopics reviewBotTopics() {
        return KafkaTopics.declaredTopics();
    }

    @Bean
    public DefaultErrorHandler reviewBotErrorHandler(KafkaTemplate<String, String> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (ConsumerRecord<?, ?> record, Exception ex) -> {
                    log.error("sending record to dlq topic={} partition={} offset={}",
                            record.topic(), record.partition(), record.offset(), ex);
                    return new TopicPartition(record.topic() + ".dlq", record.partition());
                });
        ExponentialBackOff backOff = new ExponentialBackOff(200L, 2.0);
        backOff.setMaxElapsedTime(10_000L);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }

    @Bean
    public BeanPostProcessor reviewBotKafkaFactoryCustomizer(DefaultErrorHandler reviewBotErrorHandler) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof ConcurrentKafkaListenerContainerFactory<?, ?> factory) {
                    factory.setCommonErrorHandler(reviewBotErrorHandler);
                    factory.getContainerProperties().setObservationEnabled(true);
                }
                return bean;
            }
        };
    }
}
