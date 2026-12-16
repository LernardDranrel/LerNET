package review;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.regex.Pattern;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Match direct calls at the compiler's own source positions. Never instrument a product artifact. */
public final class UiCalls implements ClassFileTransformer {
    private final Map<String, Map<String, Integer>> sources = new HashMap<>();
    private final ConcurrentLinkedQueue<String> errors = new ConcurrentLinkedQueue<>();
    private final Path output;

    public static void premain(String destination, Instrumentation instrumentation) throws Exception {
        UiCalls tracer = new UiCalls(Path.of(destination));
        instrumentation.addTransformer(tracer);
        Runtime.getRuntime().addShutdownHook(new Thread(tracer::save));
    }

    private UiCalls(Path platform) throws Exception {
        output = Files.createDirectories(platform).resolve(ProcessHandle.current().pid() + ".tsv");
        var rows = Files.readAllLines(platform.getParent().resolve("sites.tsv"));
        UiMarks.sites = new AtomicIntegerArray(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            String[] parts = rows.get(i).split("\t");
            if (!parts[3].equals("Compose") && !parts[3].equals(platform.getFileName().toString())) continue;
            sources.computeIfAbsent(parts[0], k -> new HashMap<>()).put(parts[1] + ":" + parts[2], i);
        }
    }

    private void save() {
        var lines = new StringBuilder();
        for (int i = 0; i < UiMarks.sites.length(); i++) {
            int mark = UiMarks.sites.get(i);
            if (mark > 0) lines.append(i).append('\t').append(mark).append('\n');
        }
        for (String error : errors) lines.append("error\t").append(error).append('\n');
        try {
            Files.writeString(output, lines.toString());
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String base(String raw) {
        if (raw.startsWith("access$")) raw = raw.substring(7);
        int end = raw.indexOf('-');
        if (end > 0) raw = raw.substring(0, end);
        if (raw.endsWith("$default")) raw = raw.substring(0, raw.length() - 8);
        return raw;
    }

    private record InlineLine(Map<String, Integer> sites, int line) {}

    private static final Pattern SEGMENT = Pattern.compile("(\\d+)#(\\d+)(?:,(\\d+))?:(\\d+)(?:,(\\d+))?");

    // For lazy items Kotlin can put a call in a synthetic class whose SourceFile is LazyDsl.kt.
    // Use the source segment, never KotlinDebug (the enclosing caller of the whole inlined block).
    private Map<Integer, InlineLine> inlineLines(String debug) {
        if (debug == null || !debug.contains("*S Kotlin\n")) return Map.of();
        String[] parts = debug.split("\\R");
        Map<Integer, Map<String, Integer>> listed = new HashMap<>();
        Map<Integer, InlineLine> lines = new HashMap<>();
        boolean kotlin = false;
        boolean ranges = false;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.startsWith("*S ")) {
                kotlin = part.equals("*S Kotlin");
                ranges = false;
            }
            if (!kotlin || part.equals("*E")) continue;
            if (part.equals("*L")) { ranges = true; continue; }
            if (!ranges && part.startsWith("+ ") && i + 1 < parts.length) {
                String[] file = part.split(" ", 3);
                String owner = parts[++i];
                if (file.length != 3 || !owner.startsWith("app/lernet/")) continue;
                var methods = sources.get(owner.substring(0, owner.lastIndexOf('/') + 1) + file[2]);
                if (methods != null) listed.put(Integer.parseInt(file[1]), methods);
            } else if (ranges) {
                var m = SEGMENT.matcher(part);
                if (!m.matches()) continue;
                var methods = listed.get(Integer.parseInt(m.group(2)));
                if (methods == null) continue;
                int first = Integer.parseInt(m.group(1)), generated = Integer.parseInt(m.group(4));
                if (first == generated) continue; // regular file positions already match directly
                int count = m.group(3) == null ? 1 : Integer.parseInt(m.group(3));
                int span = m.group(5) == null ? 1 : Integer.parseInt(m.group(5));
                for (int line = 0; line < count; line++) {
                    var location = new InlineLine(methods, first + line);
                    for (int col = 0; col < span; col++) lines.put(generated + line * span + col, location);
                }
            }
        }
        return lines;
    }

    @Override public byte[] transform(ClassLoader loader, String type, Class<?> previous, ProtectionDomain domain, byte[] raw) {
        if (type == null || !type.startsWith("app/lernet/") || loader == null) return null;
        try {
            ClassReader input = new ClassReader(raw);
            ClassWriter output = new ClassWriter(input, 0);
            boolean[] changed = {false};
            input.accept(new ClassVisitor(Opcodes.ASM9, output) {
                Map<String, Integer> sites;
                Map<Integer, InlineLine> inlined = Map.of();

                @Override public void visitSource(String file, String debug) {
                    sites = sources.get(type.substring(0, type.lastIndexOf('/') + 1) + file);
                    inlined = inlineLines(debug);
                    super.visitSource(file, debug);
                }

                @Override public MethodVisitor visitMethod(int flags, String name, String descriptor,
                                                           String signature, String[] exceptions) {
                    var original = super.visitMethod(flags, name, descriptor, signature, exceptions);
                    if (original == null || (sites == null && inlined.isEmpty())) return original;
                    return new MethodVisitor(Opcodes.ASM9, original) {
                        private int line = -1;
                        private Map<String, Integer> current;
                        private boolean marked;

                        private void mark(Integer id) {
                            if (id == null) return;
                            UiMarks.sites.compareAndSet(id, 0, 1);
                            super.visitLdcInsn(id);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "review/UiMarks", "hit", "(I)V", false);
                            marked = true;
                            changed[0] = true;
                        }

                        @Override public void visitCode() {
                            super.visitCode();
                            if (sites != null && descriptor.contains("Landroidx/compose/runtime/Composer;") && !name.startsWith("access$")) {
                                mark(sites.get("0:" + base(name)));
                            }
                        }

                        @Override public void visitLineNumber(int number, Label start) {
                            InlineLine mapped = inlined.get(number);
                            current = mapped == null ? sites : mapped.sites();
                            line = mapped == null ? number : mapped.line();
                            super.visitLineNumber(number, start);
                        }

                        @Override public void visitMethodInsn(int opcode, String owner, String method, String desc, boolean itf) {
                            super.visitMethodInsn(opcode, owner, method, desc, itf);
                            if (line > 0 && current != null) {
                                String key = method.equals("<init>") ? owner.substring(owner.lastIndexOf('/') + 1) : base(method);
                                mark(current.get(line + ":" + key));
                            }
                        }

                        @Override public void visitMaxs(int maxStack, int maxLocals) {
                            super.visitMaxs(maxStack + (marked ? 1 : 0), maxLocals);
                        }
                    };
                }
            }, 0);
            return changed[0] ? output.toByteArray() : null;
        } catch (Throwable failure) {
            errors.add(type + " " + failure.getClass().getName());
            return null;
        }
    }
}
