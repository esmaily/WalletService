package ir.rahgozin.wallet.infrastructure.kafka;

public class InvalidKycEventException extends RuntimeException {
    public InvalidKycEventException(String message) {
        super(message);
    }

    public InvalidKycEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
