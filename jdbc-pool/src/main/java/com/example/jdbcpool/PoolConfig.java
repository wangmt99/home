package com.example.jdbcpool;

/**
 * 连接池配置，不可变对象，通过 {@link #builder(String)} 构建。
 */
public final class PoolConfig {

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final String driverClassName;
    private final int initialSize;
    private final int minIdle;
    private final int maxSize;
    private final long connectionTimeoutMs;
    private final long idleTimeoutMs;
    private final long maxLifetimeMs;
    private final long evictionIntervalMs;
    private final String validationQuery;
    private final boolean testOnBorrow;

    private PoolConfig(Builder builder) {
        this.jdbcUrl = builder.jdbcUrl;
        this.username = builder.username;
        this.password = builder.password;
        this.driverClassName = builder.driverClassName;
        this.initialSize = builder.initialSize;
        this.minIdle = builder.minIdle;
        this.maxSize = builder.maxSize;
        this.connectionTimeoutMs = builder.connectionTimeoutMs;
        this.idleTimeoutMs = builder.idleTimeoutMs;
        this.maxLifetimeMs = builder.maxLifetimeMs;
        this.evictionIntervalMs = builder.evictionIntervalMs;
        this.validationQuery = builder.validationQuery;
        this.testOnBorrow = builder.testOnBorrow;
    }

    public static Builder builder(String jdbcUrl) {
        return new Builder(jdbcUrl);
    }

    public String getJdbcUrl() {
        return jdbcUrl;
    }

    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }

    public String getDriverClassName() {
        return driverClassName;
    }

    public int getInitialSize() {
        return initialSize;
    }

    public int getMinIdle() {
        return minIdle;
    }

    public int getMaxSize() {
        return maxSize;
    }

    public long getConnectionTimeoutMs() {
        return connectionTimeoutMs;
    }

    public long getIdleTimeoutMs() {
        return idleTimeoutMs;
    }

    public long getMaxLifetimeMs() {
        return maxLifetimeMs;
    }

    public long getEvictionIntervalMs() {
        return evictionIntervalMs;
    }

    public String getValidationQuery() {
        return validationQuery;
    }

    public boolean isTestOnBorrow() {
        return testOnBorrow;
    }

    public static final class Builder {

        private final String jdbcUrl;
        private String username;
        private String password;
        private String driverClassName;
        private int initialSize = 2;
        private int minIdle = 2;
        private int maxSize = 10;
        private long connectionTimeoutMs = 30_000;
        private long idleTimeoutMs = 600_000;
        private long maxLifetimeMs = 1_800_000;
        private long evictionIntervalMs = 60_000;
        private String validationQuery;
        private boolean testOnBorrow = true;

        private Builder(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder password(String password) {
            this.password = password;
            return this;
        }

        /**
         * 可选。JDBC 4 及以上驱动可省略，由 DriverManager 自动发现。
         */
        public Builder driverClassName(String driverClassName) {
            this.driverClassName = driverClassName;
            return this;
        }

        public Builder initialSize(int initialSize) {
            this.initialSize = initialSize;
            return this;
        }

        public Builder minIdle(int minIdle) {
            this.minIdle = minIdle;
            return this;
        }

        public Builder maxSize(int maxSize) {
            this.maxSize = maxSize;
            return this;
        }

        public Builder connectionTimeoutMs(long connectionTimeoutMs) {
            this.connectionTimeoutMs = connectionTimeoutMs;
            return this;
        }

        /**
         * 空闲连接存活时间，小于等于 0 表示不按空闲时间淘汰。
         */
        public Builder idleTimeoutMs(long idleTimeoutMs) {
            this.idleTimeoutMs = idleTimeoutMs;
            return this;
        }

        /**
         * 连接最大存活时间，小于等于 0 表示不按存活时间淘汰。
         */
        public Builder maxLifetimeMs(long maxLifetimeMs) {
            this.maxLifetimeMs = maxLifetimeMs;
            return this;
        }

        public Builder evictionIntervalMs(long evictionIntervalMs) {
            this.evictionIntervalMs = evictionIntervalMs;
            return this;
        }

        /**
         * 连接校验 SQL，例如 MySQL 的 {@code SELECT 1}。
         * 未设置时使用 {@link java.sql.Connection#isValid(int)}。
         */
        public Builder validationQuery(String validationQuery) {
            this.validationQuery = validationQuery;
            return this;
        }

        /**
         * 借出连接时是否校验可用性，默认开启。
         */
        public Builder testOnBorrow(boolean testOnBorrow) {
            this.testOnBorrow = testOnBorrow;
            return this;
        }

        public PoolConfig build() {
            if (jdbcUrl == null || jdbcUrl.isBlank()) {
                throw new IllegalArgumentException("jdbcUrl 不能为空");
            }
            if (maxSize < 1) {
                throw new IllegalArgumentException("maxSize 必须大于 0");
            }
            if (minIdle < 0 || minIdle > maxSize) {
                throw new IllegalArgumentException("minIdle 必须在 [0, maxSize] 范围内");
            }
            if (initialSize < 0 || initialSize > maxSize) {
                throw new IllegalArgumentException("initialSize 必须在 [0, maxSize] 范围内");
            }
            if (connectionTimeoutMs <= 0) {
                throw new IllegalArgumentException("connectionTimeoutMs 必须大于 0");
            }
            if (evictionIntervalMs <= 0) {
                throw new IllegalArgumentException("evictionIntervalMs 必须大于 0");
            }
            if (idleTimeoutMs < 0) {
                throw new IllegalArgumentException("idleTimeoutMs 不能为负数");
            }
            if (maxLifetimeMs < 0) {
                throw new IllegalArgumentException("maxLifetimeMs 不能为负数");
            }
            return new PoolConfig(this);
        }
    }
}
