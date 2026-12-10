package com.hirehub.dao;

import com.hirehub.exception.DatabaseException;
import com.hirehub.model.Employer;
import com.hirehub.model.JobSeeker;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcUserDaoTest {

    @Test
    void save_happyPath_commitsRestoresAutoCommitAndClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = 42L;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                "Alice", "alice@example.com", "hashed", "9999999999", "Java", "B.Tech");

        var saved = dao.save(seeker);

        assertEquals(42L, saved.getId());
        assertEquals(1, state.commitCount);
        assertEquals(0, state.rollbackCount);
        assertTrue(state.autoCommit);
        assertTrue(state.closed);
        assertEquals(List.of(false, true), state.autoCommitHistory);
    }

    @Test
    void save_whenRestoreAutoCommitThrows_stillClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = 7L;
        state.throwOnSetAutoCommitTrue = true;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        Employer employer = new Employer(
                "Bob", "bob@example.com", "hashed", "Acme", "Software");

        dao.save(employer);

        assertEquals(1, state.commitCount);
        assertTrue(state.closed, "Connection must still be closed when setAutoCommit(true) throws.");
    }

    @Test
    void save_whenProfileInsertThrowsSqlException_rollsBackAndClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = 10L;
        state.throwSqlOnStatementIndex = 2;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                "Carol", "carol@example.com", "hashed", "123", "SQL", "BS");

        DatabaseException ex = assertThrows(DatabaseException.class, () -> dao.save(seeker));

        assertInstanceOf(SQLException.class, ex.getCause());
        assertEquals(0, state.commitCount);
        assertEquals(1, state.rollbackCount);
        assertTrue(state.autoCommit);
        assertTrue(state.closed);
    }

    @Test
    void save_whenMissingGeneratedKeysThrowsRuntimeException_rollsBackAndClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = null; // triggers DatabaseException inside save()
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                "Dave", "dave@example.com", "hashed", "123", "Java", "MS");

        DatabaseException ex = assertThrows(DatabaseException.class, () -> dao.save(seeker));

        assertEquals("Failed to retrieve generated user ID.", ex.getMessage());
        assertEquals(0, state.commitCount);
        assertEquals(1, state.rollbackCount);
        assertTrue(state.autoCommit);
        assertTrue(state.closed);
    }

    @Test
    void save_whenRollbackFails_doesNotRestoreAutoCommitAndStillClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = 15L;
        state.throwSqlOnStatementIndex = 2;
        state.throwOnRollback = true;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        Employer employer = new Employer(
                "Eve", "eve@example.com", "hashed", "TechCo", "Cloud");

        DatabaseException ex = assertThrows(DatabaseException.class, () -> dao.save(employer));

        assertInstanceOf(SQLException.class, ex.getCause());
        assertEquals(1, ex.getCause().getSuppressed().length);
        assertEquals(0, state.commitCount);
        assertEquals(1, state.rollbackCount);
        assertFalse(state.autoCommit, "Must not call setAutoCommit(true) if rollback failed.");
        assertEquals(List.of(false), state.autoCommitHistory);
        assertTrue(state.closed);
    }

    @Test
    void update_whenStatementThrowsSqlExceptionAndCleanupFails_rollsBackAndClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.throwSqlOnStatementIndex = 2;
        state.throwOnSetAutoCommitTrue = true;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                99L, "Frank", "frank@example.com", "hashed", "555", "Go", "MS");

        DatabaseException ex = assertThrows(DatabaseException.class, () -> dao.update(seeker));

        assertInstanceOf(SQLException.class, ex.getCause());
        assertEquals(0, state.commitCount);
        assertEquals(1, state.rollbackCount);
        assertTrue(state.closed);
    }

    @Test
    void update_whenRuntimeExceptionOccurs_rollsBackPreservesExceptionAndClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        RuntimeException boom = new IllegalStateException("Simulated driver failure");
        state.runtimeExceptionOnStatementIndex = 2;
        state.runtimeExceptionToThrow = boom;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        Employer employer = new Employer(
                50L, "Grace", "grace@example.com", "hashed", "GraceCo", "AI");

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class, () -> dao.update(employer));

        assertSame(boom, thrown);
        assertEquals(0, state.commitCount);
        assertEquals(1, state.rollbackCount);
        assertTrue(state.autoCommit);
        assertTrue(state.closed);
    }

    @Test
    void update_happyPath_commitsRestoresAutoCommitAndClosesConnection() {
        RecordingConnectionState state = new RecordingConnectionState();
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                77L, "Henry", "henry@example.com", "hashed", "555", "Java", "BS");

        dao.update(seeker);

        assertEquals(1, state.commitCount);
        assertEquals(0, state.rollbackCount);
        assertTrue(state.autoCommit);
        assertTrue(state.closed);
        assertEquals(List.of(false, true), state.autoCommitHistory);
    }

    @Test
    void save_whenCommitSucceedsButCloseThrows_preservesCommitOutcomeWithoutThrowing() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = 88L;
        state.throwOnClose = true;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                "Ivy", "ivy@example.com", "hashed", "555", "SQL", "MS");

        PrintStream originalErr = System.err;
        ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
        try {
            var saved = dao.save(seeker);

            assertEquals(88L, saved.getId());
            assertEquals(1, state.commitCount);
            assertEquals(0, state.rollbackCount);
            assertTrue(state.closed, "Connection.close() must have been invoked.");

            String logs = capturedErr.toString(StandardCharsets.UTF_8);
            assertTrue(logs.contains("save-close"));
            assertTrue(logs.contains("SQLState=08003"));
            assertTrue(logs.contains("errorCode=9001"));
            assertFalse(logs.contains("Simulated close failure"));
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void save_whenPreCommitSqlExceptionAndCloseThrows_throwsDatabaseExceptionWithCloseSuppressed() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.generatedKey = 12L;
        state.throwSqlOnStatementIndex = 2;
        state.throwOnClose = true;
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        Employer employer = new Employer(
                "Jack", "jack@example.com", "hashed", "JackCo", "Ops");

        DatabaseException ex = assertThrows(DatabaseException.class, () -> dao.save(employer));

        assertInstanceOf(SQLException.class, ex.getCause());
        assertEquals(0, state.commitCount);
        assertEquals(1, state.rollbackCount);
        assertTrue(state.closed);
        assertEquals(1, ex.getSuppressed().length);
        assertInstanceOf(SQLException.class, ex.getSuppressed()[0]);
    }

    @Test
    void save_whenSqlExceptionContainsSensitiveData_logsOnlyCodesWithoutMessageOrStackTrace() {
        RecordingConnectionState state = new RecordingConnectionState();
        state.throwSqlOnStatementIndex = 1;
        state.sqlExceptionToThrow = new SQLException(
                "Duplicate entry 'sensitive.email@example.com' with password=PlainSecret! and hash=65536:salt:secretHash",
                "23000",
                1062);
        JdbcUserDao dao = new JdbcUserDao(() -> createProxyConnection(state));

        JobSeeker seeker = new JobSeeker(
                "Kate", "sensitive.email@example.com", "65536:salt:secretHash", "555", "Java", "BS");

        PrintStream originalErr = System.err;
        ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
        try {
            assertThrows(DatabaseException.class, () -> dao.save(seeker));

            String logs = capturedErr.toString(StandardCharsets.UTF_8);
            assertTrue(logs.contains("SQLState=23000"));
            assertTrue(logs.contains("errorCode=1062"));
            assertFalse(logs.contains("sensitive.email@example.com"));
            assertFalse(logs.contains("PlainSecret!"));
            assertFalse(logs.contains("65536:salt:secretHash"));
            assertFalse(logs.contains("Duplicate entry"));
            assertFalse(logs.contains("\tat "));
        } finally {
            System.setErr(originalErr);
        }
    }

    private static Connection createProxyConnection(RecordingConnectionState state) {
        return (Connection) Proxy.newProxyInstance(
                JdbcUserDaoTest.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getAutoCommit":
                            return state.autoCommit;
                        case "setAutoCommit":
                            boolean value = (Boolean) args[0];
                            if (value && state.throwOnSetAutoCommitTrue) {
                                throw new SQLException("Simulated setAutoCommit(true) failure");
                            }
                            state.autoCommit = value;
                            state.autoCommitHistory.add(value);
                            return null;
                        case "commit":
                            state.commitCount++;
                            return null;
                        case "rollback":
                            state.rollbackCount++;
                            if (state.throwOnRollback) {
                                throw new SQLException("Simulated rollback failure");
                            }
                            return null;
                        case "close":
                            state.closed = true;
                            if (state.throwOnClose) {
                                throw new SQLException(
                                        "Simulated close failure", "08003", 9001);
                            }
                            return null;
                        case "isClosed":
                            return state.closed;
                        case "prepareStatement":
                            state.statementCounter++;
                            int currentStmt = state.statementCounter;
                            return createProxyStatement(state, currentStmt);
                        default:
                            return defaultReturn(method.getReturnType());
                    }
                });
    }

    private static PreparedStatement createProxyStatement(
            RecordingConnectionState state, int statementIndex) {

        return (PreparedStatement) Proxy.newProxyInstance(
                JdbcUserDaoTest.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "executeUpdate":
                            if (state.throwSqlOnStatementIndex == statementIndex) {
                                if (state.sqlExceptionToThrow != null) {
                                    throw state.sqlExceptionToThrow;
                                }
                                throw new SQLException("Simulated SQL failure on statement " + statementIndex);
                            }
                            if (state.runtimeExceptionOnStatementIndex == statementIndex) {
                                throw state.runtimeExceptionToThrow;
                            }
                            return 1;
                        case "getGeneratedKeys":
                            return createProxyResultSet(state.generatedKey);
                        case "close":
                            return null;
                        default:
                            return defaultReturn(method.getReturnType());
                    }
                });
    }

    private static ResultSet createProxyResultSet(Long generatedKey) {
        final boolean[] called = {false};
        return (ResultSet) Proxy.newProxyInstance(
                JdbcUserDaoTest.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "next":
                            if (!called[0] && generatedKey != null) {
                                called[0] = true;
                                return true;
                            }
                            return false;
                        case "getLong":
                            return generatedKey != null ? generatedKey : 0L;
                        case "close":
                            return null;
                        default:
                            return defaultReturn(method.getReturnType());
                    }
                });
    }

    private static Object defaultReturn(Class<?> returnType) {
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        return null;
    }

    private static final class RecordingConnectionState {
        boolean autoCommit = true;
        final List<Boolean> autoCommitHistory = new ArrayList<>();
        int commitCount = 0;
        int rollbackCount = 0;
        boolean closed = false;
        int statementCounter = 0;
        Long generatedKey = 1L;
        int throwSqlOnStatementIndex = -1;
        SQLException sqlExceptionToThrow;
        int runtimeExceptionOnStatementIndex = -1;
        RuntimeException runtimeExceptionToThrow;
        boolean throwOnRollback = false;
        boolean throwOnSetAutoCommitTrue = false;
        boolean throwOnClose = false;
    }
}
