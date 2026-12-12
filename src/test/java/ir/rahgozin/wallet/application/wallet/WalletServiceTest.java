package ir.rahgozin.wallet.application.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import ir.rahgozin.wallet.application.common.NotificationService;
import ir.rahgozin.wallet.application.customer.Customer;
import ir.rahgozin.wallet.application.customer.CustomerRepository;
import ir.rahgozin.wallet.application.wallet.dto.AccountBalanceDTO;
import ir.rahgozin.wallet.application.wallet.dto.TransactionDTO;
import ir.rahgozin.wallet.application.wallet.query.AccountBalanceQuery;
import ir.rahgozin.wallet.application.wallet.query.TransactionQuery;


@SpringJUnitConfig({
        WalletService.class
})
public class WalletServiceTest {

    @Autowired
    WalletService walletService;

    @MockBean
    AccountRepository accountRepository;

    @MockBean
    CustomerRepository customerRepository;

    @MockBean
    TransactionRepository transactionRepository;

    @MockBean
    NotificationService notificationService;


    @Test
    void givenCustomerWithNoTransaction_whenInquiryAccountBalanceMoreThanLimitCountPerDay_thenThrowException() {
        Long customerId = Long.valueOf(RandomStringUtils.randomNumeric(5));

        var accountOwner = new Customer();
        accountOwner.setId(customerId);

        var account = new Account();
        account.setId(1L);
        account.setOwner(accountOwner);


        var debitTransactions =  IntStream.rangeClosed(1, 10)
                .mapToObj(operand ->
                        new Transaction(RandomStringUtils.randomNumeric(5), account, "deposit",  10000.0 ))
                .collect(Collectors.toList());

        var withdrawalTransactions = IntStream.rangeClosed(1, 5).mapToObj(value ->
                new Transaction(RandomStringUtils.randomNumeric(5), account, "withdrawal", 10000.0)
        ).collect(Collectors.toList());

        List<Transaction> totalTransactions = new ArrayList<>();
        totalTransactions.addAll(debitTransactions);
        totalTransactions.addAll(withdrawalTransactions);

        Mockito.doReturn(List.of(account)).when(accountRepository).findByOwnerId(customerId);
        Mockito.doReturn(List.copyOf(totalTransactions)).when(transactionRepository).findByAccountIdOrderByIdAsc(1L);


        var accountBalanceQuery = new AccountBalanceQuery();
        accountBalanceQuery.setCustomerId(customerId);
        Optional<AccountBalanceDTO> accountBalanceDto = walletService.accountBalance(accountBalanceQuery).stream()
                .filter(accountBalanceDTO -> accountBalanceDTO.getNumber().equals(account.getId()))
                .findFirst();

        assertTrue(accountBalanceDto.isPresent());
        assertEquals(50000.0, accountBalanceDto.get().getAmount());
    }

    @Test
    void givenTransactionQuery_whenInquiryTransactionList_thenReturnCorrectQueriedList() {
        Long customerId = Long.valueOf(RandomStringUtils.randomNumeric(5));

        var accountOwner = new Customer();
        accountOwner.setId(customerId);

        var account = new Account();
        account.setId(1L);
        account.setOwner(accountOwner);

        var anotherCustomer = new Customer();
        anotherCustomer.setId(Long.valueOf(RandomStringUtils.randomNumeric(5)));

        var anotherAccount = new Account();
        anotherAccount.setId(1L);
        anotherAccount.setOwner(anotherCustomer);

        var mainAccountTransactions =  IntStream.rangeClosed(1, 10)
                .mapToObj(operand -> {
                    if (operand > 5)
                         return new Transaction(RandomStringUtils.randomNumeric(5), account, "deposit",  10000.0 );
                    else {
                        return new Transaction(RandomStringUtils.randomNumeric(5), account, "withdrawal",  5000.0 );
                    }
                })
                .collect(Collectors.toList());

        var withdrawalTransactions = IntStream.rangeClosed(1, 5).mapToObj(value ->
                new Transaction(RandomStringUtils.randomNumeric(5), anotherAccount, "withdrawal", 10000.0)
        ).collect(Collectors.toList());


        Mockito.doReturn(List.copyOf(mainAccountTransactions)).when(transactionRepository).findByAccountOwnerIdOrderByIdAsc(customerId);

        var transactionQuery = new TransactionQuery();
        transactionQuery.setDirection("deposit");
        transactionQuery.setCustomerId(customerId);
        transactionQuery.setFromAmount(6000.0);


        var transactions = walletService.listTransactions(transactionQuery);
        var sum = transactions.stream().map(TransactionDTO::getAmount).reduce(0D, (first, second) ->  first + second);
        
        assertEquals(50000, sum);
    }
}
