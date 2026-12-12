package ir.rahgozin.wallet.application.wallet;

import ir.rahgozin.wallet.application.wallet.command.CreateAccountCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:createAccountIntegrationTest")
@AutoConfigureMockMvc
@TestExecutionListeners(DependencyInjectionTestExecutionListener.class)
class CreateAccountIntegrationTest {
    @Autowired
    private WalletService walletService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void createsAccountWithPersistedOwner() throws Exception {
        CreateAccountCommand command = command("0012345678", "CHECKING");

        String number = mockMvc.perform(post("/wallet/wallet/create")
                        .contextPath("/wallet")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nationalCode":"0012345678","firstName":"Test",
                                 "lastName":"Customer","mobile":"09120000000","type":"CHECKING"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertNotNull(number);
        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from account a join customer c on a.owner_id = c.id " +
                        "where a.number = ? and c.national_code = ?", Integer.class,
                number, command.getNationalCode()));
    }

    @Test
    void rollsBackCustomerWhenAccountCreationFails() {
        CreateAccountCommand command = command("0098765432", "INVALID");

        assertThrows(IllegalArgumentException.class, () -> walletService.createAccount(command));

        assertEquals(0, jdbcTemplate.queryForObject(
                "select count(*) from customer where national_code = ?", Integer.class,
                command.getNationalCode()));
    }

    private CreateAccountCommand command(String nationalCode, String type) {
        CreateAccountCommand command = new CreateAccountCommand();
        command.setNationalCode(nationalCode);
        command.setFirstName("Test");
        command.setLastName("Customer");
        command.setMobile("09120000000");
        command.setType(type);
        return command;
    }
}
