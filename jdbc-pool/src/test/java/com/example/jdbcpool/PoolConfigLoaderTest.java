package com.example.jdbcpool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PoolConfigLoaderTest {

    @TempDir
    Path tempDir;

    @Test
    void loadsAllValuesFromExternalFile() throws Exception {
        Path file = tempDir.resolve("db.properties");
        Files.writeString(file, String.join("\n",
                "jdbc.url=jdbc:mysql://localhost:3306/demo",
                "jdbc.username=root",
                "jdbc.password=secret",
                "jdbc.driverClassName=com.mysql.cj.jdbc.Driver",
                "pool.initialSize=3",
                "pool.minIdle=2",
                "pool.maxSize=8",
                "pool.connectionTimeoutMs=2500",
                "pool.idleTimeoutMs=120000",
                "pool.maxLifetimeMs=900000",
                "pool.evictionIntervalMs=30000",
                "pool.validationQuery=SELECT 1",
                "pool.testOnBorrow=false"));

        PoolConfig config = PoolConfigLoader.load(file);

        assertEquals("jdbc:mysql://localhost:3306/demo", config.getJdbcUrl());
        assertEquals("root", config.getUsername());
        assertEquals("secret", config.getPassword());
        assertEquals("com.mysql.cj.jdbc.Driver", config.getDriverClassName());
        assertEquals(3, config.getInitialSize());
        assertEquals(2, config.getMinIdle());
        assertEquals(8, config.getMaxSize());
        assertEquals(2500, config.getConnectionTimeoutMs());
        assertEquals(120000, config.getIdleTimeoutMs());
        assertEquals(900000, config.getMaxLifetimeMs());
        assertEquals(30000, config.getEvictionIntervalMs());
        assertEquals("SELECT 1", config.getValidationQuery());
        assertFalse(config.isTestOnBorrow());
    }

    @Test
    void supportsJndiOnlyConfiguration() throws Exception {
        Path file = tempDir.resolve("jndi.properties");
        Files.writeString(file, String.join("\n",
                "jdbc.jndiName=java:comp/env/jdbc/DemoDS",
                "pool.maxSize=5"));

        PoolConfig config = PoolConfigLoader.load(file);

        assertEquals("java:comp/env/jdbc/DemoDS", config.getJndiName());
        assertNull(config.getJdbcUrl());
        assertEquals(5, config.getMaxSize());
        assertEquals(2, config.getMinIdle());
    }

    @Test
    void appliesDefaultsForMissingKeys() {
        Properties properties = new Properties();
        properties.setProperty("jdbc.url", "jdbc:fake:test");

        PoolConfig config = PoolConfigLoader.fromProperties(properties);

        assertEquals(2, config.getInitialSize());
        assertEquals(2, config.getMinIdle());
        assertEquals(10, config.getMaxSize());
        assertEquals(30_000, config.getConnectionTimeoutMs());
        assertTrue(config.isTestOnBorrow());
    }

    @Test
    void rejectsConfigurationWithoutUrlOrJndiName() {
        Properties properties = new Properties();
        properties.setProperty("pool.maxSize", "5");

        assertThrows(IllegalArgumentException.class,
                () -> PoolConfigLoader.fromProperties(properties));
    }

    @Test
    void rejectsMalformedNumbers() {
        Properties properties = new Properties();
        properties.setProperty("jdbc.url", "jdbc:fake:test");
        properties.setProperty("pool.maxSize", "abc");

        assertThrows(IllegalArgumentException.class,
                () -> PoolConfigLoader.fromProperties(properties));
    }

    @Test
    void loadsFileSpecifiedBySystemProperty() throws Exception {
        Path file = tempDir.resolve("external.properties");
        Files.writeString(file, String.join("\n",
                "jdbc.url=jdbc:fake:test",
                "pool.maxSize=6"));

        String original = System.getProperty(PoolConfigLoader.CONFIG_PATH_PROPERTY);
        System.setProperty(PoolConfigLoader.CONFIG_PATH_PROPERTY, file.toString());
        try {
            PoolConfig config = PoolConfigLoader.load();
            assertEquals("jdbc:fake:test", config.getJdbcUrl());
            assertEquals(6, config.getMaxSize());
        } finally {
            if (original == null) {
                System.clearProperty(PoolConfigLoader.CONFIG_PATH_PROPERTY);
            } else {
                System.setProperty(PoolConfigLoader.CONFIG_PATH_PROPERTY, original);
            }
        }
    }
}
