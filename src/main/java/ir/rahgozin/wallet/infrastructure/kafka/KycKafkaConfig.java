package ir.rahgozin.wallet.infrastructure.kafka;

import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KycKafkaConfig {
    @Bean
    NewTopic customerVerificationTopic(@Value("${app.kafka.kyc-topic}") String topic,
                                       @Value("${app.kafka.kyc-partitions}") int partitions,
                                       @Value("${app.kafka.kyc-replicas}") int replicas) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(replicas).build();
    }

    @Bean
    NewTopic customerVerificationDeadLetterTopic(@Value("${app.kafka.kyc-topic}") String topic,
                                                 @Value("${app.kafka.kyc-partitions}") int partitions,
                                                 @Value("${app.kafka.kyc-replicas}") int replicas) {
        return TopicBuilder.name(topic + ".DLT").partitions(partitions).replicas(replicas).build();
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        // A missing DLT partition must fail recovery instead of silently changing the partition.
        recoverer.setVerifyPartition(false);
        recoverer.setFailIfSendResultIsError(true);
        recoverer.setWaitForSendResultTimeout(Duration.ofSeconds(10));
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2));
        handler.addNotRetryableExceptions(InvalidKycEventException.class);
        return handler;
    }
}
