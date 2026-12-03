package com.example.jdbcpool;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class SimpleConnectionPoolTest {

    @BeforeEach
    void setUp() {
        FakeDriver.reset();
    }

    private static PoolConfig.Builder baseConfig() {
        return PoolConfig.builder("jdbc:fake:test")
                .username("sa")
                .password("")
                .initialSize(0)
                .minIdle(0)
                .maxSize(4)
                .connectionTimeoutMs(1_000);
    }

    @Test
    void borrowAndReturnConnection() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(2).minIdle(2).build())) {
            assertEquals(2, pool.stats().idle());
            assertEquals(2, pool.stats().total());

            Connection connection = pool.getConnection();
            assertFalse(connection.isClosed());
            assertEquals(1, pool.stats().active());
            assertEquals(1, pool.stats().idle());

            try (Statement statement = connection.createStatement()) {
                assertTrue(statement.execute("SELECT 1"));
            }

            connection.close();
            assertTrue(connection.isClosed());
            assertEquals(0, pool.stats().active());
            assertEquals(2, pool.stats().idle());
        }
    }

    @Test
    void closeReturnsPhysicalConnectionToPoolForReuse() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(1).maxSize(2).build())) {
            Connection first = pool.getConnection();
            Connection physical = first.unwrap(Connection.class);
            first.close();

            Connection second = pool.getConnection();
            assertSame(physical, second.unwrap(Connection.class));
            second.close();
        }
    }

    @Test
    void closeIsIdempotent() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(1).maxSize(1).build())) {
            Connection connection = pool.getConnection();
            connection.close();
            connection.close();

            assertEquals(1, pool.stats().idle());
            assertEquals(0, pool.stats().active());
            assertEquals(0, FakeDriver.CLOSED.get());
        }
    }

    @Test
    void throwsTimeoutWhenPoolExhausted() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(1).maxSize(1).build())) {
            Connection connection = pool.getConnection();

            assertThrows(SQLTransientConnectionException.class, () -> pool.getConnection(100));
            assertEquals(1, pool.stats().active());

            connection.close();
            Connection afterRelease = pool.getConnection(500);
            assertNotNull(afterRelease);
            afterRelease.close();
        }
    }

    @Test
    void invalidConnectionIsReplacedOnBorrow() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(1).maxSize(2)
                        .validationQuery("SELECT 1").build())) {
            Connection connection = pool.getConnection();
            FakeDriver.invalidateAll();
            connection.close();
            assertEquals(1, pool.stats().idle());

            Connection fresh = pool.getConnection();
            assertEquals(2, pool.stats().created());
            assertEquals(1, pool.stats().destroyed());
            assertEquals(1, pool.stats().total());
            fresh.close();
        }
    }

    @Test
    void sessionStateIsResetOnReturn() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(1).maxSize(1).build())) {
            Connection connection = pool.getConnection();
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
            connection.close();

            Connection reused = pool.getConnection();
            assertTrue(reused.getAutoCommit());
            assertFalse(reused.isReadOnly());
            reused.close();
        }
    }

    @Test
    void operationsAfterCloseFail() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(0).maxSize(1).build())) {
            Connection connection = pool.getConnection();
            connection.close();
            assertThrows(java.sql.SQLException.class, connection::getAutoCommit);
        }
    }

    @Test
    void closeDestroysIdleConnectionsAndRejectsBorrowing() throws Exception {
        SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(2).minIdle(2).maxSize(2).build());
        pool.close();

        assertTrue(pool.stats().closed());
        assertEquals(0, pool.stats().total());
        assertEquals(2, FakeDriver.CLOSED.get());
        assertThrows(SQLNonTransientConnectionException.class, pool::getConnection);
    }

    @Test
    void idleTimeoutEvictsIdleConnections() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(0).maxSize(2)
                        .idleTimeoutMs(50).evictionIntervalMs(20).build())) {
            pool.getConnection().close();
            assertEquals(1, pool.stats().idle());

            awaitUntil(() -> pool.stats().destroyed() >= 1);
            assertEquals(0, pool.stats().idle());
        }
    }

    @Test
    void maxLifetimeEvictsExpiredConnections() throws Exception {
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(1).minIdle(0).maxSize(2)
                        .maxLifetimeMs(80).evictionIntervalMs(20).build())) {
            pool.getConnection().close();

            awaitUntil(() -> pool.stats().destroyed() >= 1);
        }
    }

    @Test
    void concurrentBorrowNeverExceedsMaxSize() throws Exception {
        int maxSize = 3;
        int threads = 12;
        try (SimpleConnectionPool pool = new SimpleConnectionPool(
                baseConfig().initialSize(0).minIdle(0).maxSize(maxSize)
                        .connectionTimeoutMs(5_000).build())) {
            ExecutorService executor = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int i = 0; i < threads; i++) {
                    futures.add(executor.submit(() -> {
                        start.await();
                        try (Connection connection = pool.getConnection(5_000);
                             Statement statement = connection.createStatement()) {
                            statement.execute("SELECT 1");
                            Thread.sleep(20);
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> future : futures) {
                    future.get(10, TimeUnit.SECONDS);
                }
            } finally {
                executor.shutdownNow();
            }

            assertTrue(pool.stats().created() <= maxSize);
            assertEquals(0, pool.stats().active());
        }
    }

    @Test
    void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PoolConfig.builder(" ").build());
        assertThrows(IllegalArgumentException.class,
                () -> baseConfig().maxSize(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> baseConfig().maxSize(2).minIdle(3).build());
        assertThrows(IllegalArgumentException.class,
                () -> baseConfig().maxSize(2).initialSize(3).build());
    }

    private static void awaitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(20);
        }
        fail("等待条件超时");
    }
}
