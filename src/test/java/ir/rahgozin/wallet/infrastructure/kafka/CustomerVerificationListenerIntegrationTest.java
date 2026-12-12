package ir.rahgozin.wallet.infrastructure.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.AbstractMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.core.ConsumerFactory;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:kycListenerTest",
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false"
})
@TestExecutionListeners(DependencyInjectionTestExecutionListener.class)
class CustomerVerificationListenerIntegrationTest {
    @Autowired CustomerVerificationListener listener;
    @Autowired JdbcTemplate db;
    @Autowired KafkaListenerEndpointRegistry registry;
    @Autowired ConsumerFactory<?, ?> consumerFactory;

    private long createCustomer(String nationalCode) {
        db.update("insert into customer (national_code,mobile,is_verified,is_deleted) values (?,?,false,false)",
                nationalCode, "09120000000");
        return db.queryForObject("select id from customer where national_code=?", Long.class, nationalCode);
    }

    private void receive(String payload) {
        listener.handleKycVerificationEvent(new ConsumerRecord<>("customer_verification_topic", 0, 0, "customer-key", payload));
    }

    private boolean verified(long id) {
        return Boolean.TRUE.equals(db.queryForObject("select is_verified from customer where id=?", Boolean.class, id));
    }

    @Test
    void idEventChangesOnlyMatchingCustomerAndRepeatIsHarmless() {
        long id = createCustomer(UUID.randomUUID().toString());
        long otherId = createCustomer(Long.toString(id));
        String event = "{\"identifierType\":\"ID\",\"identifierValue\":\"" + id + "\",\"verified\":true}";
        receive(event);
        receive(event);
        assertTrue(verified(id));
        assertFalse(verified(otherId));
        receive("{\"identifierType\":\"ID\",\"identifierValue\":\"" + id + "\",\"verified\":false}");
        assertFalse(verified(id));
    }

    @Test
    void nationalCodeEventUpdatesMatchingCustomer() {
        String nationalCode = UUID.randomUUID().toString();
        long id = createCustomer(nationalCode);
        receive("{\"identifierType\":\"NATIONAL_CODE\",\"identifierValue\":\"" + nationalCode + "\",\"verified\":true}");
        assertTrue(verified(id));
    }

    @Test
    void invalidPayloadsFailWithoutChangingCustomer() {
        long id = createCustomer(UUID.randomUUID().toString());
        for (String payload : new String[]{"not-json", "null", "{}",
                "{\"identifierType\":\"ID\",\"identifierValue\":\"" + id + "\"}",
                "{\"identifierType\":\"ID\",\"identifierValue\":\"" + id + "\",\"verified\":\"false\"}",
                "{\"identifierType\":\"ID\",\"identifierValue\":\"abc\",\"verified\":true}",
                "{\"identifierType\":\"UNKNOWN\",\"identifierValue\":\"" + id + "\",\"verified\":true}"}) {
            assertThrows(InvalidKycEventException.class, () -> receive(payload));
        }
        assertFalse(verified(id));
    }

    @Test
    void missingCustomerIsNotSwallowed() {
        assertThrows(IllegalStateException.class, () -> receive(
                "{\"identifierType\":\"ID\",\"identifierValue\":\"99999999\",\"verified\":true}"));
    }

    @Test
    void listenerIsRegisteredWithRecordAcknowledgementAndConfiguredGroup() {
        var container = (AbstractMessageListenerContainer<?, ?>) registry.getListenerContainer("customerVerificationListener");
        assertNotNull(container);
        assertEquals(ContainerProperties.AckMode.RECORD, container.getContainerProperties().getAckMode());
        assertEquals("wallet-kyc-v1", container.getContainerProperties().getGroupId());
        assertInstanceOf(DefaultErrorHandler.class, container.getCommonErrorHandler());
        assertEquals(false, consumerFactory.getConfigurationProperties().get(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG));
        assertEquals("earliest", consumerFactory.getConfigurationProperties().get(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG));
    }
}
