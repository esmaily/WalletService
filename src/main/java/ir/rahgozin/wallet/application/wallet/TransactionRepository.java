package ir.rahgozin.wallet.application.wallet;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {
    Optional<Transaction> findByRequestId(String requestId);
    boolean existsByRequestId(String requestId);
    List<Transaction> findByAccountIdOrderByIdAsc(Long accountId);
    List<Transaction> findByAccountOwnerIdOrderByIdAsc(Long customerId);
}
