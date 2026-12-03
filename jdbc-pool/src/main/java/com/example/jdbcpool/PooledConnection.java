package com.example.jdbcpool;

import java.sql.Connection;
import java.util.concurrent.TimeUnit;

/**
 * 池化的物理连接及其时间戳信息。
 */
final class PooledConnection {

    private final Connection connection;
    private final long createdAtNanos;
    private volatile long lastReturnedAtNanos;

    PooledConnection(Connection connection, long nowNanos) {
        this.connection = connection;
        this.createdAtNanos = nowNanos;
        this.lastReturnedAtNanos = nowNanos;
    }

    Connection getConnection() {
        return connection;
    }

    long getLastReturnedAtNanos() {
        return lastReturnedAtNanos;
    }

    void markReturned(long nowNanos) {
        this.lastReturnedAtNanos = nowNanos;
    }

    /**
     * 是否已超过最大存活时间。{@code maxLifetimeMs <= 0} 表示不限制。
     */
    boolean isExpired(long maxLifetimeMs) {
        return maxLifetimeMs > 0
                && TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - createdAtNanos) >= maxLifetimeMs;
    }

    /**
     * 空闲时长（毫秒）。
     */
    long idleMillis(long nowNanos) {
        return TimeUnit.NANOSECONDS.toMillis(nowNanos - lastReturnedAtNanos);
    }
}
