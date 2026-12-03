package com.example.jdbcpool;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 数据库连接池。
 *
 * <p>调用方通过 {@link #getConnection()} 获取代理连接，使用完毕后正常调用
 * {@link Connection#close()} 即可把连接归还到池中，而不是真正关闭物理连接。</p>
 */
public interface ConnectionPool extends AutoCloseable {

    /**
     * 获取连接，使用配置中的 {@code connectionTimeoutMs} 作为最长等待时间。
     */
    Connection getConnection() throws SQLException;

    /**
     * 获取连接，最多等待指定时间。
     *
     * @param timeoutMs 最长等待毫秒数
     * @throws java.sql.SQLTransientConnectionException 超时仍未获取到连接
     */
    Connection getConnection(long timeoutMs) throws SQLException;

    /**
     * 获取当前连接池状态快照。
     */
    PoolStats stats();

    /**
     * 关闭连接池，销毁所有空闲连接；仍在使用的连接归还时会被销毁。
     */
    @Override
    void close();
}
