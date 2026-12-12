package ir.rahgozin.wallet.application.wallet;

import ir.rahgozin.wallet.application.common.AbstractEntity;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import lombok.NoArgsConstructor;

@Getter
@Setter
@ToString(exclude = "account")
@Table
@Entity
@NoArgsConstructor
@AllArgsConstructor
public class Transaction extends AbstractEntity {
    @Column(unique = true, nullable = false, length = 128)
    private String requestId;

    @ManyToOne(optional = false)
    @JoinColumn(name = "account_id")

    private Account account;
    private String direction;
    private Double amount;

}
