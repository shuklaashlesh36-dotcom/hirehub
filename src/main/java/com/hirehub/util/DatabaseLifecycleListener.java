package com.hirehub.util;

import com.mysql.cj.jdbc.AbandonedConnectionCleanupThread;

import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Enumeration;
import java.util.Objects;

/**
 * Ensures the HikariCP connection pool and MySQL JDBC background resources
 * are cleanly closed when the HireHub web application stops or reloads in Tomcat.
 */
public class DatabaseLifecycleListener implements ServletContextListener {

    private final Runnable closePoolAction;
    private final Runnable deregisterDriversAction;
    private final Runnable cleanupThreadAction;

    public DatabaseLifecycleListener() {
        this.closePoolAction = DBConnection::closePool;
        this.deregisterDriversAction =
                () -> deregisterAppDrivers(getClass().getClassLoader());
        this.cleanupThreadAction =
                AbandonedConnectionCleanupThread::checkedShutdown;
    }

    DatabaseLifecycleListener(
            Runnable closePoolAction,
            Runnable deregisterDriversAction,
            Runnable cleanupThreadAction) {
        this.closePoolAction = Objects.requireNonNull(
                closePoolAction, "closePoolAction must not be null");
        this.deregisterDriversAction = Objects.requireNonNull(
                deregisterDriversAction, "deregisterDriversAction must not be null");
        this.cleanupThreadAction = Objects.requireNonNull(
                cleanupThreadAction, "cleanupThreadAction must not be null");
    }

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        // Pool initialization remains lazy on first DBConnection.getConnection() call.
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        RuntimeException failure = null;

        try {
            try {
                closePoolAction.run();
            } catch (RuntimeException e) {
                logCleanupFailure("closePool", e);
                failure = e;
                throw e;
            }
        } finally {
            try {
                try {
                    deregisterDriversAction.run();
                } catch (RuntimeException e) {
                    logCleanupFailure("deregisterAppDrivers", e);
                    if (failure != null) {
                        failure.addSuppressed(e);
                    } else {
                        failure = e;
                        throw e;
                    }
                }
            } finally {
                try {
                    cleanupThreadAction.run();
                } catch (RuntimeException e) {
                    logCleanupFailure("abandonedConnectionCleanup", e);
                    if (failure != null) {
                        failure.addSuppressed(e);
                    } else {
                        throw e;
                    }
                }
            }
        }
    }

    private static void deregisterAppDrivers(ClassLoader appClassLoader) {
        Enumeration<Driver> drivers = DriverManager.getDrivers();
        while (drivers.hasMoreElements()) {
            Driver driver = drivers.nextElement();
            if (driver.getClass().getClassLoader() == appClassLoader) {
                try {
                    DriverManager.deregisterDriver(driver);
                } catch (SQLException e) {
                    System.err.println(
                            "HireHub warning: failed to deregister JDBC driver: "
                                    + e.getClass().getSimpleName()
                                    + ", SQLState=" + e.getSQLState()
                                    + ", errorCode=" + e.getErrorCode());
                }
            }
        }
    }

    private static void logCleanupFailure(String step, RuntimeException e) {
        System.err.println(
                "HireHub lifecycle cleanup error [" + step + "]: "
                        + e.getClass().getSimpleName()
                        + ": " + DBConnection.sanitizeErrorMessage(e.getMessage()));
    }
}
