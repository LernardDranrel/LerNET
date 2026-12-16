import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.RunListener;

/** Run the packaged code against desktop tests. A skip must never become a pass. */
public final class StudioWindowsTests {
    private static String id(Description test) {
        return test.getClassName() + "#" + test.getMethodName();
    }

    public static void main(String[] args) throws Exception {
        if (!"false".equals(System.getProperty("lernet.nativeIntegration")) ||
                !"studio".equals(System.getProperty("lernet.preview.channel")) || !Boolean.getBoolean("lernet.preview")) {
            throw new IllegalStateException("Use an isolated Studio test JVM with native integration disabled");
        }
        Path report = Path.of(args[0]);
        Set<String> excluded = new HashSet<>();
        List<Class<?>> suites = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            if (args[i].startsWith("--exclude=")) excluded.add(args[i].substring("--exclude=".length()));
            else suites.add(Class.forName(args[i]));
        }
        Set<String> filtered = new HashSet<>();
        Request request = Request.classes(suites.toArray(Class<?>[]::new)).filterWith(new Filter() {
            @Override public boolean shouldRun(Description node) {
                if (!node.isTest() || !excluded.contains(id(node))) return true;
                filtered.add(id(node));
                return false;
            }
            @Override public String describe() { return "Leave the Windows guest tests on a separate machine"; }
        });

        Set<String> finished = new TreeSet<>();
        JUnitCore junit = new JUnitCore();
        junit.addListener(new RunListener() {
            @Override public void testFinished(Description test) {
                if (!finished.add(id(test))) throw new IllegalStateException("Repeated test " + id(test));
            }
        });
        Result result = junit.run(request);
        PrintStream log = System.err;
        result.getFailures().forEach(failure -> log.println(failure.getTrace()));
        if (!result.wasSuccessful() || result.getAssumptionFailureCount() != 0 || result.getIgnoreCount() != 0 ||
                result.getRunCount() != finished.size() || finished.isEmpty() || !filtered.equals(excluded)) {
            throw new IllegalStateException("Incomplete test group, failed=" + result.getFailureCount() +
                    ", assumptions=" + result.getAssumptionFailureCount() + ", ignored=" + result.getIgnoreCount() +
                    ", filtered=" + filtered.size() + "/" + excluded.size());
        }
        Files.write(report, finished, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }
}
