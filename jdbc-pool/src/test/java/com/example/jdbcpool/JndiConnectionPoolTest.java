package com.example.jdbcpool;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.naming.Context;
import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JndiConnectionPoolTest {

    @BeforeEach
    void setUp() {
        System.setProperty(Context.INITIAL_CONTEXT_FACTORY, TestInitialContextFactory.class.getName());
        TestInitialContextFactory.BINDINGS.clear();
        FakeDriver.reset();
    }

    @Test
    void borrowsConnectionsFromJndiDataSource() throws Exception {
        TestInitialContextFactory.bind("jdbc/test", new FakeDataSource());

        PoolConfig config = PoolConfig.builder()
                .jndiName("jdbc/test")
                .initialSize(1)
                .minIdle(1)
                .maxSize(2)
                .connectionTimeoutMs(500)
                .build();

        try (SimpleConnectionPool pool = new SimpleConnectionPool(config)) {
            assertEquals(1, pool.stats().total());
            assertEquals(1, pool.stats().idle());

            Connection connection = pool.getConnection(200);
            assertFalse(connection.isClosed());
            assertEquals(1, pool.stats().active());
            connection.close();
            assertEquals(1, pool.stats().idle());
        }
    }

    @Test
    void failsFastWhenJndiNameIsNotBound() {
        PoolConfig config = PoolConfig.builder()
                .jndiName("jdbc/missing")
                .initialSize(0)
                .minIdle(0)
                .maxSize(1)
                .build();

        SQLException exception = assertThrows(SQLException.class,
                () -> new SimpleConnectionPool(config));
        assertTrue(exception.getMessage().contains("JNDI"));
    }

    @Test
    void failsWhenJndiObjectIsNotDataSource() {
        TestInitialContextFactory.bind("jdbc/wrong", "not-a-datasource");

        PoolConfig config = PoolConfig.builder()
                .jndiName("jdbc/wrong")
                .initialSize(0)
                .minIdle(0)
                .maxSize(1)
                .build();

        SQLException exception = assertThrows(SQLException.class,
                () -> new SimpleConnectionPool(config));
        assertTrue(exception.getMessage().contains("DataSource"));
    }

    private static final class FakeDataSource implements DataSource {

        @Override
        public Connection getConnection() {
            return FakeDriver.newConnection();
        }

        @Override
        public Connection getConnection(String username, String password) {
            return FakeDriver.newConnection();
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("不支持 unwrap");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
