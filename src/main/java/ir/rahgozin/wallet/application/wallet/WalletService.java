package ir.rahgozin.wallet.application.wallet;

import ir.rahgozin.wallet.application.common.NotificationService;
import ir.rahgozin.wallet.application.customer.Customer;
import ir.rahgozin.wallet.application.customer.CustomerRepository;
import ir.rahgozin.wallet.application.wallet.Account.AccountType;
import ir.rahgozin.wallet.application.wallet.command.CreateAccountCommand;
import ir.rahgozin.wallet.application.wallet.command.CreditAccountCommand;
import ir.rahgozin.wallet.application.wallet.command.DebitAccountCommand;
import ir.rahgozin.wallet.application.wallet.dto.AccountBalanceDTO;
import ir.rahgozin.wallet.application.wallet.dto.CreditAccountDTO;
import ir.rahgozin.wallet.application.wallet.dto.DebitAccountDTO;
import ir.rahgozin.wallet.application.wallet.dto.TransactionDTO;
import ir.rahgozin.wallet.application.wallet.query.AccountBalanceQuery;
import ir.rahgozin.wallet.application.wallet.query.TransactionQuery;
import lombok.AllArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Log4j2
@Service
@AllArgsConstructor
public class WalletService {
    private AccountRepository accountRepository;
    private NotificationService notificationService;
    private CustomerRepository customerRepository;
    private TransactionRepository transactionRepository;

    @Transactional
    public String createAccount(CreateAccountCommand command) {
        Account account = new Account();
        Customer customer = new Customer();
        customer.setMobile(command.getMobile());
        customer.setFirstName(command.getFirstName());
        customer.setLastName(command.getLastName());
        customer.setNationalCode(command.getNationalCode());
        account.setOwner(customerRepository.save(customer));
        account.setTransactions(Set.of());
        account.setType(AccountType.valueOf(command.getType()));
        account.setNumber(UUID.randomUUID().toString());
        accountRepository.save(account);
        return account.getNumber();
    }

    @Transactional
    public CreditAccountDTO creditAccount(CreditAccountCommand command) {
        validateRequest(command.getRequestId(), command.getAmount());
        if (command.getAccountNumber() == null || command.getAccountNumber().isBlank()) {
            throw invalid("accountNumber is required");
        }
        Account account = accountRepository.findByNumberForUpdate(command.getAccountNumber())
                .orElseThrow(() -> new AccountNotFoundException(command.getAccountNumber()));
        Optional<Transaction> previous = existingRequest(command.getRequestId(), account, "credit", command.getAmount());
        if (previous.isPresent()) {
            return new CreditAccountDTO(account.getNumber(), previous.get().getAmount());
        }
        Transaction transaction = new Transaction(command.getRequestId(), account, "credit", command.getAmount());
        transactionRepository.save(transaction);
        notifyAfterCommit(account.getOwner().getMobile(), "deposit request of " + command.getAmount() + " has been successfully processed.");
        return new CreditAccountDTO(account.getNumber(), transaction.getAmount());
    }

    @Transactional
    public DebitAccountDTO debitAccount(DebitAccountCommand command) {
        validateRequest(command.getRequestId(), command.getAmount());
        if (command.getAccountNumber() == null || command.getAccountNumber() <= 0) {
            throw invalid("accountNumber must be a positive numeric account ID");
        }
        Account account = accountRepository.findByIdForUpdate(command.getAccountNumber())
                .orElseThrow(() -> new AccountNotFoundException(String.valueOf(command.getAccountNumber())));
        Optional<Transaction> previous = existingRequest(command.getRequestId(), account, "debit", command.getAmount());
        if (previous.isPresent()) {
            return new DebitAccountDTO(account.getNumber(), previous.get().getAmount());
        }
        if (balance(account.getId()).compareTo(BigDecimal.valueOf(command.getAmount())) < 0) {
            throw new WalletOperationException(WalletOperationException.Kind.CONFLICT, "Insufficient balance");
        }
        Transaction transaction = new Transaction(command.getRequestId(), account, "debit", command.getAmount());
        transactionRepository.save(transaction);
        notifyAfterCommit(account.getOwner().getMobile(), "withdrawal request of " + command.getAmount() + " has been successfully processed.");
        return new DebitAccountDTO(account.getNumber(), transaction.getAmount());
    }

    @Transactional(readOnly = true)
    public List<AccountBalanceDTO> accountBalance(AccountBalanceQuery query) {
        return accountRepository.findByOwnerId(query.getCustomerId()).stream()
                .map(account -> {
                    AccountBalanceDTO result = new AccountBalanceDTO();
                    result.setNumber(account.getId());
                    result.setAmount(balance(account.getId()).doubleValue());
                    return result;
                }).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<TransactionDTO> listTransactions(TransactionQuery query) {
        return transactionRepository.findByAccountOwnerIdOrderByIdAsc(query.getCustomerId()).stream()
                .filter(t -> query.getDirection() == null || query.getDirection().equalsIgnoreCase(t.getDirection()))
                .filter(t -> query.getFromAmount() == null || t.getAmount() >= query.getFromAmount())
                .filter(t -> query.getToAmount() == null || t.getAmount() <= query.getToAmount())
                .map(t -> new TransactionDTO(t.getAccount().getId(), t.getAmount(), t.getId(), t.getRequestId(), t.getDirection()))
                .toList();
    }

    private BigDecimal balance(Long accountId) {
        BigDecimal total = BigDecimal.ZERO;
        for (Transaction transaction : transactionRepository.findByAccountIdOrderByIdAsc(accountId)) {
            BigDecimal amount = BigDecimal.valueOf(transaction.getAmount());
            switch (transaction.getDirection().toLowerCase(Locale.ROOT)) {
                case "credit", "deposit" -> total = total.add(amount);
                case "debit", "withdrawal" -> total = total.subtract(amount);
                default -> throw new IllegalStateException("Unknown transaction direction: " + transaction.getDirection());
            }
        }
        return total;
    }

    private Optional<Transaction> existingRequest(String requestId, Account account, String direction, Double amount) {
        Optional<Transaction> previous = transactionRepository.findByRequestId(requestId);
        if (previous.isPresent()) {
            Transaction saved = previous.get();
            if (!saved.getAccount().getId().equals(account.getId()) || !direction.equals(saved.getDirection())
                    || BigDecimal.valueOf(saved.getAmount()).compareTo(BigDecimal.valueOf(amount)) != 0) {
                throw new WalletOperationException(WalletOperationException.Kind.CONFLICT, "requestId was already used for a different operation");
            }
        }
        return previous;
    }

    private void validateRequest(String requestId, Double amount) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 128 || !requestId.equals(requestId.trim())) {
            throw invalid("requestId is required, must have at most 128 characters and no surrounding whitespace");
        }
        if (amount == null || !Double.isFinite(amount) || amount <= 0 || amount > 999999999999.99
                || BigDecimal.valueOf(amount).stripTrailingZeros().scale() > 2) {
            throw invalid("amount must be positive, finite, at most 999999999999.99, and have at most two decimal places");
        }
    }

    private WalletOperationException invalid(String message) {
        return new WalletOperationException(WalletOperationException.Kind.INVALID_REQUEST, message);
    }

    private void notifyAfterCommit(String mobile, String message) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            notificationService.send(mobile, message);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    notificationService.send(mobile, message);
                } catch (RuntimeException exception) {
                    // The financial transaction has already committed; never report it as failed.
                    log.error("Unable to schedule wallet notification after commit", exception);
                }
            }
        });
    }
}
