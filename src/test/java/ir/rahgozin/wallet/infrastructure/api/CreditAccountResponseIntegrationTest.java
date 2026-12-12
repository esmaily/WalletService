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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:creditResponseTest")
@AutoConfigureMockMvc
@TestExecutionListeners(DependencyInjectionTestExecutionListener.class)
class CreditAccountResponseIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void serializesCreditResponseAsJsonForAnExistingAccount() throws Exception {
        String number = "7df36bd1-6124-4250-bacd-15cdbb5ce492";
        jdbcTemplate.update("insert into customer (national_code, mobile, is_verified, is_deleted) values (?, ?, false, false)",
                "0012345678", "09120000000");
        Long customerId = jdbcTemplate.queryForObject("select id from customer where national_code = ?",
                Long.class, "0012345678");
        jdbcTemplate.update("insert into account (number, owner_id, type) values (?, ?, 0)", number, customerId);

        mockMvc.perform(post("/wallet/wallet/credit").contextPath("/wallet")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"credit-integration-test\",\"accountNumber\":\"" + number + "\",\"amount\":100}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.accountNumber").value(number))
                .andExpect(jsonPath("$.amount").value(100));

        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from transaction t join account a on t.account_id = a.id " +
                        "where a.number = ? and t.direction = ? and t.amount = ?",
                Integer.class, number, "credit", 100.0));

        mockMvc.perform(post("/wallet/wallet/credit").contextPath("/wallet")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"credit-integration-test\",\"accountNumber\":\"" + number + "\",\"amount\":100}"))
                .andExpect(status().isOk());

        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from transaction t join account a on t.account_id = a.id " +
                        "where a.number = ? and t.direction = ? and t.amount = ?",
                Integer.class, number, "credit", 100.0));
    }

    @Test
    void convertsDebitRequestAndPersistsTransaction() throws Exception {
        String number = "d68422ce-d20f-4e16-8846-f66e1d3a1320";
        jdbcTemplate.update("insert into customer (national_code, mobile, is_verified, is_deleted) values (?, ?, false, false)",
                "0098765432", "09120000000");
        Long customerId = jdbcTemplate.queryForObject("select id from customer where national_code = ?",
                Long.class, "0098765432");
        jdbcTemplate.update("insert into account (number, owner_id, type) values (?, ?, 0)", number, customerId);
        Long accountId = jdbcTemplate.queryForObject("select id from account where number = ?", Long.class, number);
        jdbcTemplate.update("insert into transaction (account_id, request_id, direction, amount) values (?, ?, ?, ?)",
                accountId, "debit-funding", "credit", 100.0);
        mockMvc.perform(post("/wallet/wallet/debit").contextPath("/wallet")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"debit-integration-test\",\"accountNumber\":"
                                + accountId + ",\"amount\":50}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account").value(number))
                .andExpect(jsonPath("$.amount").value(50));

        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from transaction where account_id = ? and direction = ? and amount = ? and request_id = ?",
                Integer.class, accountId, "debit", 50.0, "debit-integration-test"));
    }
}
