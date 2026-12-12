package ir.rahgozin.wallet.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ir.rahgozin.wallet.application.customer.kyc.CustomerVerificationService;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CustomerVerificationListener {
    private final CustomerVerificationService customerVerificationService;
    private final ObjectMapper objectMapper;

    @KafkaListener(id = "customerVerificationListener", topics = "${app.kafka.kyc-topic}",
            groupId = "${spring.kafka.consumer.group-id}")
    public void handleKycVerificationEvent(ConsumerRecord<String, String> record) {
        JsonNode event;
        try {
            event = record.value() == null ? null : objectMapper.readTree(record.value());
        } catch (JsonProcessingException e) {
            throw new InvalidKycEventException("KYC event is not valid JSON", e);
        }
        if (event == null || !event.isObject()) {
            throw new InvalidKycEventException("KYC event must be a JSON object");
        }
        JsonNode type = event.get("identifierType");
        JsonNode value = event.get("identifierValue");
        JsonNode verified = event.get("verified");
        if (type == null || !type.isTextual() || value == null || !value.isTextual()
                || value.textValue().isBlank() || !value.textValue().equals(value.textValue().trim())
                || verified == null || !verified.isBoolean()) {
            throw new InvalidKycEventException("identifierType and identifierValue must be strings and verified must be a boolean");
        }
        switch (type.textValue()) {
            case "ID" -> {
                long id;
                try {
                    id = Long.parseLong(value.textValue());
                } catch (NumberFormatException e) {
                    throw new InvalidKycEventException("ID must be a positive numeric customer ID", e);
                }
                if (id <= 0) {
                    throw new InvalidKycEventException("ID must be a positive numeric customer ID");
                }
                customerVerificationService.handleByCustomerId(id, verified.booleanValue());
            }
            case "NATIONAL_CODE" -> customerVerificationService.handleByNationalCode(value.textValue(), verified.booleanValue());
            default -> throw new InvalidKycEventException("Unknown identifierType");
        }
    }
}
