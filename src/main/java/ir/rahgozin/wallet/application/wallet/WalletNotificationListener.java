package ir.rahgozin.wallet.application.wallet;

import ir.rahgozin.wallet.application.common.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
@Log4j2
public class WalletNotificationListener {
    private final NotificationService notificationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWalletOperationCompleted(WalletOperationCompleted event) {
        try {
            notificationService.send(event.mobile(), event.message());
        } catch (RuntimeException exception) {
            log.error("Unable to schedule wallet notification after commit", exception);
        }
    }
}
