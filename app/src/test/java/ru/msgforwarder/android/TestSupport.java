package ru.msgforwarder.android;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Доступ к приватным статическим хелперам без изменения production-кода. */
final class TestSupport {
    private TestSupport() {
    }

    static Object invoke(Class<?> owner, String name, Class<?>[] parameterTypes, Object... args) {
        try {
            Method method = owner.getDeclaredMethod(name, parameterTypes);
            method.setAccessible(true);
            return method.invoke(null, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static String invokeString(Class<?> owner, String name, Class<?> parameterType, Object arg) {
        return (String) invoke(owner, name, new Class<?>[]{parameterType}, arg);
    }
}
