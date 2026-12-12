package ir.rahgozin.wallet.infrastructure.api;

import ir.rahgozin.wallet.application.wallet.WalletService;
import ir.rahgozin.wallet.application.wallet.AccountNotFoundException;
import ir.rahgozin.wallet.application.wallet.WalletOperationException;
import org.springframework.dao.DataIntegrityViolationException;
import java.sql.SQLException;
import ir.rahgozin.wallet.application.wallet.command.CreateAccountCommand;
import ir.rahgozin.wallet.application.wallet.command.CreditAccountCommand;
import ir.rahgozin.wallet.application.wallet.command.DebitAccountCommand;
import ir.rahgozin.wallet.application.wallet.query.AccountBalanceQuery;
import ir.rahgozin.wallet.application.wallet.query.TransactionQuery;
import ir.rahgozin.wallet.infrastructure.api.resources.CreateAccountRequest;
import ir.rahgozin.wallet.infrastructure.api.resources.CreditAccountRequest;
import ir.rahgozin.wallet.infrastructure.api.resources.DebitAccountRequest;
import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.convert.ConversionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@Log4j2
@RestController
@RequestMapping(value = "/wallet")
public class WalletController {
    private final static Map<String, Integer> requestCounter = new HashMap<>();
    private final int limitation = 5;

    @Autowired
    private WalletService walletService;
    @Autowired
    private ConversionService conversionService;

    @ExceptionHandler(AccountNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleAccountNotFound(AccountNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(WalletOperationException.class)
    public ResponseEntity<Map<String, String>> handleWalletOperation(WalletOperationException exception) {
        HttpStatus status = exception.getKind() == WalletOperationException.Kind.INVALID_REQUEST
                ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> handleDataIntegrity(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "Unique value already exists"));
            }
        }
        throw exception;
    }


    @PostMapping(path = "/create")
    public ResponseEntity<?> createAccount(@RequestBody CreateAccountRequest request) {

        CreateAccountCommand createAccountCommand = conversionService.convert(request, CreateAccountCommand.class);

        return ResponseEntity.ok(walletService.createAccount(createAccountCommand));
    }

    @PostMapping(path = "/credit")
    public ResponseEntity<?> creditAccount(@RequestBody CreditAccountRequest request) {

        CreditAccountCommand creditAccountCommand = conversionService.convert(request, CreditAccountCommand.class);

        return ResponseEntity.ok(walletService.creditAccount(creditAccountCommand));
    }

    @PostMapping(path = "/debit")
    public ResponseEntity<?> debitAccount(@RequestBody DebitAccountRequest request) {
        DebitAccountCommand debitAccountCommand = conversionService.convert(request, DebitAccountCommand.class);
        return ResponseEntity.ok(walletService.debitAccount(debitAccountCommand));
    }

    @PostMapping(path = "/balance")
    public ResponseEntity<?> accountBalance(@RequestParam("customerId") String customerId) {
        Long parsedCustomerId;
        try {
            parsedCustomerId = Long.valueOf(customerId);
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "customerId must be a numeric customer ID, not an account UUID"));
        }

        if (requestCounter.containsKey(customerId)) {
            Integer counter = requestCounter.get(customerId);
            if (counter > limitation) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
            }
            requestCounter.replace(customerId, counter + 1);
        } else {
            requestCounter.put(customerId, 1);
        }

        AccountBalanceQuery query = new AccountBalanceQuery();
        query.setCustomerId(parsedCustomerId);
        return ResponseEntity.ok(walletService.accountBalance(query));
    }

    @PostMapping(path = "/transactions")
    public ResponseEntity<?> transactionList(@RequestParam("customerId") String customerId,
                                             @RequestParam(required = false) String direction,
                                             @RequestParam(required = false) Double fromAmount,
                                             @RequestParam(required = false) Double toAmount) {
        Long parsedCustomerId;
        try {
            parsedCustomerId = Long.valueOf(customerId);
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "customerId must be a numeric customer ID, not an account UUID"));
        }
        TransactionQuery query = new TransactionQuery();
        query.setCustomerId(parsedCustomerId);
        query.setDirection(direction);
        query.setFromAmount(fromAmount);
        query.setToAmount(toAmount);
        return ResponseEntity.ok(walletService.listTransactions(query));
    }
}
