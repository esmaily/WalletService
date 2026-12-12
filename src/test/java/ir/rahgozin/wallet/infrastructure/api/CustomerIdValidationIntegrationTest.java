package ir.rahgozin.wallet.infrastructure.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:customerIdValidationTest")
@AutoConfigureMockMvc
@TestExecutionListeners(DependencyInjectionTestExecutionListener.class)
class CustomerIdValidationIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Test
    void rejectsAccountUuidForBothCustomerQueries() throws Exception {
        for (String endpoint : new String[]{"balance", "transactions"}) {
            mockMvc.perform(post("/wallet/wallet/" + endpoint).contextPath("/wallet")
                            .param("customerId", "7df36bd1-6124-4250-bacd-15cdbb5ce492"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value(
                            "customerId must be a numeric customer ID, not an account UUID"));
        }
    }

    @Test
    void acceptsNumericCustomerId() throws Exception {
        for (String endpoint : new String[]{"balance", "transactions"}) {
            mockMvc.perform(post("/wallet/wallet/" + endpoint).contextPath("/wallet")
                            .param("customerId", "987654321"))
                    .andExpect(status().isOk());
        }
    }
}
