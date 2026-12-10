package com.hirehub.util;

import org.junit.jupiter.api.Test;

import javax.servlet.ServletContext;
import javax.servlet.ServletContextEvent;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseLifecycleListenerTest {

    @Test
    void contextDestroyed_executesAllCleanupStepsInOrder() {
        List<String> order = new ArrayList<>();
        DatabaseLifecycleListener listener = new DatabaseLifecycleListener(
                () -> order.add("closePool"),
                () -> order.add("deregisterDrivers"),
                () -> order.add("abandonedCleanup"));

        listener.contextDestroyed(dummyEvent());

        assertEquals(
                List.of("closePool", "deregisterDrivers", "abandonedCleanup"),
                order);
    }

    @Test
    void contextDestroyed_whenFirstStepFails_runsRemainingStepsAndPropagatesSafely() {
        List<String> order = new ArrayList<>();
        RuntimeException firstFailure = new IllegalStateException(
                "Pool shutdown error jdbc:mysql://admin:secretPass@host:3306/hirehub?password=topSecret");
        DatabaseLifecycleListener listener = new DatabaseLifecycleListener(
                () -> {
                    order.add("closePool");
                    throw firstFailure;
                },
                () -> order.add("deregisterDrivers"),
                () -> order.add("abandonedCleanup"));

        PrintStream originalErr = System.err;
        ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
        try {
            IllegalStateException thrown = assertThrows(
                    IllegalStateException.class,
                    () -> listener.contextDestroyed(dummyEvent()));

            assertSame(firstFailure, thrown);
            assertEquals(
                    List.of("closePool", "deregisterDrivers", "abandonedCleanup"),
                    order);

            String logs = capturedErr.toString(StandardCharsets.UTF_8);
            assertTrue(logs.contains("closePool"));
            assertFalse(logs.contains("secretPass"));
            assertFalse(logs.contains("topSecret"));
            assertTrue(logs.contains("admin:***@host:3306/hirehub"));
            assertTrue(logs.contains("password=***"));
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void contextDestroyed_whenAllStepsFail_runsAllStepsSuppressesSecondaryFailuresAndLogsEach() {
        List<String> order = new ArrayList<>();
        RuntimeException failure1 = new RuntimeException("step1 failure");
        RuntimeException failure2 = new RuntimeException("step2 failure");
        RuntimeException failure3 = new RuntimeException("step3 failure");

        DatabaseLifecycleListener listener = new DatabaseLifecycleListener(
                () -> {
                    order.add("closePool");
                    throw failure1;
                },
                () -> {
                    order.add("deregisterDrivers");
                    throw failure2;
                },
                () -> {
                    order.add("abandonedCleanup");
                    throw failure3;
                });

        PrintStream originalErr = System.err;
        ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
        try {
            RuntimeException thrown = assertThrows(
                    RuntimeException.class,
                    () -> listener.contextDestroyed(dummyEvent()));

            assertSame(failure1, thrown);
            assertEquals(2, thrown.getSuppressed().length);
            assertSame(failure2, thrown.getSuppressed()[0]);
            assertSame(failure3, thrown.getSuppressed()[1]);
            assertEquals(
                    List.of("closePool", "deregisterDrivers", "abandonedCleanup"),
                    order);

            String logs = capturedErr.toString(StandardCharsets.UTF_8);
            assertTrue(logs.contains("closePool"));
            assertTrue(logs.contains("deregisterAppDrivers"));
            assertTrue(logs.contains("abandonedConnectionCleanup"));
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void contextDestroyed_whenSecondAndThirdStepsFail_runsAllAndPropagatesSecondWithThirdSuppressed() {
        List<String> order = new ArrayList<>();
        RuntimeException failure2 = new RuntimeException("driver failure");
        RuntimeException failure3 = new RuntimeException("cleanup thread failure");

        DatabaseLifecycleListener listener = new DatabaseLifecycleListener(
                () -> order.add("closePool"),
                () -> {
                    order.add("deregisterDrivers");
                    throw failure2;
                },
                () -> {
                    order.add("abandonedCleanup");
                    throw failure3;
                });

        PrintStream originalErr = System.err;
        ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
        try {
            RuntimeException thrown = assertThrows(
                    RuntimeException.class,
                    () -> listener.contextDestroyed(dummyEvent()));

            assertSame(failure2, thrown);
            assertEquals(1, thrown.getSuppressed().length);
            assertSame(failure3, thrown.getSuppressed()[0]);
            assertEquals(
                    List.of("closePool", "deregisterDrivers", "abandonedCleanup"),
                    order);
        } finally {
            System.setErr(originalErr);
        }
    }

    private static ServletContextEvent dummyEvent() {
        ServletContext ctx = (ServletContext) Proxy.newProxyInstance(
                DatabaseLifecycleListenerTest.class.getClassLoader(),
                new Class<?>[]{ServletContext.class},
                (proxy, method, args) -> null);
        return new ServletContextEvent(ctx);
    }
}
