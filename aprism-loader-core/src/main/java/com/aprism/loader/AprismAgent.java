package com.aprism.loader;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Java agent entry point for the Aprism loader. When loaded as a javaagent, it
 * registers the {@link AprismClassTransformer} with the JVM and bootstraps the
 * {@link AprismRuntime}.
 *
 * <p>Agent arguments carry the version metadata required for extension and mod
 * validation, plus the game root used for production loading. The format is
 * {@code key=value;key=value;...}, e.g.
 * {@code aprismVersion=v26.0-Alpha.1;mcEdit=JE;mcVersion=26.2;gameRoot=/path/to/.minecraft}.
 * Unspecified keys default to {@code null}, which disables the corresponding
 * validation (used in tests). When {@code gameRoot} is present, the agent
 * performs the production bootstrap (two-phase load + common lifecycle).
 * Any failure is logged and swallowed so the game JVM keeps starting; a crash
 * report is written to {@code <gameRoot>/aprism-crashes/} on a best-effort
 * basis.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class AprismAgent {

    /** Maximum number of recent structured log records embedded in a crash report. */
    private static final int MAX_LOG_TAIL = 50;

    private AprismAgent() {
    }

    /**
     * Premain entry point invoked when the agent is loaded at JVM startup via
     * {@code -javaagent}.
     *
     * @param args agent arguments (key=value pairs separated by {@code ;})
     * @param inst the instrumentation handle
     */
    public static void premain(String args, Instrumentation inst) {
        initialize(inst, args);
    }

    /**
     * Agentmain entry point invoked when the agent is attached to a running
     * JVM via the attach API.
     *
     * @param args agent arguments (key=value pairs separated by {@code ;})
     * @param inst the instrumentation handle
     */
    public static void agentmain(String args, Instrumentation inst) {
        initialize(inst, args);
    }

    /**
     * Registers the class transformer with the JVM, initializes the runtime
     * sharing that same transformer instance, and (when a {@code gameRoot}
     * argument is present) performs the production bootstrap: two-phase load
     * followed by the common lifecycle dispatch.
     *
     * <p>Everything is wrapped in a catch-all so that a broken Aprism boot
     * never terminates the game JVM. Failures are logged and a crash report
     * is written next to the game directory.
     *
     * @param inst the instrumentation handle
     * @param args the agent arguments (may be {@code null} or empty)
     */
    /**
     * The instrumentation handle the JVM supplied, retained so that in-process
     * components (live harness, diagnostics) can reason about loaded classes
     * and request retransformation without re-deriving it
     * (v26.9-Alpha.8).
     */
    private static volatile Instrumentation retainedInstrumentation;

    /**
     * @return the instrumentation handle from premain/agentmain, or null when
     *         the agent was not attached
     */
    public static Instrumentation getInstrumentation() {
        return retainedInstrumentation;
    }

    private static void initialize(Instrumentation inst, String args) {
        retainedInstrumentation = inst;
        Map<String, String> kv = parseArgs(args);
        String sideArg = kv.get("side");
        if (sideArg != null && !sideArg.isBlank()) {
            System.setProperty("aprism.side", sideArg.trim().toLowerCase(java.util.Locale.ROOT));
        }
        // OPEN-3 (closed in v26.0): announce the agent's presence so that
        // companion loaders (e.g. AprismPrismate) can detect a mutually
        // exclusive Aprism agent in the same JVM and refuse to boot cleanly.
        System.setProperty("aprism.agent.active", "true");
        // v26.9-Alpha.8: expose the opt-in live harness flag as a system
        // property so the runtime can decide without re-parsing agent args.
        String harnessArg = kv.get("harness");
        if (harnessArg != null && !harnessArg.isBlank()) {
            System.setProperty("aprism.harness", harnessArg.trim());
        }
        try {
            AprismClassTransformer transformer = new AprismClassTransformer();
            inst.addTransformer(transformer, true);
            AprismRuntime runtime = AprismRuntime.instance();
            runtime.initialize(
                    inst,
                    transformer,
                    kv.get("aprismVersion"),
                    kv.get("mcEdit"),
                    kv.get("mcVersion"));

            // Remapped profile (pre-26.1): load Fabric Intermediary mappings so
            // that mod bytecode is remapped intermediary -> official at define
            // time. The mappings file is supplied via the `mappings` agent arg.
            String mappingsArg = kv.get("mappings");
            if (mappingsArg != null && !mappingsArg.isBlank()) {
                runtime.loadIntermediaryMappings(Path.of(mappingsArg));
            }
            String officialMappingsArg = kv.get("officialMappings");
            if (officialMappingsArg != null && !officialMappingsArg.isBlank()) {
                runtime.loadOfficialMappings(Path.of(officialMappingsArg));
            }
            String srgMappingsArg = kv.get("srgMappings");
            if (srgMappingsArg != null && !srgMappingsArg.isBlank()) {
                runtime.loadSrgMappings(Path.of(srgMappingsArg));
            }
            // v26.9-Alpha.8: with mappings loaded, request the live harness
            // hook registration NOW, at premain, before any game class loads.
            // Only strings are registered (no game class is touched, so the
            // premain class-loading hazard does not apply), and this is the
            // only way the transformer can inject on the FIRST load of the
            // target classes - registering later requires a retransform, which
            // was verified live to report success while the injected dispatch
            // never executed (a per-tick probe stayed silent through a join).
            if (harnessArg != null && !harnessArg.isBlank()
                    && "true".equalsIgnoreCase(harnessArg.trim())) {
                com.aprism.loader.livectx.LiveHarness.registerHooksEarly(
                        runtime.getLiveContextTracker(),
                        runtime.getOfficialMappings());
            }
            //GitHub@NDBlockConnect | BlockConnect@StarsailsClover

            // Production trigger: when gameRoot is supplied, run the two-phase
            // load and the common lifecycle synchronously inside premain. The
            // optional `side` arg (client|server) additionally dispatches the
            // CLIENT or SERVER phase after the common lifecycle.
            String gameRootArg = kv.get("gameRoot");
            if (gameRootArg != null && !gameRootArg.isBlank()) {
                runtime.bootstrapProduction(Path.of(gameRootArg), kv.get("side"));
            }
        } catch (Throwable t) {
            // Never terminate the game JVM from the agent. Record the failure
            // and continue; the game launches without (or with partial) Aprism.
            //
            // v26.9-Alpha.8 hardening: this path must not use the logging
            // framework. During premain the JVM may be mid-transform of
            // java.lang.invoke.MethodHandle, and java.util.logging's caller
            // inference loads classes (StackStreamFactory ->
            // DirectConstructorHandleAccessor), which re-enters class loading
            // and turns a recoverable failure into
            //   ClassCircularityError: java/lang/invoke/MethodHandle$1
            //   java.lang.instrument ASSERTION FAILED: agent load/premain failed
            // so the report goes straight to stderr and the crash file instead.
            writeRawFailure(kv.get("gameRoot"), t);
        }
    }

    /**
     * Reports an agent startup failure without touching the logging framework
     * or loading any further classes (v26.9-Alpha.8). All failure detail is
     * rendered on the current thread with string concatenation only, then sent
     * to {@code System.err} and the crash file.
     *
     * @param gameRootArg the game root argument (may be {@code null})
     * @param t           the failure cause
     */
    private static void writeRawFailure(String gameRootArg, Throwable t) {
        StringBuilder message = new StringBuilder(
                "Aprism failed to initialize: ");
        Throwable current = t;
        int depth = 0;
        while (current != null && depth < 8) {
            message.append(System.lineSeparator()).append("  ");
            message.append(current.getClass().getName()).append(": ");
            message.append(String.valueOf(current.getMessage()));
            current = current.getCause();
            depth++;
        }
        try {
            System.err.println(message);
        } catch (Throwable ignored) {
            // stderr may be unavailable during very early boot
        }
        try {
            writeCrashReport(gameRootArg, t);
        } catch (Throwable ignored) {
            // best effort only
        }
    }

    /**
     * Best-effort crash report written to {@code <gameRoot>/aprism-crashes/}
     * (or the working directory when no game root is known) so that a failed
     * Aprism boot leaves an actionable trace. Never throws.
     *
     * @param gameRootArg the game root argument (may be {@code null})
     * @param t           the failure cause
     */
    private static void writeCrashReport(String gameRootArg, Throwable t) {
        try {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            StringBuilder report = new StringBuilder();
            report.append("Aprism Loader crash report\n")
                  .append("==========================\n\n")
                  .append("Cause\n-----\n")
                  .append(sw);
            // v26.2-Alpha.6 (goal #7 hardening): attach the recent structured
            // log tail and the mod list snapshot so a failed boot leaves an
            // actionable trace. Both reads are defensive: during a crash the
            // runtime may be only partially initialized, and the report writer
            // must never itself throw.
            appendLogTail(report);
            appendModList(report);
            Path reportPath;
            if (gameRootArg != null && !gameRootArg.isBlank()) {
                Path dir = Path.of(gameRootArg).resolve("aprism-crashes");
                Files.createDirectories(dir);
                reportPath = dir.resolve("aprism-crash-" + System.currentTimeMillis() + ".txt");
            } else {
                reportPath = Path.of("aprism-crash-" + System.currentTimeMillis() + ".txt");
            }
            Files.writeString(reportPath, report.toString());
            java.util.logging.Logger.getLogger("AprismAgent").warning(
                    "Aprism crash report written to " + reportPath);
        } catch (IOException | RuntimeException ignored) {
            // best-effort only
        }
    }

    /**
     * Appends the most recent structured log records to the report body
     * (v26.2-Alpha.6). Swallows any failure so the report writer stays
     * best-effort.
     *
     * @param report the report body under construction
     */
    private static void appendLogTail(StringBuilder report) {
        try {
            AprismRuntime runtime = AprismRuntime.instance();
            if (runtime == null || runtime.getLogging() == null) {
                return;
            }
            var retained = runtime.getLogging().getRetained();
            var records = retained.snapshot();
            if (records.isEmpty()) {
                return;
            }
            int from = Math.max(0, records.size() - MAX_LOG_TAIL);
            report.append("\nRecent log (last ")
                  .append(records.size() - from)
                  .append(")\n------------\n");
            for (int i = from; i < records.size(); i++) {
                report.append(records.get(i).render()).append('\n');
            }
        } catch (RuntimeException ignored) {
            // best-effort only
        }
    }

    /**
     * Appends the mod list snapshot to the report body (v26.2-Alpha.6).
     * Swallows any failure so the report writer stays best-effort.
     *
     * @param report the report body under construction
     */
    private static void appendModList(StringBuilder report) {
        try {
            AprismRuntime runtime = AprismRuntime.instance();
            if (runtime == null) {
                return;
            }
            var entries = runtime.getModList().getAll();
            if (entries.isEmpty()) {
                return;
            }
            report.append("\nMod list (")
                  .append(entries.size())
                  .append(")\n----------\n");
            for (var entry : entries) {
                report.append('[').append(entry.state()).append("] ")
                      .append(entry.kind()).append(' ')
                      .append(entry.id()).append(' ')
                      .append(entry.version()).append(' ')
                      .append('(').append(entry.loaderKey()).append(")\n");
            }
        } catch (RuntimeException ignored) {
            // best-effort only
        }
    }

    /**
     * Parses the agent argument string into a key/value map. Package-private
     * for direct testing.
     *
     * @param args the raw agent arguments
     * @return the parsed key/value pairs (never {@code null})
     */
    static Map<String, String> parseArgs(String args) {
        Map<String, String> kv = new HashMap<>();
        if (args == null || args.isBlank()) {
            return kv;
        }
        for (String pair : args.split(";")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            kv.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
        }
        return kv;
    }
}
