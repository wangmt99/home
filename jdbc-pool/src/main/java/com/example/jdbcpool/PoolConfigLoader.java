package com.example.jdbcpool;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 从独立的 properties 文件加载 {@link PoolConfig}。
 *
 * <p>默认读取 classpath 根目录下的 {@code jdbc.properties}，也支持指定 classpath 资源名
 * 或文件系统路径，便于把数据库配置与代码分离。</p>
 *
 * <p>示例：</p>
 * <pre>{@code
 * PoolConfig config = PoolConfigLoader.load();                       // classpath:jdbc.properties
 * PoolConfig config = PoolConfigLoader.load(Path.of("/etc/app/db.properties"));
 * }</pre>
 */
public final class PoolConfigLoader {

    public static final String DEFAULT_RESOURCE = "jdbc.properties";

    private PoolConfigLoader() {
    }

    /**
     * 从 classpath 读取默认配置文件 {@value #DEFAULT_RESOURCE}。
     */
    public static PoolConfig load() {
        return loadFromClasspath(DEFAULT_RESOURCE);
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
     * 从 classpath 读取指定资源。
     */
    public static PoolConfig loadFromClasspath(String resource) {
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = PoolConfigLoader.class.getClassLoader();
        }
        try (InputStream input = classLoader.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("找不到配置文件: " + resource);
            }
            Properties properties = new Properties();
            try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            return fromProperties(properties);
        } catch (IOException e) {
            throw new IllegalStateException("读取配置文件失败: " + resource, e);
        }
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
