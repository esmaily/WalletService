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
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:walletOperationsTest")
@AutoConfigureMockMvc
@TestExecutionListeners(DependencyInjectionTestExecutionListener.class)
class WalletOperationsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

    record Fixture(long customer, long account, String number) {}

    Fixture fixture() {
        String national = UUID.randomUUID().toString();
        String number = UUID.randomUUID().toString();
        db.update("insert into customer (national_code,mobile,is_verified,is_deleted) values (?,?,false,false)", national, "09120000000");
        long customer = db.queryForObject("select id from customer where national_code=?", Long.class, national);
        db.update("insert into account (number,owner_id,type) values (?,?,0)", number, customer);
        long account = db.queryForObject("select id from account where number=?", Long.class, number);
        return new Fixture(customer, account, number);
    }

    ResultActions credit(Fixture f, String id, String amount) throws Exception {
        return mvc.perform(post("/wallet/wallet/credit").contextPath("/wallet").contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"" + id + "\",\"accountNumber\":\"" + f.number + "\",\"amount\":" + amount + "}"));
    }

    ResultActions debit(Fixture f, String id, String amount) throws Exception {
        return mvc.perform(post("/wallet/wallet/debit").contextPath("/wallet").contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"" + id + "\",\"accountNumber\":" + f.account + ",\"amount\":" + amount + "}"));
    }

    @Test
    void balancesTransactionsAndInsufficientFunds() throws Exception {
        Fixture f = fixture();
        Fixture other = fixture();
        credit(f, "flow-credit", "100.10").andExpect(status().isOk());
        debit(f, "flow-debit", "40.05").andExpect(status().isOk());
        credit(other, "other-credit", "20").andExpect(status().isOk());
        debit(f, "insufficient", "60.06").andExpect(status().isConflict());
        mvc.perform(post("/wallet/wallet/balance").contextPath("/wallet").param("customerId", Long.toString(f.customer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].number").value(f.account))
                .andExpect(jsonPath("$[0].amount").value(60.05));
        mvc.perform(post("/wallet/wallet/transactions").contextPath("/wallet").param("customerId", Long.toString(f.customer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].requestId").value("flow-credit"))
                .andExpect(jsonPath("$[1].requestId").value("flow-debit"))
                .andExpect(jsonPath("$[1].direction").value("debit"));
        mvc.perform(post("/wallet/wallet/transactions").contextPath("/wallet")
                        .param("customerId", Long.toString(f.customer)).param("direction", "debit").param("fromAmount", "40"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        assertEquals(2, db.queryForObject("select count(*) from transaction where account_id=?", Integer.class, f.account));
    }

    @Test
    void validationAndIdempotency() throws Exception {
        Fixture f = fixture();
        credit(f, "v-zero", "0").andExpect(status().isBadRequest());
        credit(f, "v-negative", "-1").andExpect(status().isBadRequest());
        credit(f, "v-precision", "1.001").andExpect(status().isBadRequest());
        credit(f, "v-null", "null").andExpect(status().isBadRequest());
        credit(f, "", "10").andExpect(status().isBadRequest());
        credit(f, "same-credit", "100").andExpect(status().isOk());
        credit(f, "same-credit", "100.00").andExpect(status().isOk());
        credit(f, "same-credit", "101").andExpect(status().isConflict());
        debit(f, "same-credit", "100").andExpect(status().isConflict());
        Fixture other = fixture();
        credit(other, "same-credit", "100").andExpect(status().isConflict());
        debit(f, "same-debit", "30").andExpect(status().isOk());
        debit(f, "same-debit", "30").andExpect(status().isOk());
        debit(f, "same-debit", "31").andExpect(status().isConflict());
        assertEquals(2, db.queryForObject("select count(*) from transaction where account_id=?", Integer.class, f.account));
    }

    @Test
    void concurrentWithdrawalsCannotOverdraw() throws Exception {
        Fixture f = fixture();
        credit(f, "concurrent-funding", "100").andExpect(status().isOk());
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = pool.submit(() -> { start.await(); return debit(f, "concurrent-one", "80").andReturn().getResponse().getStatus(); });
            Future<Integer> two = pool.submit(() -> { start.await(); return debit(f, "concurrent-two", "80").andReturn().getResponse().getStatus(); });
            start.countDown();
            int a = one.get(10, TimeUnit.SECONDS), b = two.get(10, TimeUnit.SECONDS);
            assertEquals(609, a + b); // one 200 and one 409
        }
        assertEquals(1, db.queryForObject("select count(*) from transaction where account_id=? and direction='debit'", Integer.class, f.account));
    }

    @Test
    void concurrentRetriesCreateOnlyOneTransaction() throws Exception {
        Fixture f = fixture();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = pool.submit(() -> { start.await(); return credit(f, "concurrent-retry", "100").andReturn().getResponse().getStatus(); });
            Future<Integer> two = pool.submit(() -> { start.await(); return credit(f, "concurrent-retry", "100").andReturn().getResponse().getStatus(); });
            start.countDown();
            assertEquals(200, one.get(10, TimeUnit.SECONDS));
            assertEquals(200, two.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, db.queryForObject("select count(*) from transaction where account_id=?", Integer.class, f.account));
    }
}
