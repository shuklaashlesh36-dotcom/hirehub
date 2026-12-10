package com.hirehub.util;

import com.hirehub.exception.DatabaseException;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Thread-safe singleton HikariCP connection pool provider for HireHub.
 * Supports Render/container environment variables and local db.properties fallback.
 */
public final class DBConnection {

    private static final String PROPERTIES_FILE = "db.properties";
    private static final String DRIVER_CLASS_NAME = "com.mysql.cj.jdbc.Driver";

    static final int DEFAULT_MAX_POOL_SIZE = 5;
    static final int DEFAULT_MIN_IDLE = 2;
    static final long CONNECTION_TIMEOUT_MS = 10_000L;
    static final long IDLE_TIMEOUT_MS = 300_000L;
    static final long MAX_LIFETIME_MS = 600_000L;
    static final long KEEPALIVE_TIME_MS = 120_000L;

    private static final Pattern PASSWORD_PARAM_PATTERN =
            Pattern.compile("(?i)([?&](?:password|pwd|pass)=)[^&]*");
    private static final Pattern URL_USERINFO_PATTERN =
            Pattern.compile("(://[^:/@\\s]+:)[^@\\s]+(@)");

    private static final Object LOCK = new Object();

    private static Properties properties;
    private static volatile boolean driverLoaded = false;
    private static volatile HikariDataSource dataSource;

    private DBConnection() {
    }

    /**
     * Obtains a pooled {@link Connection} from the lazily initialized HikariCP pool.
     * Calling {@link Connection#close()} returns the connection to the pool.
     */
    public static Connection getConnection() {
        try {
            return getOrCreateDataSource().getConnection();
        } catch (SQLException e) {
            System.err.println(
                    "HireHub database connection failed: "
                            + e.getClass().getSimpleName()
                            + ": " + sanitizeErrorMessage(e.getMessage()));

            throw new DatabaseException(
                    "Unable to connect to the HireHub database. "
                            + "Check the database host, port, database name, "
                            + "credentials, and SSL configuration.",
                    e);
        }
    }

    /**
     * Shuts down the HikariCP connection pool if initialized.
     * Safe to invoke multiple times or when the pool was never initialized.
     */
    public static void closePool() {
        HikariDataSource dsToClose;
        synchronized (LOCK) {
            dsToClose = dataSource;
            dataSource = null;
        }
        if (dsToClose != null && !dsToClose.isClosed()) {
            dsToClose.close();
        }
    }

    static boolean isPoolInitialized() {
        HikariDataSource ds = dataSource;
        return ds != null && !ds.isClosed();
    }

    static void initializePoolForTesting(HikariConfig config) {
        synchronized (LOCK) {
            if (dataSource != null && !dataSource.isClosed()) {
                dataSource.close();
            }
            dataSource = new HikariDataSource(config);
        }
    }

    private static HikariDataSource getOrCreateDataSource() {
        HikariDataSource ds = dataSource;
        if (ds == null || ds.isClosed()) {
            synchronized (LOCK) {
                ds = dataSource;
                if (ds == null || ds.isClosed()) {
                    loadDriver();
                    DatabaseConfig cfg = resolveConfig(
                            System::getenv, DBConnection::loadProperties);
                    HikariConfig hikariConfig = buildHikariConfig(cfg, true);
                    try {
                        ds = new HikariDataSource(hikariConfig);
                        dataSource = ds;
                    } catch (RuntimeException e) {
                        System.err.println(
                                "HireHub connection pool initialization failed: "
                                        + e.getClass().getSimpleName()
                                        + ": " + sanitizeErrorMessage(e.getMessage()));
                        throw new DatabaseException(
                                "Unable to connect to the HireHub database. "
                                        + "Check the database host, port, database name, "
                                        + "credentials, and SSL configuration.",
                                e);
                    }
                }
            }
        }
        return ds;
    }

    static DatabaseConfig resolveConfig(
            UnaryOperator<String> envLookup,
            Supplier<Properties> propertiesSupplier) {

        String url = envLookup.apply("DB_URL");
        String username = envLookup.apply("DB_USER");
        String password = envLookup.apply("DB_PASSWORD");

        // Use individual database environment variables if DB_URL is absent.
        if (url == null || url.isBlank()) {
            String host = envLookup.apply("DB_HOST");
            String port = envLookup.apply("DB_PORT");
            String database = envLookup.apply("DB_NAME");

            if (host != null && !host.isBlank()
                    && port != null && !port.isBlank()
                    && database != null && !database.isBlank()) {

                String sslMode = envLookup.apply("DB_SSL_MODE");
                if (sslMode == null || sslMode.isBlank()) {
                    sslMode = "REQUIRED";
                }

                url = "jdbc:mysql://" + host.trim() + ":" + port.trim() + "/"
                        + database.trim() + "?sslMode=" + sslMode.trim();
            }
        }

        // Fall back to db.properties for local development.
        if (url == null || url.isBlank()
                || username == null || username.isBlank()
                || password == null) {

            Properties config = propertiesSupplier.get();

            if (url == null || url.isBlank()) {
                url = required(config, "db.url");
            }
            if (username == null || username.isBlank()) {
                username = required(config, "db.username");
            }
            if (password == null) {
                password = config.getProperty("db.password", "");
            }
        }

        int maxPoolSize = parsePoolMaxSize(envLookup.apply("DB_POOL_MAX_SIZE"));
        return new DatabaseConfig(url.trim(), username.trim(), password, maxPoolSize);
    }

    static HikariConfig buildHikariConfig(
            DatabaseConfig cfg, boolean registerMysqlDriver) {

        HikariConfig config = new HikariConfig();
        config.setPoolName("HireHubPool");
        config.setJdbcUrl(cfg.url());
        if (registerMysqlDriver) {
            config.setDriverClassName(DRIVER_CLASS_NAME);
        }
        config.setUsername(cfg.username());
        config.setPassword(cfg.password());

        int maxPoolSize = cfg.maxPoolSize();
        config.setMaximumPoolSize(maxPoolSize);
        config.setMinimumIdle(Math.min(DEFAULT_MIN_IDLE, maxPoolSize));
        config.setConnectionTimeout(CONNECTION_TIMEOUT_MS);
        config.setIdleTimeout(IDLE_TIMEOUT_MS);
        config.setMaxLifetime(MAX_LIFETIME_MS);
        config.setKeepaliveTime(KEEPALIVE_TIME_MS);
        config.setAutoCommit(true);

        // MySQL Connector/J prepared statement caching recommendations
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "250");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        config.addDataSourceProperty("useServerPrepStmts", "true");

        return config;
    }

    private static int parsePoolMaxSize(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_MAX_POOL_SIZE;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < 1) {
                throw new DatabaseException(
                        "Invalid DB_POOL_MAX_SIZE configuration: must be >= 1.");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new DatabaseException(
                    "Invalid DB_POOL_MAX_SIZE configuration: must be a positive integer.",
                    e);
        }
    }

    static String sanitizeErrorMessage(String message) {
        if (message == null) {
            return "Unknown error";
        }
        String sanitized = URL_USERINFO_PATTERN.matcher(message).replaceAll("$1***$2");
        return PASSWORD_PARAM_PATTERN.matcher(sanitized).replaceAll("$1***");
    }

    private static void loadDriver() {
        if (!driverLoaded) {
            synchronized (LOCK) {
                if (!driverLoaded) {
                    try {
                        Class.forName(DRIVER_CLASS_NAME);
                        driverLoaded = true;
                    } catch (ClassNotFoundException e) {
                        throw new DatabaseException(
                                "MySQL JDBC Driver not found: " + DRIVER_CLASS_NAME,
                                e);
                    }
                }
            }
        }
    }

    private static Properties loadProperties() {
        synchronized (LOCK) {
            if (properties != null) {
                return properties;
            }

            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            InputStream input = cl != null
                    ? cl.getResourceAsStream(PROPERTIES_FILE)
                    : null;

            if (input == null) {
                input = DBConnection.class.getClassLoader()
                        .getResourceAsStream(PROPERTIES_FILE);
            }

            if (input == null) {
                throw new DatabaseException(
                        "Missing db.properties and database environment "
                                + "variables. Configure DB_HOST, DB_PORT, "
                                + "DB_NAME, DB_USER, and DB_PASSWORD "
                                + "on the hosting platform.");
            }

            try (InputStream in = input) {
                Properties loaded = new Properties();
                loaded.load(in);
                properties = loaded;
                return properties;
            } catch (IOException e) {
                throw new DatabaseException(
                        "Failed to read db.properties: " + e.getMessage(),
                        e);
            }
        }
    }

    private static String required(Properties config, String key) {
        String value = config.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new DatabaseException(
                    "db.properties is missing required key: " + key);
        }
        return value.trim();
    }

    record DatabaseConfig(String url, String username, String password, int maxPoolSize) {
    }
}
