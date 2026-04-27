package uz.zyrak.admin.config;


import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import uz.zyrak.admin.auth.AccountPendingDeletionException;
import uz.zyrak.admin.subscription.PlanLimitException;
import uz.zyrak.gemini.TokenBudgetExceededException;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Translates common exceptions into consistent JSON responses:
 * <p>
 * {
 * "status": 404,
 * "error":  "Not Found",
 * "message": "Group not found for ID: 123",
 * "timestamp": "2025-01-01T12:00:00Z"
 * }
 */
@Slf4j
@RestControllerAdvice(basePackages = "uz.zyrak.admin")
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(
            MethodArgumentNotValidException ex) {

        Map<String, String> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        FieldError::getField,
                        fe -> fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "invalid",
                        (a, b) -> a));  // keep first if duplicate field

        return ResponseEntity.badRequest().body(Map.of(
                "status", 400,
                "error", "Validation Failed",
                "fields", fieldErrors,
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    @ExceptionHandler(PlanLimitException.class)
    public ResponseEntity<Map<String, Object>> handlePlanLimit(PlanLimitException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                "status", 403,
                "error", "Plan Limit Reached",
                "limitType", ex.getLimitType(),
                "currentPlan", ex.getCurrentPlan().name(),
                "requiredPlan", ex.getRequiredPlan().name(),
                "message", ex.getMessage(),
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    @ExceptionHandler(TokenBudgetExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTokenBudget(TokenBudgetExceededException ex) {
        log.error("[Gemini API] Token budget exceeded: {}", ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                "status", 429,
                "error", "Token budget exceeded",
                "message", ex.getMessage(),
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler({BadCredentialsException.class, DisabledException.class})
    public ResponseEntity<Map<String, Object>> handleBadCredentials(RuntimeException ex) {
        return error(HttpStatus.UNAUTHORIZED, "Invalid credentials or account disabled.");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex) {
        return error(HttpStatus.FORBIDDEN, "Access denied.");
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(NoSuchElementException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(IllegalStateException ex) {
        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneric(Exception ex) {
        log.error("[AdminAPI] Unhandled exception: {}", ex.getMessage(), ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");
    }

    @ExceptionHandler(AccountPendingDeletionException.class)
    public ResponseEntity<Map<String, Object>> handlePendingDeletion(
            AccountPendingDeletionException ex) {
        return ResponseEntity.status(423).body(Map.of(
                "status", 423,
                "error", "Account Pending Deletion",
                "errorCode", "ACCOUNT_PENDING_DELETION",
                "username", ex.getUsername(),
                "scheduledDeleteAt", ex.getScheduledDeleteAt().toString(),
                "message", "This account has a pending deletion request.",
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of(
                "status", status.value(),
                "error", status.getReasonPhrase(),
                "message", message != null ? message : "",
                "timestamp", OffsetDateTime.now().toString()
        ));
    }
}