package ir.rahgozin.wallet.application.wallet.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;


@AllArgsConstructor
@Getter
public class CreditAccountDTO {
    private String accountNumber;
    private Double amount;
}
