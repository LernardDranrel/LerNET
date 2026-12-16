import app.lernet.engine.boost.BoostCoverage;
import app.lernet.engine.boost.BoostExclusion;
import app.lernet.engine.boost.BoostFeedState;
import app.lernet.engine.boost.BoostOmissions;
import app.lernet.engine.boost.BoostTraffic;
import app.lernet.engine.boost.BoostTrafficCounts;
import app.lernet.engine.boost.BoostTrafficFailures;
import app.lernet.engine.boost.BoostTrafficWindow;
import app.lernet.engine.policy.LinkDecision;
import app.lernet.engine.policy.LinkFailure;
import app.lernet.engine.policy.LinkJudge;
import app.lernet.engine.policy.TunnelProbeSchedule;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Export offline examples for the review. Run on the packaged classpath, with no controller or
 * network service. The browser only selects rows printed by the same logic the clients use.
 */
public final class StudioLinkCases {
    private static void write(Writer out, String kind, String sample, int seconds, int reserve,
                              String result, String message) throws IOException {
        out.write(kind + ";" + sample + ";" + seconds + ";" + reserve + ";" + result + ";\"" +
                message.replace("\"", "\"\"") + "\"\n");
    }

    private static void traffic(Writer out) throws IOException {
        for (String sample : new String[]{"idle", "small", "silent", "replied"}) {
            for (int seconds = 0; seconds <= 12; seconds++) {
                TunnelProbeSchedule schedule = new TunnelProbeSchedule();
                schedule.onTraffic(0, 0, 0);
                long sent = switch (sample) {
                    case "idle" -> 0;
                    case "small" -> 120;
                    default -> 2048;
                };
                TunnelProbeSchedule.Reason due = null;
                long replies = 0;
                for (int t = 0; t <= seconds; t++) {
                    if ("replied".equals(sample) && t == 3) replies++;
                    long time = 60000L + t * 1000L;
                    schedule.onTraffic(time, sent, replies);
                    if (due == null) due = schedule.takeDue(time);
                }
                boolean expected = sample.equals("silent") && seconds >= 8;
                if (expected != (due == TunnelProbeSchedule.Reason.SILENCE)) {
                    throw new AssertionError(sample + "/" + seconds + "/" + due);
                }
                write(out, "timer", sample, seconds, 0, due == null ? "NONE" : due.name(),
                        sent + " / " + replies);
            }
        }
    }

    private static void verdicts(Writer out) throws IOException {
        for (int age : new int[]{-1, 2, 20}) {
            for (int reserve = 0; reserve <= 1; reserve++) {
                for (String id : new String[]{"unproven", "failed", "core", "again"}) {
                    LinkFailure failure = switch (id) {
                        case "unproven" -> LinkFailure.BLOCKED;
                        case "failed" -> LinkFailure.TUNNEL_DEAD;
                        default -> LinkFailure.ENGINE_ERROR;
                    };
                    int attempts = ("core".equals(id) || "unproven".equals(id)) ? 1 : 2;
                    LinkDecision choice = LinkJudge.INSTANCE.decide(age >= 0, failure, attempts, age * 1000L, reserve > 0);
                    if (age < 0 && choice != LinkDecision.WAIT_FOR_NETWORK ||
                            choice == LinkDecision.SWITCH_NOW && (reserve == 0 || age < 4 || attempts < 2)) {
                        throw new AssertionError(id + "/" + age + "/" + reserve);
                    }
                    write(out, "decision", id, age, reserve, choice.name(), LinkJudge.INSTANCE.message(choice));
                }
            }
        }
    }

    // Identifiers and host names are synthetic. Drive the same observation window and detector
    // as the clients. A detection is only a reason to consider a probe, never a successful switch.
    private static void boost(Writer out) throws IOException {
        for (String sample : new String[]{"normal", "single", "repeat", "split", "late",
                "udp", "other", "unknown", "gap", "idle"}) {
            BoostTrafficWindow window = new BoostTrafficWindow();
            BoostTrafficFailures detector = new BoostTrafficFailures(60000L, BoostFeedState.LIVE,
                    (exit, start, replied) -> null);
            boolean suggested = false;
            for (int t = 0; t <= 6; t++) {
                long now = 60000L + t * 1000L;
                BoostOmissions omitted = new BoostOmissions(now);
                List<BoostTraffic> rows = new ArrayList<>();
                if ("gap".equals(sample) && t == 5) window.interrupt();
                int count = switch (sample) {
                    case "idle" -> 0;
                    case "normal" -> 20 * t;
                    case "single" -> 1;
                    default -> t == 0 ? 1 : 2;
                };
                for (int i = 0; i < count; i++) {
                    long start = 60000L + ("normal".equals(sample) ? i / 20 + 1 : i) * 1000L;
                    String domain = switch (sample) {
                        case "unknown" -> "";
                        case "split" -> i == 0 ? "media.example" : "shop.example";
                        default -> "media.example";
                    };
                    boolean response = "normal".equals(sample) || "late".equals(sample) && i == 0 && t >= 5;
                    BoostTraffic flow = BoostTraffic.Companion.userHttps("test-" + i, domain,
                            "other".equals(sample) ? 8443 : 443, "udp".equals(sample) ? "udp" : "tcp",
                            "tun-in", "main", start, null, 300L, response ? 20L : 0L, omitted);
                    if (flow != null) rows.add(flow);
                }
                window.update(rows, now, false, omitted);
                Set<String> ready = detector.detect(window.sample(now), now, (host, exit) -> "main".equals(exit));
                if (!ready.isEmpty()) {
                    if (suggested || !ready.equals(Set.of("media.example"))) throw new AssertionError(sample);
                    suggested = true;
                }
                BoostTrafficCounts counts = detector.getCounts();
                BoostCoverage coverage = detector.getCoverage();
                String state = boostState(suggested, coverage);
                write(out, "boost", sample, t, 0, state, counts.getReplied() + " / " +
                        counts.getUnanswered() + " / " + coverage.getWaiting());
            }
        }
    }

    private static String boostState(boolean suggested, BoostCoverage coverage) {
        if (suggested) return "CHECK";
        if (coverage.getInterrupted()) return "INTERRUPTED";
        if (coverage.getNoDomain() > 0) return "NO_DOMAIN";
        if (coverage.getExclusions().contains(BoostExclusion.UDP_443)) return "UDP_443";
        if (coverage.getExclusions().contains(BoostExclusion.OTHER_PORT)) return "OTHER_PORT";
        return coverage.getWaiting() > 0 ? "PENDING" : "OBSERVE";
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Expected output CSV");
        try (Writer out = Files.newBufferedWriter(Path.of(args[0]), StandardCharsets.UTF_8)) {
            out.write("\uFEFFkind;sample;seconds;alternative;result;message\n");
            traffic(out);
            verdicts(out);
            boost(out);
        }
    }
}
