package com.example.exceptions;

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

// Tells "the database or Redis is down or over its quota" apart from bugs, which must stay a 500.
public final class DependencyOutage {

    static final String MESSAGE = "Service temporarily unavailable";
    private static final String RETRY_AFTER_SECONDS = "30";

    private DependencyOutage() {
    }

    public static boolean isCauseOf(Throwable failure) {
        // Bucket4j wraps some command errors in a plain RedisException, so the command error decides when there is one.
        RedisCommandExecutionException commandError = null;
        boolean outage = false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof RedisCommandExecutionException error) {
                commandError = error;
            }
            outage |= isOutage(cause);
        }
        return commandError != null ? isRedisOutOfCapacity(commandError) : outage;
    }

    public static ResponseEntity<ErrorResponse> response() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(new ErrorResponse(HttpStatus.SERVICE_UNAVAILABLE.value(), MESSAGE, LocalDateTime.now()));
    }

    private static boolean isOutage(Throwable cause) {
        return cause instanceof RedisException
                || cause instanceof DataAccessResourceFailureException
                || cause instanceof QueryTimeoutException
                || cause instanceof CannotCreateTransactionException
                || cause instanceof TransactionTimedOutException
                || cause instanceof SQLException error && isDatabaseOutage(error);
    }

    private static boolean isDatabaseOutage(SQLException error) {
        String state = Objects.toString(error.getSQLState(), "");
        String message = Objects.toString(error.getMessage(), "");
        return error instanceof SQLTransientConnectionException
                || error instanceof SQLNonTransientConnectionException
                || error instanceof SQLTimeoutException
                // 08: connection lost, 53: out of resources, 57P: server shutting down or starting
                || state.startsWith("08") || state.startsWith("53") || state.startsWith("57P")
                // Neon reports an exhausted quota as a generic internal error
                || state.equals("XX000") && message.contains("quota")
                // Hikari's answer once it has discarded a broken connection, for example on the rollback
                || message.equals("Connection is closed");
    }

    // Upstash refuses commands over a healthy connection when a quota runs out, so only the text identifies it.
    private static boolean isRedisOutOfCapacity(RedisCommandExecutionException error) {
        String message = Objects.toString(error.getMessage(), "").toLowerCase(Locale.ROOT);
        return message.startsWith("oom ") || message.startsWith("loading ")
                || Stream.of("limit exceeded", "quota exceeded", "max concurrent connections", "max number of clients")
                        .anyMatch(message::contains);
    }
}
