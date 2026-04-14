package uz.zyrak.admin.auth;

import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
public class AccountPendingDeletionException extends RuntimeException {

    private final String username;
    private final OffsetDateTime scheduledDeleteAt;

    public AccountPendingDeletionException(String username, OffsetDateTime scheduledDeleteAt) {
        super("Account is pending deletion");
        this.username = username;
        this.scheduledDeleteAt = scheduledDeleteAt;
    }
}