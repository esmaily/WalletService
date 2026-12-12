package ir.rahgozin.wallet.infrastructure.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:creditAccountNotFoundTest")
@AutoConfigureMockMvc
@TestExecutionListeners(DependencyInjectionTestExecutionListener.class)
class CreditAccountNotFoundIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void missingAccountReturnsNotFoundWithoutCreatingTransactionOrMessage() throws Exception {
        String number = "7df36bd1-6124-4250-bacd-15cdbb5ce492";

        mockMvc.perform(post("/wallet/wallet/credit").contextPath("/wallet")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"missing-account-test\",\"accountNumber\":\"" + number + "\",\"amount\":100}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Account not found: " + number));

        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from transaction", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from message", Integer.class));
    }
}
