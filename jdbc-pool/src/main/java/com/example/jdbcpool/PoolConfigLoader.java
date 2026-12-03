package com.example.jdbcpool;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 从项目目录之外的独立 properties 文件加载 {@link PoolConfig}。
 *
 * <p>配置文件的定位顺序：</p>
 * <ol>
 *   <li>JVM 参数 {@code -Djdbc.pool.config=/path/to/jdbc.properties}</li>
 *   <li>环境变量 {@code JDBC_POOL_CONFIG}</li>
 *   <li>默认值 {@code config/jdbc.properties}（相对于进程工作目录）</li>
 * </ol>
 *
 * <p>示例：</p>
 * <pre>{@code
 * PoolConfig config = PoolConfigLoader.load();                       // 按上述规则定位
 * PoolConfig config = PoolConfigLoader.load(Path.of("/etc/app/jdbc.properties"));
 * }</pre>
 */
public final class PoolConfigLoader {

    /** 指定配置文件路径的 JVM 系统属性名。 */
    public static final String CONFIG_PATH_PROPERTY = "jdbc.pool.config";

    /** 指定配置文件路径的环境变量名。 */
    public static final String CONFIG_PATH_ENV = "JDBC_POOL_CONFIG";

    /** 默认配置文件路径，相对于进程工作目录。 */
    public static final String DEFAULT_CONFIG_PATH = "config/jdbc.properties";

    private PoolConfigLoader() {
    }

    /**
     * 按 {@link #CONFIG_PATH_PROPERTY}、{@link #CONFIG_PATH_ENV}、
     * {@link #DEFAULT_CONFIG_PATH} 的顺序定位并加载配置文件。
     */
    public static PoolConfig load() throws IOException {
        Path file = resolveConfigPath();
        if (!Files.isReadable(file)) {
            throw new IOException("找不到数据库配置文件: " + file.toAbsolutePath()
                    + "，可通过 -D" + CONFIG_PATH_PROPERTY + "=<path> 或环境变量 "
                    + CONFIG_PATH_ENV + " 指定");
        }
        return load(file);
    }

    /**
     * 从文件系统读取配置文件。
     */
    public static PoolConfig load(Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties properties = new Properties();
            properties.load(reader);
            return fromProperties(properties);
        }
    }

    /**
     * 解析配置文件路径。
     */
    public static Path resolveConfigPath() {
        String path = System.getProperty(CONFIG_PATH_PROPERTY);
        if (path == null || path.isBlank()) {
            path = System.getenv(CONFIG_PATH_ENV);
        }
        if (path == null || path.isBlank()) {
            path = DEFAULT_CONFIG_PATH;
        }
        return Path.of(path.trim());
    }

    /**
     * 从已加载的 properties 构建配置，未出现的键使用默认值。
     */
    public static PoolConfig fromProperties(Properties properties) {
        PoolConfig.Builder builder = PoolConfig.builder();

        String jdbcUrl = value(properties, "jdbc.url");
        if (jdbcUrl != null) {
            builder.jdbcUrl(jdbcUrl);
        }
        String jndiName = value(properties, "jdbc.jndiName");
        if (jndiName != null) {
            builder.jndiName(jndiName);
        }
        String username = value(properties, "jdbc.username");
        if (username != null) {
            builder.username(username);
        }
        String password = value(properties, "jdbc.password");
        if (password != null) {
            builder.password(password);
        }
        String driverClassName = value(properties, "jdbc.driverClassName");
        if (driverClassName != null) {
            builder.driverClassName(driverClassName);
        }
        String validationQuery = value(properties, "pool.validationQuery");
        if (validationQuery != null) {
            builder.validationQuery(validationQuery);
        }

        Integer initialSize = intValue(properties, "pool.initialSize");
        if (initialSize != null) {
            builder.initialSize(initialSize);
        }
        Integer minIdle = intValue(properties, "pool.minIdle");
        if (minIdle != null) {
            builder.minIdle(minIdle);
        }
        Integer maxSize = intValue(properties, "pool.maxSize");
        if (maxSize != null) {
            builder.maxSize(maxSize);
        }
        Long connectionTimeoutMs = longValue(properties, "pool.connectionTimeoutMs");
        if (connectionTimeoutMs != null) {
            builder.connectionTimeoutMs(connectionTimeoutMs);
        }
        Long idleTimeoutMs = longValue(properties, "pool.idleTimeoutMs");
        if (idleTimeoutMs != null) {
            builder.idleTimeoutMs(idleTimeoutMs);
        }
        Long maxLifetimeMs = longValue(properties, "pool.maxLifetimeMs");
        if (maxLifetimeMs != null) {
            builder.maxLifetimeMs(maxLifetimeMs);
        }
        Long evictionIntervalMs = longValue(properties, "pool.evictionIntervalMs");
        if (evictionIntervalMs != null) {
            builder.evictionIntervalMs(evictionIntervalMs);
        }
        Boolean testOnBorrow = booleanValue(properties, "pool.testOnBorrow");
        if (testOnBorrow != null) {
            builder.testOnBorrow(testOnBorrow);
        }

        return builder.build();
    }

    private static String value(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null) {
            return null;
        }
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    private static Integer intValue(Properties properties, String key) {
        String value = value(properties, key);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("配置项 " + key + " 不是合法整数: " + value, e);
        }
    }

    private static Long longValue(Properties properties, String key) {
        String value = value(properties, key);
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("配置项 " + key + " 不是合法整数: " + value, e);
        }
    }

    private static Boolean booleanValue(Properties properties, String key) {
        String value = value(properties, key);
        if (value == null) {
            return null;
        }
        if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("配置项 " + key + " 必须是 true 或 false: " + value);
        }
        return Boolean.valueOf(value);
    }
}
