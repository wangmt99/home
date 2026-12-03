package com.example.jdbcpool;

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.spi.InitialContextFactory;
import java.lang.reflect.Proxy;
import java.util.Hashtable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 测试用 JNDI 初始上下文工厂，内部使用内存 Map 保存绑定对象。
 */
public class TestInitialContextFactory implements InitialContextFactory {

    static final Map<String, Object> BINDINGS = new ConcurrentHashMap<>();

    static void bind(String name, Object value) {
        BINDINGS.put(name, value);
    }

    @Override
    public Context getInitialContext(Hashtable<?, ?> environment) {
        return (Context) Proxy.newProxyInstance(
                TestInitialContextFactory.class.getClassLoader(),
                new Class<?>[]{Context.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "lookup": {
                            Object bound = BINDINGS.get(String.valueOf(args[0]));
                            if (bound == null) {
                                throw new NamingException("未找到 JNDI 名称: " + args[0]);
                            }
                            return bound;
                        }
                        case "bind":
                        case "rebind":
                            BINDINGS.put(String.valueOf(args[0]), args[1]);
                            return null;
                        case "unbind":
                            BINDINGS.remove(String.valueOf(args[0]));
                            return null;
                        case "close":
                            return null;
                        case "getNameInNamespace":
                            return "";
                        case "toString":
                            return "TestInitialContext";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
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
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }
}
