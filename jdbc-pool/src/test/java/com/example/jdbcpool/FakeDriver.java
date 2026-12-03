package com.example.jdbcpool;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * 测试用内存 JDBC 驱动，避免测试依赖真实数据库。
 */
final class FakeDriver implements Driver {

    static final AtomicInteger CREATED = new AtomicInteger();
    static final AtomicInteger CLOSED = new AtomicInteger();

    private static final Queue<FakeConnectionState> STATES = new ConcurrentLinkedQueue<>();

    static {
        try {
            DriverManager.registerDriver(new FakeDriver());
        } catch (SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static void reset() {
        CREATED.set(0);
        CLOSED.set(0);
        STATES.clear();
    }

    static void invalidateAll() {
        STATES.forEach(state -> state.valid = false);
    }

    @Override
    public Connection connect(String url, Properties info) {
        if (!acceptsURL(url)) {
            return null;
        }
        return newConnection();
    }

    /**
     * 创建一个模拟物理连接（供 JNDI DataSource 测试使用）。
     */
    static Connection newConnection() {
        FakeConnectionState state = new FakeConnectionState(CREATED.incrementAndGet());
        STATES.add(state);
        return state.newProxy();
    }

    @Override
    public boolean acceptsURL(String url) {
        return url != null && url.startsWith("jdbc:fake:");
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
        return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
        return 1;
    }

    @Override
    public int getMinorVersion() {
        return 0;
    }

    @Override
    public boolean jdbcCompliant() {
        return false;
    }

    @Override
    public Logger getParentLogger() {
        return Logger.getGlobal();
    }

    static final class FakeConnectionState {
        private final int id;
        private volatile boolean valid = true;
        private volatile boolean closed;
        private volatile boolean autoCommit = true;
        private volatile boolean readOnly;
        private volatile int statementsExecuted;
        private Connection proxy;

        private FakeConnectionState(int id) {
            this.id = id;
        }

        Connection newProxy() {
            Connection created = (Connection) java.lang.reflect.Proxy.newProxyInstance(
                    FakeDriver.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    this::invoke);
            this.proxy = created;
            return created;
        }

        private Object invoke(Object self, java.lang.reflect.Method method, Object[] args) throws Throwable {
            switch (method.getName()) {
                case "close":
                    if (!closed) {
                        closed = true;
                        CLOSED.incrementAndGet();
                    }
                    return null;
                case "isClosed":
                    return closed;
                case "isValid":
                    return !closed && valid;
                case "getAutoCommit":
                    return autoCommit;
                case "setAutoCommit":
                    autoCommit = (Boolean) args[0];
                    return null;
                case "commit":
                case "rollback":
                case "clearWarnings":
                    return null;
                case "getWarnings":
                    return null;
                case "isReadOnly":
                    return readOnly;
                case "setReadOnly":
                    readOnly = (Boolean) args[0];
                    return null;
                case "createStatement":
                    return newStatementProxy(Statement.class);
                case "prepareStatement":
                    return newStatementProxy(PreparedStatement.class);
                case "unwrap":
                    Class<?> type = (Class<?>) args[0];
                    if (type.isInstance(self)) {
                        return self;
                    }
                    throw new SQLException("无法 unwrap 到 " + type.getName());
                case "isWrapperFor":
                    return ((Class<?>) args[0]).isInstance(self);
                case "toString":
                    return "FakeConnection-" + id;
                case "hashCode":
                    return System.identityHashCode(self);
                case "equals":
                    return self == args[0];
                default:
                    return defaultValue(method.getReturnType());
            }
        }

        private Object newStatementProxy(Class<?> type) {
            return java.lang.reflect.Proxy.newProxyInstance(
                    FakeDriver.class.getClassLoader(),
                    new Class<?>[]{type},
                    (statementProxy, method, args) -> {
                        switch (method.getName()) {
                            case "execute":
                            case "executeQuery":
                            case "executeUpdate":
                            case "executeLargeUpdate":
                                if (closed || !valid) {
                                    throw new SQLException("物理连接已失效");
                                }
                                statementsExecuted++;
                                if ("executeQuery".equals(method.getName())) {
                                    return emptyResultSet();
                                }
                                if ("executeUpdate".equals(method.getName())) {
                                    return 0;
                                }
                                if ("executeLargeUpdate".equals(method.getName())) {
                                    return 0L;
                                }
                                return true;
                            case "close":
                                return null;
                            case "isClosed":
                                return false;
                            case "getConnection":
                                return proxy;
                            case "toString":
                                return "FakeStatement";
                            case "hashCode":
                                return System.identityHashCode(statementProxy);
                            case "equals":
                                return statementProxy == args[0];
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }

        private static ResultSet emptyResultSet() {
            return (ResultSet) java.lang.reflect.Proxy.newProxyInstance(
                    FakeDriver.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    (resultSet, method, args) -> {
                        switch (method.getName()) {
                            case "next":
                                return false;
                            case "close":
                                return null;
                            case "isClosed":
                                return false;
                            case "toString":
                                return "FakeResultSet";
                            case "hashCode":
                                return System.identityHashCode(resultSet);
                            case "equals":
                                return resultSet == args[0];
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }

        private static Object defaultValue(Class<?> type) {
            if (!type.isPrimitive()) {
                return null;
            }
            if (type == boolean.class) {
                return false;
            }
            if (type == byte.class) {
                return (byte) 0;
            }
            if (type == short.class) {
                return (short) 0;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            if (type == float.class) {
                return 0F;
            }
            if (type == double.class) {
                return 0D;
            }
            if (type == char.class) {
                return '\0';
            }
            return null;
        }
    }
}
