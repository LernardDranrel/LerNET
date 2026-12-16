import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;

/** Strict, short companion to the full packaged desktop suite. Never run native mode on a workstation. */
public final class StudioGuestChecks {
    private static final String SUITE = "app.lernet.desktop.WindowsConfigTest";
    private static final Set<String> STATIC = Set.of(
            "processDiscoveryIsEnabledOnlyForTun", "windowsTunUsesWindowsAdapterAndProcessRules");
    private static final Set<String> GUEST = Set.of(
            "preflightMeasuresHttpThroughOutboundBeforeTunStarts", "readsLiveConnectionsApiFromBundledCore",
            "launchesLocalProxyAndStops", "bundledCoreAcceptsWindowsTunWithProcessRules");

    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    private static Path origin(Class<?> type) throws Exception {
        URI source = type.getProtectionDomain().getCodeSource().getLocation().toURI();
        return Path.of(source).toRealPath();
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        boolean nativeMode = "guest".equals(mode);
        require(nativeMode || "inspect".equals(mode), "Choose a mode");
        require(Boolean.toString(nativeMode).equals(System.getProperty("lernet.nativeIntegration")) &&
                Boolean.getBoolean("lernet.preview") && "studio".equals(System.getProperty("lernet.preview.channel")),
                "Incorrect Studio test JVM");
        Path app = Path.of(args[1]).toRealPath();
        Path report = Path.of(args[2]);
        List<String> methods = List.of(args).subList(3, args.length);
        Set<String> wanted = nativeMode ? GUEST : STATIC;
        require(methods.size() == wanted.size() && Set.copyOf(methods).equals(wanted), "Unexpected test selection");
        for (String name : List.of("app.lernet.desktop.WindowsTunnelHealth", "app.lernet.routing.RouteCompiler",
                "app.lernet.engine.compile.ConfigAssembler", "app.lernet.config.model.NormalizedOutbound")) {
            Class<?> type = Class.forName(name, false, StudioGuestChecks.class.getClassLoader());
            Path source = origin(type);
            require(source.getParent().equals(app) && source.toString().endsWith(".jar"), "Wrong library for " + name);
            System.out.println("OK " + name + " " + source.getFileName());
        }
        Class<?> suite = Class.forName(SUITE);
        List<String> done = new ArrayList<>();
        for (String name : methods) {
            var result = new JUnitCore().run(Request.method(suite, name));
            result.getFailures().forEach(failure -> System.err.println(failure.getTrace()));
            require(result.wasSuccessful() && result.getRunCount() == 1 && result.getIgnoreCount() == 0 &&
                    result.getAssumptionFailureCount() == 0, "Failed or skipped " + name);
            done.add(SUITE + "#" + name);
            System.out.println("PASS " + name);
        }
        Files.write(report, done, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }
}
