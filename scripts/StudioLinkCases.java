import app.lernet.engine.policy.LinkDecision;
import app.lernet.engine.policy.LinkFailure;
import app.lernet.engine.policy.LinkJudge;
import app.lernet.engine.policy.TunnelProbeSchedule;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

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

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Expected output CSV");
        try (Writer out = Files.newBufferedWriter(Path.of(args[0]), StandardCharsets.UTF_8)) {
            out.write("\uFEFFkind;sample;seconds;alternative;result;message\n");
            traffic(out);
            verdicts(out);
        }
    }
}
