package uz.zyrak.telegram.managed;

public class ManagedBotApiException extends RuntimeException {
    public ManagedBotApiException(String message) {
        super(message);
    }
    public ManagedBotApiException(String message, Throwable cause) {
        super(message, cause);
    }
}