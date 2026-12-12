package ir.rahgozin.wallet.application.wallet;

public class WalletOperationException extends RuntimeException {
    public enum Kind { INVALID_REQUEST, CONFLICT }

    private final Kind kind;

    public WalletOperationException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
