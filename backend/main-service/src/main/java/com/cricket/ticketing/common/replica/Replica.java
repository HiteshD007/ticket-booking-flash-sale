package com.cricket.ticketing.common.replica;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/** Connections to the read replica, and whether it may be used right now. ReplicaMonitor decides that every second. */
@Component
public class Replica {

    @FunctionalInterface
    interface Read { Object run() throws Throwable; }

    private static final Logger log = LoggerFactory.getLogger(Replica.class);

    private final ThreadLocal<Boolean> reading = ThreadLocal.withInitial(() -> false);
    private final HikariDataSource pool;   // null = there is no replica
    private volatile boolean usable;       // starts false: unknown until the first check

    Replica(@Value("${replica.enabled}") boolean enabled, @Value("${replica.url}") String url,
            @Value("${spring.datasource.username:}") String username, @Value("${spring.datasource.password:}") String password,
            @Value("${spring.datasource.hikari.maximum-pool-size:10}") int size) {
        this.pool = enabled ? pool(url, username, password, size) : null;
    }

    private static HikariDataSource pool(String url, String username, String password, int size) {
        var ds = new HikariDataSource();
        ds.setPoolName("replica");
        ds.setJdbcUrl(url);
        ds.setUsername(username);
        ds.setPassword(password);
        ds.setReadOnly(true);
        ds.setMaximumPoolSize(size);
        ds.setConnectionTimeout(500);   // short: the primary can still answer
        ds.setValidationTimeout(250);
        ds.setInitializationFailTimeout(-1);   // start without a replica too
        return ds;
    }

    boolean exists() { return pool != null; }
    boolean usable() { return usable; }
    DataSource dataSource() { return pool; }

    void setUsable(boolean now, String why) {
        if (usable != now) log.warn("Read replica {}: {}", now ? "in use" : "not in use, the primary answers", why);
        usable = now;
    }

    /** Everything this thread reads from the database in here comes from the replica. */
    Object reading(Read read) throws Throwable {
        reading.set(true);
        try {
            return read.run();
        } finally {
            reading.remove();
        }
    }

    /** Null = this thread should use the primary. */
    Connection connectionOrNull() throws SQLException {
        return reading.get() ? pool.getConnection() : null;
    }

    @PreDestroy
    void close() {
        if (pool != null) pool.close();
    }
}
