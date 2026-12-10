package com.hirehub.util;

import com.hirehub.exception.DatabaseException;
import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.servlet.ServletContext;
import javax.servlet.ServletContextEvent;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DBConnectionPoolTest {

    @AfterEach
    void tearDown() {
        DBConnection.closePool();
    }

    @Test
    void resolveConfig_prefersDbUrlOverIndividualVarsAndProperties() {
        Map<String, String> env = Map.of(
                "DB_URL", "jdbc:mysql://render-host:3306/prod_db?sslMode=VERIFY_CA",
                "DB_USER", "render_user",
                "DB_PASSWORD", "render_secret",
                "DB_HOST", "ignored_host",
                "DB_POOL_MAX_SIZE", "8"
        );

        DBConnection.DatabaseConfig cfg = DBConnection.resolveConfig(
                env::get,
                () -> {
                    throw new AssertionError("Should not load db.properties when env vars are set");
                });

        assertEquals("jdbc:mysql://render-host:3306/prod_db?sslMode=VERIFY_CA", cfg.url());
        assertEquals("render_user", cfg.username());
        assertEquals("render_secret", cfg.password());
        assertEquals(8, cfg.maxPoolSize());
    }

    @Test
    void resolveConfig_buildsUrlFromHostPortNameAndDefaultsSslRequired() {
        Map<String, String> env = Map.of(
                "DB_HOST", "mysql.internal",
                "DB_PORT", "3307",
                "DB_NAME", "hirehub",
                "DB_USER", "appuser",
                "DB_PASSWORD", "secret"
        );

        DBConnection.DatabaseConfig cfg = DBConnection.resolveConfig(
                env::get, Properties::new);

        assertEquals("jdbc:mysql://mysql.internal:3307/hirehub?sslMode=REQUIRED", cfg.url());
        assertEquals(DBConnection.DEFAULT_MAX_POOL_SIZE, cfg.maxPoolSize());
    }

    @Test
    void resolveConfig_fallsBackToPropertiesWhenEnvAbsent() {
        Properties props = new Properties();
        props.setProperty("db.url", "jdbc:mysql://localhost:3306/hirehub");
        props.setProperty("db.username", "local_user");
        props.setProperty("db.password", "local_pass");

        DBConnection.DatabaseConfig cfg = DBConnection.resolveConfig(
                key -> null, () -> props);

        assertEquals("jdbc:mysql://localhost:3306/hirehub", cfg.url());
        assertEquals("local_user", cfg.username());
        assertEquals("local_pass", cfg.password());
        assertEquals(DBConnection.DEFAULT_MAX_POOL_SIZE, cfg.maxPoolSize());
    }

    @Test
    void resolveConfig_rejectsInvalidPoolMaxSize() {
        Properties props = new Properties();
        props.setProperty("db.url", "jdbc:mysql://localhost:3306/hirehub");
        props.setProperty("db.username", "local_user");
        props.setProperty("db.password", "local_pass");

        assertThrows(DatabaseException.class, () ->
                DBConnection.resolveConfig(
                        key -> "DB_POOL_MAX_SIZE".equals(key) ? "0" : null,
                        () -> props));

        assertThrows(DatabaseException.class, () ->
                DBConnection.resolveConfig(
                        key -> "DB_POOL_MAX_SIZE".equals(key) ? "not-a-number" : null,
                        () -> props));
    }

    @Test
    void buildHikariConfig_appliesConservativePoolAndTimeoutSettings() {
        DBConnection.DatabaseConfig cfg = new DBConnection.DatabaseConfig(
                "jdbc:mysql://localhost:3306/hirehub", "user", "pass", 6);

        HikariConfig hikari = DBConnection.buildHikariConfig(cfg, true);

        assertEquals("HireHubPool", hikari.getPoolName());
        assertEquals("jdbc:mysql://localhost:3306/hirehub", hikari.getJdbcUrl());
        assertEquals("com.mysql.cj.jdbc.Driver", hikari.getDriverClassName());
        assertEquals(6, hikari.getMaximumPoolSize());
        assertEquals(2, hikari.getMinimumIdle());
        assertEquals(DBConnection.CONNECTION_TIMEOUT_MS, hikari.getConnectionTimeout());
        assertEquals(DBConnection.IDLE_TIMEOUT_MS, hikari.getIdleTimeout());
        assertEquals(DBConnection.MAX_LIFETIME_MS, hikari.getMaxLifetime());
        assertEquals(DBConnection.KEEPALIVE_TIME_MS, hikari.getKeepaliveTime());
        assertTrue(hikari.isAutoCommit());
    }

    @Test
    void sanitizeErrorMessage_redactsEmbeddedCredentials() {
        String msg = "Failed connecting to jdbc:mysql://admin:superSecret@db.host:3306/hirehub?password=mySecret123&sslMode=REQUIRED";
        String sanitized = DBConnection.sanitizeErrorMessage(msg);

        assertFalse(sanitized.contains("superSecret"));
        assertFalse(sanitized.contains("mySecret123"));
        assertTrue(sanitized.contains("admin:***@db.host:3306/hirehub"));
        assertTrue(sanitized.contains("password=***"));
    }

    @Test
    void poolLifecycle_lazyInitReusesPhysicalConnectionAndClosesOnShutdown() throws Exception {
        DBConnection.closePool();
        assertFalse(DBConnection.isPoolInitialized(), "Pool should start uninitialized before first use.");

        AtomicInteger physicalConnectionsCreated = new AtomicInteger();
        AtomicInteger physicalConnectionsClosed = new AtomicInteger();
        String mockUrl = "jdbc:hirehub-mock://localhost/hirehub_test";
        Driver mockDriver = new MockDriver(mockUrl, physicalConnectionsCreated, physicalConnectionsClosed);
        DriverManager.registerDriver(mockDriver);

        try {
            DBConnection.DatabaseConfig cfg = new DBConnection.DatabaseConfig(mockUrl, "u", "p", 3);
            HikariConfig hikari = DBConnection.buildHikariConfig(cfg, false);
            hikari.setMinimumIdle(1);
            DBConnection.initializePoolForTesting(hikari);

            assertTrue(DBConnection.isPoolInitialized(), "Pool should be initialized after setup.");
            assertEquals(1, physicalConnectionsCreated.get(), "Pool should create minimumIdle=1 physical connection.");

            try (Connection c1 = DBConnection.getConnection()) {
                assertNotNull(c1);
                assertFalse(c1.isClosed());
            }
            assertEquals(0, physicalConnectionsClosed.get(), "Closing pooled Connection must return it to pool, not close physical socket.");

            try (Connection c2 = DBConnection.getConnection()) {
                assertNotNull(c2);
                assertFalse(c2.isClosed());
            }
            assertEquals(1, physicalConnectionsCreated.get(), "Sequential requests should reuse the pooled connection.");

            ServletContext dummyContext = (ServletContext) Proxy.newProxyInstance(
                    DBConnectionPoolTest.class.getClassLoader(),
                    new Class<?>[]{ServletContext.class},
                    (p, m, a) -> null);
            DatabaseLifecycleListener listener = new DatabaseLifecycleListener();
            listener.contextInitialized(new ServletContextEvent(dummyContext));
            listener.contextDestroyed(new ServletContextEvent(dummyContext));

            assertFalse(DBConnection.isPoolInitialized(), "Listener contextDestroyed must close the pool.");
            assertEquals(1, physicalConnectionsClosed.get(), "Pool shutdown must close underlying physical connections.");
        } finally {
            DBConnection.closePool();
            DriverManager.deregisterDriver(mockDriver);
        }
    }

    private static final class MockDriver implements Driver {
        private final String supportedUrl;
        private final AtomicInteger createdCount;
        private final AtomicInteger closedCount;

        private MockDriver(String supportedUrl, AtomicInteger createdCount, AtomicInteger closedCount) {
            this.supportedUrl = supportedUrl;
            this.createdCount = createdCount;
            this.closedCount = closedCount;
        }

        @Override
        public Connection connect(String url, Properties info) {
            if (!acceptsURL(url)) {
                return null;
            }
            createdCount.incrementAndGet();
            final boolean[] closed = {false};
            final boolean[] autoCommit = {true};
            return (Connection) Proxy.newProxyInstance(
                    DBConnectionPoolTest.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "isValid":
                                return !closed[0];
                            case "isClosed":
                                return closed[0];
                            case "close":
                                if (!closed[0]) {
                                    closed[0] = true;
                                    closedCount.incrementAndGet();
                                }
                                return null;
                            case "getAutoCommit":
                                return autoCommit[0];
                            case "setAutoCommit":
                                autoCommit[0] = (Boolean) args[0];
                                return null;
                            case "getTransactionIsolation":
                                return Connection.TRANSACTION_READ_COMMITTED;
                            case "getNetworkTimeout":
                                return 0;
                            default:
                                Class<?> rt = method.getReturnType();
                                if (rt == boolean.class) {
                                    return false;
                                }
                                if (rt == int.class) {
                                    return 0;
                                }
                                if (rt == long.class) {
                                    return 0L;
                                }
                                return null;
                        }
                    });
        }

        @Override
        public boolean acceptsURL(String url) {
            return supportedUrl.equals(url);
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }
}
