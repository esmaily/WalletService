package ir.rahgozin.wallet.infrastructure.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.Serializer;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class KycKafkaErrorHandlerTest {
    private static Serializer<Object> serializer() {
        return (topic, value) -> value == null ? null : value.toString().getBytes(StandardCharsets.UTF_8);
    }

    private DefaultErrorHandler handler(MockProducer<Object, Object> producer) {
        ProducerFactory<Object, Object> factory = () -> producer;
        return new KycKafkaConfig().kafkaErrorHandler(new KafkaTemplate<>(factory));
    }

    @Test
    void invalidPayloadGoesImmediatelyToSamePartitionOfDlt() {
        var producer = new MockProducer<>(true, serializer(), serializer());
        var handler = handler(producer);
        var record = new ConsumerRecord<>("kyc", 2, 42, "customer", "not-json");
        var error = new ListenerExecutionFailedException("listener", new InvalidKycEventException("invalid"));

        assertTrue(handler.handleOne(error, record, null, null));
        assertEquals(1, producer.history().size());
        var sent = producer.history().getFirst();
        assertEquals("kyc.DLT", sent.topic());
        assertEquals(2, sent.partition());
        assertEquals("customer", sent.key());
        assertEquals("not-json", sent.value());
    }

    @Test
    void failedDltPublishIsNotTreatedAsRecovered() {
        var producer = new MockProducer<>(true, serializer(), serializer());
        producer.sendException = new IllegalStateException("broker unavailable");
        var handler = handler(producer);
        var record = new ConsumerRecord<>("kyc", 0, 3, "customer", "not-json");
        var error = new ListenerExecutionFailedException("listener", new InvalidKycEventException("invalid"));

        assertFalse(handler.handleOne(error, record, null, null));
    }

    @Test
    void transientFailureIsRetriedTwiceBeforeRecovery() {
        var producer = new MockProducer<>(true, serializer(), serializer());
        var handler = handler(producer);
        var record = new ConsumerRecord<>("kyc", 0, 7, "customer", "payload");
        var error = new ListenerExecutionFailedException("listener", new IllegalStateException("database unavailable"));

        assertFalse(handler.handleOne(error, record, null, null));
        assertFalse(handler.handleOne(error, record, null, null));
        assertTrue(producer.history().isEmpty());
        assertTrue(handler.handleOne(error, record, null, null));
        assertEquals(1, producer.history().size());
    }
}
