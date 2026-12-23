package com.example.exceptions;

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import org.hibernate.exception.JDBCConnectionException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.TransactionTimedOutException;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyOutageTest {

    private static final RedisCommandExecutionException UPSTASH_QUOTA = new RedisCommandExecutionException(
            "ERR max requests limit exceeded. Limit: 500000, Usage: 500000.");

    static Stream<Throwable> outages() {
        return Stream.of(
                new RedisConnectionFailureException("Unable to connect to Redis"),
                new RedisConnectionException("Unable to connect"),
                new RedisCommandTimeoutException("Command timed out after 5 second(s)"),
                new RedisException("Connection closed"),
                new QueryTimeoutException("Redis command timed out"),
                new RedisSystemException("Error in execution", UPSTASH_QUOTA),
                UPSTASH_QUOTA,
                new RedisException("Unexpected", new ExecutionException(UPSTASH_QUOTA)),
                new RedisCommandExecutionException("ERR max daily request limit exceeded. Limit: 10000, Usage: 10000."),
                new RedisCommandExecutionException("ERR max concurrent connections exceeded"),
                new RedisCommandExecutionException("OOM command not allowed when used memory > 'maxmemory'."),
                new DataAccessResourceFailureException("Unable to acquire JDBC Connection"),
                new CannotCreateTransactionException("Could not open JPA EntityManager for transaction"),
                new TransactionTimedOutException("deadline"),
                new JDBCConnectionException("Unable to acquire JDBC Connection", new SQLException("closed", "08003")),
                new RuntimeException(new SQLTransientConnectionException("HikariPool-1 - Connection is not available")),
                new RuntimeException(new SQLException("terminating connection due to administrator command", "57P01")),
                new RuntimeException(new SQLException("too many connections", "53300")),
                new RuntimeException(new SQLException("Your account or project has exceeded the compute time quota.", "XX000")),
                new TransactionSystemException("Could not roll back JPA transaction", new SQLException("Connection is closed")));
    }

    static Stream<Throwable> otherFailures() {
        return Stream.of(
                new RuntimeException("bug"),
                new IllegalStateException("bug", new NullPointerException()),
                new ResourceNotFoundException("Expense not found"),
                new RedisSystemException("Error in execution", new RedisCommandExecutionException(
                        "WRONGTYPE Operation against a key holding the wrong kind of value")),
                new RedisException("Unexpected", new ExecutionException(new RedisCommandExecutionException("ERR syntax error"))),
                new RedisCommandExecutionException("ERR max request size exceeded"),
                new DataIntegrityViolationException("duplicate key", new SQLException("duplicate key", "23505")),
                new CannotAcquireLockException("deadlock", new SQLException("deadlock detected", "40P01")),
                new JpaSystemException(new RuntimeException("numeric field overflow", new SQLException("overflow", "22003"))),
                new RuntimeException(new SQLException("internal error", "XX000")));
    }

    @ParameterizedTest
    @MethodSource("outages")
    void isCauseOf_dependencyDownOrOverQuota_isTrue(Throwable failure) {
        assertThat(DependencyOutage.isCauseOf(failure)).isTrue();
        assertThat(DependencyOutage.isCauseOf(new RuntimeException("wrapper", failure))).isTrue();
    }

    @ParameterizedTest
    @MethodSource("otherFailures")
    void isCauseOf_anyOtherFailure_isFalse(Throwable failure) {
        assertThat(DependencyOutage.isCauseOf(failure)).isFalse();
    }
}
