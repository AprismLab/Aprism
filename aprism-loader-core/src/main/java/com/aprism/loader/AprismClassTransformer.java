package com.aprism.loader;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;

import com.aprism.api.lowlevel.ClassShape;
import com.aprism.loader.lowlevel.ClassLoadObserverRegistry;
import com.aprism.loader.lowlevel.ClassShapeAnalyzer;
import com.aprism.loader.lowlevel.MethodHookTransformer;
import com.aprism.loader.lowlevel.MethodHookRegistry;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Class file transformer that applies Mixin patches and access wideners to
 * Minecraft classes as they are loaded. Uses ASM for bytecode manipulation and
 * maintains a list of registered transformations for lookup by class name.
 *
 * <p>Transformation pipeline (applied in order for every class loaded via the
 * javaagent {@link java.lang.instrument.Instrumentation} handle):
 * <ol>
 *   <li><b>Registered transformations</b>: precomputed bytecode replacements
 *       keyed by class name (e.g. for hard-patched classes).</li>
 *   <li><b>Mixin delegation</b>: delegates to the SpongePowered Mixin
 *       transformer via {@link AprismMixinBootstrap#transformClassBytes} so
 *       that {@code @Mixin}/{@code @Inject}/{@code @Redirect} annotations
 *       declared by loaded mods are applied. This is the canonical bytecode
 *       injection path per FACT.md 9.3.</li>
 *   <li><b>Access wideners</b>: applies Fabric-style access widener rules
 *       (accessible/extendable/mutable) to classes, methods, and fields via
 *       an ASM {@link ClassVisitor} pass.</li>
 * </ol>
 *
 * @author BlockConnect@StarsailsClover
 */
public final class AprismClassTransformer implements ClassFileTransformer {

    /**
     * A registered bytecode transformation: a class name paired with the
     * fully-patched bytes that should replace the original class bytes.
     *
     * @param className     the binary class name (dotted or slashed)
     * @param patchedBytes  the replacement bytecode
     */
    public record Transformation(String className, byte[] patchedBytes) {
    }

    private final List<Transformation> transformations = new ArrayList<>();
    private final AccessWidener accessWidener = new AccessWidener();
    /** Deep bytecode-hook API: load-time class observers (v26.4-Alpha.3). */
    private final ClassLoadObserverRegistry classLoadObservers = new ClassLoadObserverRegistry();

    /**
     * Registers a precomputed transformation for a class.
     *
     * @param transformation the transformation to register
     */
    public void register(Transformation transformation) {
        transformations.add(transformation);
    }

    /**
     * @return the load-time class observer registry (deep bytecode-hook API,
     *         v26.4-Alpha.3). Observers are notified fail-safely at the end
     *         of every transformation pass.
     */
    public ClassLoadObserverRegistry getClassLoadObservers() {
        return classLoadObservers;
    }

    /**
     * @return the shared {@link AccessWidener} instance. Rules can be added
     *         to it at any time; they take effect on the next class
     *         transformation pass.
     */
    public AccessWidener getAccessWidener() {
        return accessWidener;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
            ProtectionDomain protectionDomain, byte[] classfileBuffer) throws IllegalClassFormatException {
        if (className == null) {
            return null;
        }
        // v26.9-Alpha.8 safety gate: never touch JDK/platform classes. Loading
        // or retransforming java.lang.invoke.* from inside a transformer makes
        // the JVM re-enter class loading while it is mid-transform of
        // java.lang.invoke.MethodHandle, which was verified live to abort the
        // agent load:
        //   ClassCircularityError: java/lang/invoke/MethodHandle$1
        //   java.lang.instrument ASSERTION FAILED: agent load/premain failed
        // Minecraft never lives in these packages, so skipping them costs
        // nothing and removes the failure mode entirely.
        if (isPlatformClass(className)) {
            return null;
        }
        byte[] bytes = applyRegisteredTransformations(className, classfileBuffer);
        bytes = applyMixins(className, bytes);
        bytes = applyAccessWideners(className, bytes);
        bytes = applyPayloadCodecBridge(className, bytes);
        bytes = applyMethodHooks(className, bytes);
        // v26.9-Alpha.8 diagnostic: when the harness dump directory is
        // configured, write the post-transform bytes so we can prove from
        // outside the game whether the injected dispatch is present in the
        // class the JVM actually defines. Fail-open (never affects the game).
        dumpTransformedIfRequested(className, classfileBuffer, bytes,
                classBeingRedefined != null);
        observeClass(className, bytes);
        return bytes;
    }

    /**
     * Writes the pre/post bytes of a transformed harness target class to
     * {@code <aprism.harness.dump>/}. Diagnostic only: active when the system
     * property is set and the class is one the live harness hooks, and every
     * failure is swallowed so the game is never affected (v26.9-Alpha.8).
     *
     * @param className the slashed class name
     * @param before the incoming bytes
     * @param after the bytes this transformer returns
     * @param isRetransform whether the JVM is retransforming an existing class
     */
    private static void dumpTransformedIfRequested(String className, byte[] before,
            byte[] after, boolean isRetransform) {
        String dumpDir = System.getProperty("aprism.harness.dump");
        if (dumpDir == null || dumpDir.isBlank()) {
            return;
        }
        String hooked = System.getProperty("aprism.harness.dumpClasses", "");
        if (!hooked.isBlank() && !hooked.contains(className)) {
            return;
        }
        try {
            java.nio.file.Path dir = java.nio.file.Path.of(dumpDir);
            java.nio.file.Files.createDirectories(dir);
            String safe = className.replace('/', '_');
            String suffix = isRetransform ? "-retransform" : "-load";
            java.nio.file.Files.write(dir.resolve(safe + suffix + ".before.class"),
                    before);
            java.nio.file.Files.write(dir.resolve(safe + suffix + ".after.class"),
                    after);
            // v26.9-Alpha.8: record what the TRANSFORMER'S OWN registry view is
            // for this class. If this is empty while premain registered hooks,
            // the executing class's MethodHookRegistry is a different static
            // instance (classloader split) - the leading hypothesis.
            java.util.List<String> keys = new java.util.ArrayList<>();
            try {
                java.lang.reflect.Field hooksField =
                        com.aprism.loader.lowlevel.MethodHookRegistry.class
                                .getDeclaredField("HOOKS");
                hooksField.setAccessible(true);
                Object map = hooksField.get(null);
                if (map instanceof java.util.Map<?, ?> hookMap) {
                    for (Object key : hookMap.keySet()) {
                        keys.add(String.valueOf(key));
                    }
                }
            } catch (Throwable reflectionFailure) {
                keys.add("registry introspection failed: " + reflectionFailure);
            }
            java.nio.file.Files.writeString(dir.resolve(safe + suffix + ".txt"),
                    "before=" + before.length + " after=" + after.length
                            + " changed=" + (before.length != after.length
                                    || !java.util.Arrays.equals(before, after))
                            + " retransform=" + isRetransform
                            + " loader=" + AprismClassTransformer.class.getClassLoader()
                            + " registrySize=" + keys.size()
                            + " registryKeys=" + keys
                            + System.lineSeparator());
        } catch (Throwable ignored) {
            // diagnostic only
        }
    }

    /**
     * @param className the slashed binary class name
     * @return true when the class belongs to the JDK/platform layers that the
     *         transformer must never rewrite
     */
    public static boolean isPlatformClass(String className) {
        return className.startsWith("java/")
                || className.startsWith("javax/")
                || className.startsWith("jdk/")
                || className.startsWith("sun/")
                || className.startsWith("com/sun/")
                || className.startsWith("org/w3c/dom/")
                || className.startsWith("org/xml/sax/")
                // Instrumentation/agent support classes must stay untouched.
                || className.startsWith("java/lang/instrument/");
    }

    /**
     * Notifies registered load-time observers of the class shape at the end
     * of the pipeline (v26.4-Alpha.3). Fail-safe: any parse failure or
     * throwing observer is skipped without aborting the transform; when no
     * observers are registered this is a no-op.
     *
     * @param className the slashed class name
     * @param bytes     the final bytecode
     */
    private void observeClass(String className, byte[] bytes) {
        if (classLoadObservers.registeredObservers().isEmpty()) {
            return;
        }
        try {
            ClassShape shape = ClassShapeAnalyzer.analyze(bytes);
            classLoadObservers.notifyObservers(shape);
        } catch (RuntimeException ignored) {
            // Observation must never break class loading.
        }
    }

    /**
     * Applies any pre-registered transformation whose class name matches.
     *
     * @param className the slashed class name passed by the JVM
     * @param bytes     the original bytecode
     * @return the transformed bytecode, or the original if no match
     */
    private byte[] applyRegisteredTransformations(String className, byte[] bytes) {
        for (Transformation t : transformations) {
            if (t.className().replace('.', '/').equals(className)) {
                return t.patchedBytes();
            }
        }
        return bytes;
    }

    /**
     * Delegates to the SpongePowered Mixin transformer so that
     * {@code @Mixin}/{@code @Inject} annotations declared by loaded mods are
     * applied to target classes. When the Mixin environment is not bootstrapped
     * (e.g. before {@link AprismRuntime#initialize}), this is a passthrough.
     *
     * @param className the slashed class name
     * @param bytes     the bytecode to transform
     * @return the mixin-transformed bytecode, or the original if Mixin is unavailable
     */
    private byte[] applyMixins(String className, byte[] bytes) {
        if (!AprismMixinBootstrap.isAvailable()) {
            return bytes;
        }
        String dotted = className.replace('/', '.');
        return AprismMixinBootstrap.transformClassBytes(dotted, bytes);
    }

    /**
     * Applies registered access widener rules to the class via an ASM
     * read/write pass. If no rules target this class, the original bytes are
     * returned unchanged (no ASM pass is performed).
     *
     * <p>Rule application:
     * <ul>
     *   <li>{@code accessible} class -> set ACC_PUBLIC, clear ACC_PRIVATE/ACC_PROTECTED</li>
     *   <li>{@code extendable} class -> set ACC_PROTECTED, clear ACC_PRIVATE/ACC_FINAL</li>
     *   <li>{@code accessible} method/field -> set ACC_PUBLIC, clear ACC_PRIVATE/ACC_PROTECTED</li>
     *   <li>{@code extendable} method -> set ACC_PROTECTED, clear ACC_PRIVATE/ACC_FINAL</li>
     *   <li>{@code mutable} field -> clear ACC_FINAL</li>
     * </ul>
     *
     * @param className the slashed class name
     * @param bytes     the bytecode to widen
     * @return the (possibly rewritten) bytecode
     */
    private byte[] applyAccessWideners(String className, byte[] bytes) {
        if (!accessWidener.hasRules()) {
            return bytes;
        }
        List<AccessWidener.WidenerRule> rules = accessWidener.getRulesForClass(className);
        if (rules.isEmpty()) {
            return bytes;
        }
        try {
            ClassReader reader = new ClassReader(bytes);
            ClassWriter writer = new ClassWriter(reader, 0);
            ClassVisitor visitor = new AccessWideningVisitor(Opcodes.ASM9, writer, rules);
            reader.accept(visitor, 0);
            return writer.toByteArray();
        } catch (Exception e) {
            return bytes;
        }
    }


    /**
     * Rewrites the vanilla custom-payload codec factory call in the two
     * custom-payload packet static initializers so the codec map includes
     * Aprism's {@code aprism:net} payload type (v26.10-Alpha.8). Only the
     * official 26.x packet class names are targeted; other profiles pass
     * through unchanged and the network bridge fails closed.
     *
     * @param className the slashed class name
     * @param bytes     the bytecode to transform
     * @return transformed bytes, or the original on any failure
     */
    private byte[] applyPayloadCodecBridge(String className, byte[] bytes) {
        if (!"net/minecraft/network/protocol/common/ServerboundCustomPayloadPacket"
                .equals(className)
                && !"net/minecraft/network/protocol/common/ClientboundCustomPayloadPacket"
                .equals(className)) {
            return bytes;
        }
        try {
            ClassReader reader = new ClassReader(bytes);
            ClassWriter writer = new ClassWriter(reader, 0);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name,
                        String descriptor, String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor,
                            signature, exceptions);
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitMethodInsn(int opcode, String owner,
                                String name, String descriptor, boolean isInterface) {
                            if (opcode == Opcodes.INVOKESTATIC
                                    && "net/minecraft/network/protocol/common/custom/CustomPacketPayload"
                                            .equals(owner)
                                    && "codec".equals(name)
                                    && "(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload$FallbackProvider;Ljava/util/List;)Lnet/minecraft/network/codec/StreamCodec;"
                                            .equals(descriptor)) {
                                super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                        "com/aprism/loader/networking/AprismPayloadCodec",
                                        "wrapCodec",
                                        "(Ljava/lang/Object;Ljava/util/List;)Ljava/lang/Object;",
                                        false);
                                super.visitTypeInsn(Opcodes.CHECKCAST,
                                        "net/minecraft/network/codec/StreamCodec");
                                return;
                            }
                            super.visitMethodInsn(opcode, owner, name, descriptor,
                                    isInterface);
                        }
                    };
                }
            };
            reader.accept(visitor, 0);
            byte[] out = writer.toByteArray();
            noteHookTrace(className, "payload codec bridge pass produced "
                    + out.length + " bytes");
            return out;
        } catch (Exception e) {
            reportHookFailure(className, e);
            return bytes;
        }
    }

    /**
     * Applies registered programmatic method hooks (v26.1-Alpha.8 lower-level
     * API, goal #2). For each method with a registered hook, injects a
     * {@code MethodHookRegistry.fire(key)} dispatch call at method entry. When
     * no hooks are registered for any method of the class, the original bytes
     * are returned unchanged (no ASM pass).
     *
     * @param className the slashed class name
     * @param bytes     the bytecode to transform
     * @return the (possibly rewritten) bytecode
     */
    private byte[] applyMethodHooks(String className, byte[] bytes) {
        boolean anyHook = MethodHookRegistry.hasAnyHookForClass(className);
        noteHookTrace(className, "applyMethodHooks entry: anyHook=" + anyHook
                + " bytes=" + (bytes == null ? "null" : bytes.length));
        if (!anyHook) {
            return bytes;
        }
        try {
            ClassReader reader = new ClassReader(bytes);
            // COMPUTE_MAXS is REQUIRED: the injected LDC + INVOKESTATIC raises
            // the method's stack requirement, and a max-stack that is too small
            // makes the class fail verification. Without this flag the hook is
            // injected into the bytes but silently never runs (verified live on
            // 1.21.4: the class retransformed yet the callback never fired).
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            MethodHookTransformer transformer =
                    new MethodHookTransformer(Opcodes.ASM9, writer, className);
            reader.accept(transformer, 0);
            byte[] out = writer.toByteArray();
            noteHookTrace(className, "hook pass produced " + out.length + " bytes");
            return out;
        } catch (Exception e) {
            // Never fail the game, but do not swallow silently: a failed hook
            // pass is a real defect and must be visible (v26.9-Alpha.8 - this
            // catch previously hid the reason hooks never fired).
            reportHookFailure(className, e);
            return bytes;
        }
    }

    /** Records a hook-injection diagnostic line (harness dump only). */
    private static void noteHookTrace(String className, String message) {
        try {
            String dumpDir = System.getProperty("aprism.harness.dump");
            if (dumpDir == null || dumpDir.isBlank()) {
                return;
            }
            String hooked = System.getProperty("aprism.harness.dumpClasses", "");
            if (!hooked.isBlank() && !hooked.contains(className)) {
                return;
            }
            java.nio.file.Path dir = java.nio.file.Path.of(dumpDir);
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.writeString(
                    dir.resolve(className.replace('/', '_') + "-hooktrace.txt"),
                    message + System.lineSeparator(),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Throwable ignored) {
            // diagnostic only
        }
    }

    /** Records a hook-injection failure without disturbing the game. */
    private static void reportHookFailure(String className, Throwable failure) {
        try {
            String dumpDir = System.getProperty("aprism.harness.dump");
            if (dumpDir != null && !dumpDir.isBlank()) {
                java.nio.file.Path dir = java.nio.file.Path.of(dumpDir);
                java.nio.file.Files.createDirectories(dir);
                java.nio.file.Files.writeString(
                        dir.resolve(className.replace('/', '_') + "-hookerror.txt"),
                        failure.toString() + System.lineSeparator()
                                + java.util.Arrays.toString(
                                        failure.getStackTrace()));
            }
        } catch (Throwable ignored) {
            // diagnostic only
        }
        HOOK_FAILURE_LOG.warning(() -> "method-hook injection failed for "
                + className + ": " + failure);
    }

    private static final java.util.logging.Logger HOOK_FAILURE_LOG =
            java.util.logging.Logger.getLogger("aprism.hooks");

    /**
     * ASM {@link ClassVisitor} that applies access widener rules to the
     * visited class, its methods, and its fields.
     */
    private static final class AccessWideningVisitor extends ClassVisitor {

        private final List<AccessWidener.WidenerRule> rules;

        AccessWideningVisitor(int api, ClassVisitor cv, List<AccessWidener.WidenerRule> rules) {
            super(api, cv);
            this.rules = rules;
        }

        @Override
        public void visit(int version, int access, String name, String signature,
                String superName, String[] interfaces) {
            int newAccess = access;
            for (AccessWidener.WidenerRule rule : rules) {
                if (rule.isClassRule()) {
                    newAccess = applyClassAccess(newAccess, rule.accessType());
                }
            }
            super.visit(version, newAccess, name, signature, superName, interfaces);
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor,
                String signature, Object value) {
            int newAccess = access;
            for (AccessWidener.WidenerRule rule : rules) {
                if (rule.isFieldRule()
                        && rule.memberName().equals(name)
                        && rule.descriptor().equals(descriptor)) {
                    newAccess = applyMemberAccess(newAccess, rule.accessType());
                }
            }
            return super.visitField(newAccess, name, descriptor, signature, value);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                String signature, String[] exceptions) {
            int newAccess = access;
            for (AccessWidener.WidenerRule rule : rules) {
                if (rule.isMethodRule()
                        && rule.memberName().equals(name)
                        && rule.descriptor().equals(descriptor)) {
                    newAccess = applyMemberAccess(newAccess, rule.accessType());
                }
            }
            return super.visitMethod(newAccess, name, descriptor, signature, exceptions);
        }

        /**
         * Applies a class-level access rule.
         *
         * @param access     the original access flags
         * @param accessType the widener access type
         * @return the modified access flags
         */
        private static int applyClassAccess(int access, AccessWidener.AccessType accessType) {
            switch (accessType) {
                case ACCESSIBLE -> {
                    return (access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
                }
                case EXTENDABLE -> {
                    return (access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL)) | Opcodes.ACC_PROTECTED;
                }
                default -> {
                    return access;
                }
            }
        }

        /**
         * Applies a method or field access rule.
         *
         * @param access     the original access flags
         * @param accessType the widener access type
         * @return the modified access flags
         */
        private static int applyMemberAccess(int access, AccessWidener.AccessType accessType) {
            switch (accessType) {
                case ACCESSIBLE -> {
                    return (access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
                }
                case EXTENDABLE -> {
                    return (access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL)) | Opcodes.ACC_PROTECTED;
                }
                case MUTABLE -> {
                    return access & ~Opcodes.ACC_FINAL;
                }
                default -> {
                    return access;
                }
            }
        }
    }
}
