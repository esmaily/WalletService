package ir.rahgozin.wallet.application.customer.kyc;

import ir.rahgozin.wallet.application.customer.Customer;
import ir.rahgozin.wallet.application.customer.CustomerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CustomerVerificationService {
    private final CustomerRepository customerRepository;

    @Transactional
    public void handleByCustomerId(long customerId, boolean verificationResult) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new IllegalStateException("KYC customer not found by ID"));
        customer.setVerified(verificationResult);
    }

    @Transactional
    public void handleByNationalCode(String nationalCode, boolean verificationResult) {
        Customer customer = customerRepository.findByNationalCode(nationalCode);
        if (customer == null) {
            throw new IllegalStateException("KYC customer not found by national code");
        }
        customer.setVerified(verificationResult);
    }
}
