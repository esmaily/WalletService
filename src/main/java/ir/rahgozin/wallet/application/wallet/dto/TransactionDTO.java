package ir.rahgozin.wallet.application.wallet.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class TransactionDTO {
    private Long account;
    private Double amount;
    private Long id;
    private String requestId;
    private String direction;
}
