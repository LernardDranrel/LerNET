package review;

import java.util.concurrent.atomic.AtomicIntegerArray;

/** Shared between the JUnit and isolated Robolectric class loaders in this test JVM only. */
public final class UiMarks {
    public static volatile AtomicIntegerArray sites;

    public static void hit(int index) {
        var cache = sites;
        if (cache == null) {
            // Robolectric may define a copy of this class. Obtain the single recorder
            // from the bootstrap loader installed by the test JVM's -Xbootclasspath/a.
            try {
                var bootstrap = Class.forName(UiMarks.class.getName(), true, null);
                sites = cache = (AtomicIntegerArray) bootstrap.getField("sites").get(null);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("UI tracer not installed", error);
            }
        }
        if (cache.get(index) != 2) cache.set(index, 2);
    }
}
