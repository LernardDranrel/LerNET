package app.lernet.engine.expert;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * The optional gomobile API is absent from older libbox builds. Resolve methods lazily
 * so capability detection still works and forward the original native failure to Kotlin.
 * Java passes both arrays directly to reflection without a second vararg copy.
 */
final class ExpertNativeMethods {
    private final Object session;

    ExpertNativeMethods(Object session) {
        this.session = session;
    }

    Object call(String name, Object... args) throws Throwable {
        Class<?>[] signature = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof Long) {
                signature[i] = long.class;
            } else if (args[i] instanceof String) {
                signature[i] = String.class;
            } else {
                throw new IllegalArgumentException("Unsupported native Expert argument type");
            }
        }
        return invoke(session.getClass().getMethod(name, signature), session, args);
    }

    static Object invoke(Method method, Object owner, Object... args) throws Throwable {
        try {
            return method.invoke(owner, args);
        } catch (InvocationTargetException failure) {
            throw failure.getTargetException();
        }
    }
}
