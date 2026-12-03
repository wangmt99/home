package com.example.jdbcpool;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.naming.Context;
import javax.naming.InitialContext;
import javax.naming.NamingException;
import javax.sql.DataSource;

/**
 * 轻量级 JDBC 连接池实现。
 *
 * <p>核心机制：</p>
 * <ul>
 *   <li>空闲连接保存在阻塞队列中，{@link #getConnection(long)} 支持超时等待；</li>
 *   <li>返回的 {@link Connection} 是动态代理，调用 {@code close()} 时归还连接而不是关闭物理连接；</li>
 *   <li>后台线程定期淘汰空闲超时或超过最大存活时间的连接，并补充到 {@code minIdle}；</li>
 *   <li>借出前可校验连接可用性，失效连接会被销毁并自动重建；</li>
 *   <li>物理连接可来自 JDBC URL，也可来自 JNDI 绑定的 {@link DataSource}。</li>
 * </ul>
 */
public final class SimpleConnectionPool implements ConnectionPool {

    private static final Logger LOG = Logger.getLogger(SimpleConnectionPool.class.getName());

    /** 基于 isValid 校验时的超时时间（秒）。 */
    private static final int VALIDATION_TIMEOUT_SECONDS = 2;

    private final PoolConfig config;
    private final DataSource jndiDataSource;
    private final LinkedBlockingQueue<PooledConnection> idle;
    private final AtomicInteger total = new AtomicInteger();
    private final AtomicInteger waiters = new AtomicInteger();
    private final AtomicLong createdCount = new AtomicLong();
    private final AtomicLong destroyedCount = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ScheduledExecutorService evictor;

    public SimpleConnectionPool(PoolConfig config) throws SQLException {
        this.config = Objects.requireNonNull(config, "config");
        if (config.getJndiName() != null && !config.getJndiName().isBlank()) {
            // JNDI 模式下驱动由容器负责，不再主动加载驱动类
            this.jndiDataSource = lookupDataSource(config.getJndiName());
        } else {
            loadDriver(config.getDriverClassName());
            this.jndiDataSource = null;
        }
        this.idle = new LinkedBlockingQueue<>(config.getMaxSize());

        List<PooledConnection> initial = new ArrayList<>();
        try {
            int target = Math.max(config.getInitialSize(), config.getMinIdle());
            for (int i = 0; i < target; i++) {
                PooledConnection pooled = tryCreate();
                if (pooled == null) {
                    break;
                }
                initial.add(pooled);
            }
        } catch (SQLException | RuntimeException e) {
            for (PooledConnection pooled : initial) {
                destroy(pooled);
            }
            throw e;
        }
        idle.addAll(initial);

        this.evictor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "jdbc-pool-evictor");
            thread.setDaemon(true);
            return thread;
        });
        long interval = config.getEvictionIntervalMs();
        this.evictor.scheduleWithFixedDelay(this::evict, interval, interval, TimeUnit.MILLISECONDS);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return getConnection(config.getConnectionTimeoutMs());
    }

    @Override
    public Connection getConnection(long timeoutMs) throws SQLException {
        if (timeoutMs < 0) {
            throw new IllegalArgumentException("timeoutMs 不能为负数");
        }
        ensureOpen();
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);

        while (true) {
            ensureOpen();

            PooledConnection pooled = idle.poll();
            if (pooled == null) {
                pooled = tryCreate();
            }
            if (pooled == null) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0) {
                    throw timeoutException(timeoutMs);
                }
                waiters.incrementAndGet();
                try {
                    long waitMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
                    pooled = idle.poll(waitMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLTransientConnectionException("等待连接时被中断", e);
                } finally {
                    waiters.decrementAndGet();
                }
                if (pooled == null) {
                    continue;
                }
            }

            if (!isUsable(pooled)) {
                destroy(pooled);
                if (System.nanoTime() >= deadlineNanos) {
                    throw timeoutException(timeoutMs);
                }
                continue;
            }
            return createProxy(pooled);
        }
    }

    @Override
    public PoolStats stats() {
        int totalCount = total.get();
        int idleCount = idle.size();
        return new PoolStats(
                totalCount,
                idleCount,
                Math.max(0, totalCount - idleCount),
                waiters.get(),
                createdCount.get(),
                destroyedCount.get(),
                closed.get());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        evictor.shutdownNow();
        PooledConnection pooled;
        while ((pooled = idle.poll()) != null) {
            destroy(pooled);
        }
    }

    // ------------------------------------------------------------------
    // 连接创建与归还
    // ------------------------------------------------------------------

    /**
     * 在连接总数未达到上限时创建一个物理连接；返回 {@code null} 表示已达到上限。
     */
    private PooledConnection tryCreate() throws SQLException {
        while (true) {
            int current = total.get();
            if (current >= config.getMaxSize()) {
                return null;
            }
            if (total.compareAndSet(current, current + 1)) {
                try {
                    Connection physical = openPhysicalConnection();
                    createdCount.incrementAndGet();
                    return new PooledConnection(physical, System.nanoTime());
                } catch (SQLException | RuntimeException e) {
                    total.decrementAndGet();
                    throw e;
                }
            }
        }
    }

    private Connection openPhysicalConnection() throws SQLException {
        if (jndiDataSource != null) {
            return jndiDataSource.getConnection();
        }
        Properties properties = new Properties();
        if (config.getUsername() != null) {
            properties.setProperty("user", config.getUsername());
        }
        if (config.getPassword() != null) {
            properties.setProperty("password", config.getPassword());
        }
        return DriverManager.getConnection(config.getJdbcUrl(), properties);
    }

    /**
     * 连接代理调用 close() 时触发归还（{@code broken} 为 true 时直接销毁）。
     */
    private void release(PooledConnection pooled, boolean broken) {
        boolean discard = broken || closed.get() || pooled.isExpired(config.getMaxLifetimeMs());
        if (!discard) {
            try {
                resetConnection(pooled.getConnection());
            } catch (SQLException e) {
                discard = true;
            }
        }
        if (discard) {
            destroy(pooled);
            return;
        }
        pooled.markReturned(System.nanoTime());
        offerIdle(pooled);
    }

    /**
     * 归还前重置会话状态，避免影响下一个使用者。
     */
    private void resetConnection(Connection connection) throws SQLException {
        if (connection.isClosed()) {
            throw new SQLException("物理连接已关闭");
        }
        if (!connection.getAutoCommit()) {
            connection.rollback();
            connection.setAutoCommit(true);
        }
        if (connection.isReadOnly()) {
            connection.setReadOnly(false);
        }
        connection.clearWarnings();
    }

    /**
     * 放入空闲队列；若此时连接池已关闭则销毁，防止关闭与归还并发导致连接泄漏。
     */
    private void offerIdle(PooledConnection pooled) {
        if (closed.get() || !idle.offer(pooled)) {
            destroy(pooled);
            return;
        }
        if (closed.get() && idle.remove(pooled)) {
            destroy(pooled);
        }
    }

    private void destroy(PooledConnection pooled) {
        total.decrementAndGet();
        destroyedCount.incrementAndGet();
        try {
            pooled.getConnection().close();
        } catch (SQLException e) {
            LOG.log(Level.FINE, "关闭物理连接失败", e);
        }
    }

    // ------------------------------------------------------------------
    // 连接校验
    // ------------------------------------------------------------------

    private boolean isUsable(PooledConnection pooled) {
        if (pooled.isExpired(config.getMaxLifetimeMs())) {
            return false;
        }
        Connection connection = pooled.getConnection();
        try {
            if (connection.isClosed()) {
                return false;
            }
            if (!config.isTestOnBorrow()) {
                return true;
            }
            String query = config.getValidationQuery();
            if (query != null && !query.isBlank()) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(query);
                }
            } else {
                return connection.isValid(VALIDATION_TIMEOUT_SECONDS);
            }
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 后台淘汰与最小空闲维护
    // ------------------------------------------------------------------

    private void evict() {
        if (closed.get()) {
            return;
        }
        try {
            List<PooledConnection> snapshot = new ArrayList<>();
            PooledConnection pooled;
            while ((pooled = idle.poll()) != null) {
                snapshot.add(pooled);
            }

            long now = System.nanoTime();
            List<PooledConnection> survivors = new ArrayList<>(snapshot.size());
            for (PooledConnection candidate : snapshot) {
                if (candidate.isExpired(config.getMaxLifetimeMs()) || !isAlive(candidate)) {
                    destroy(candidate);
                } else {
                    survivors.add(candidate);
                }
            }

            // 空闲超时的连接优先淘汰，但保证空闲连接不少于 minIdle
            long idleTimeoutMs = config.getIdleTimeoutMs();
            if (idleTimeoutMs > 0) {
                survivors.sort(Comparator.comparingLong(PooledConnection::getLastReturnedAtNanos));
                while (survivors.size() > config.getMinIdle()) {
                    PooledConnection oldest = survivors.get(0);
                    if (oldest.idleMillis(now) < idleTimeoutMs) {
                        break;
                    }
                    survivors.remove(0);
                    destroy(oldest);
                }
            }

            for (PooledConnection survivor : survivors) {
                offerIdle(survivor);
            }
            ensureMinIdle();
        } catch (Throwable t) {
            LOG.log(Level.FINE, "连接池后台清理任务异常", t);
        }
    }

    private boolean isAlive(PooledConnection pooled) {
        try {
            return !pooled.getConnection().isClosed();
        } catch (SQLException e) {
            return false;
        }
    }

    private void ensureMinIdle() {
        while (!closed.get() && idle.size() < config.getMinIdle()) {
            if (total.get() >= config.getMaxSize()) {
                return;
            }
            try {
                PooledConnection pooled = tryCreate();
                if (pooled == null) {
                    return;
                }
                offerIdle(pooled);
            } catch (SQLException e) {
                LOG.log(Level.FINE, "补充空闲连接失败", e);
                return;
            }
        }
    }

    // ------------------------------------------------------------------
    // 动态代理
    // ------------------------------------------------------------------

    private Connection createProxy(PooledConnection pooled) {
        PooledConnectionHandler handler = new PooledConnectionHandler(this, pooled);
        Connection proxy = (Connection) Proxy.newProxyInstance(
                SimpleConnectionPool.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                handler);
        handler.setProxy(proxy);
        return proxy;
    }

    private void ensureOpen() throws SQLException {
        if (closed.get()) {
            throw new SQLNonTransientConnectionException("连接池已关闭");
        }
    }

    private SQLTransientConnectionException timeoutException(long timeoutMs) {
        return new SQLTransientConnectionException(
                "等待连接超时（" + timeoutMs + " ms），连接池已达到最大连接数 " + config.getMaxSize());
    }

    private static void loadDriver(String driverClassName) throws SQLException {
        if (driverClassName == null || driverClassName.isBlank()) {
            return;
        }
        try {
            Class.forName(driverClassName);
        } catch (ClassNotFoundException e) {
            throw new SQLException("无法加载 JDBC 驱动: " + driverClassName, e);
        }
    }

    private static DataSource lookupDataSource(String jndiName) throws SQLException {
        try {
            Context context = new InitialContext();
            Object bound = context.lookup(jndiName);
            if (bound instanceof DataSource dataSource) {
                return dataSource;
            }
            throw new SQLException("JNDI 名称 " + jndiName + " 未绑定 javax.sql.DataSource，实际类型: "
                    + (bound == null ? "null" : bound.getClass().getName()));
        } catch (NamingException e) {
            throw new SQLException("JNDI 查找失败: " + jndiName, e);
        }
    }

    private static final class PooledConnectionHandler implements InvocationHandler {

        private final SimpleConnectionPool pool;
        private final PooledConnection pooled;
        private Connection proxy;
        private volatile boolean closed;

        private PooledConnectionHandler(SimpleConnectionPool pool, PooledConnection pooled) {
            this.pool = pool;
            this.pooled = pooled;
        }

        private void setProxy(Connection proxy) {
            this.proxy = proxy;
        }

        @Override
        public Object invoke(Object ignored, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            int argCount = method.getParameterCount();

            if ("close".equals(name) && argCount == 0) {
                closeOnce();
                return null;
            }
            if ("isClosed".equals(name) && argCount == 0) {
                return closed;
            }
            if ("toString".equals(name) && argCount == 0) {
                return "PooledConnection[" + pooled.getConnection() + "]";
            }
            if ("hashCode".equals(name) && argCount == 0) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(name) && argCount == 1) {
                return proxy == args[0];
            }
            if (closed) {
                throw new SQLException("连接已关闭");
            }
            try {
                return method.invoke(pooled.getConnection(), args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private void closeOnce() {
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
            }
            pool.release(pooled, false);
        }
    }
}
