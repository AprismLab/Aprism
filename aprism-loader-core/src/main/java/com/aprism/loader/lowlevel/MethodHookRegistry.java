package com.aprism.loader.lowlevel;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Static registry of programmatic method hooks. This is the lower-level hook
 * mechanism that MCJEBooster-style engines use to instrument Minecraft
 * methods (e.g. the server tick loop) without requiring Mixin annotations or
 * a mod recompile: callers register a hook against a (class, method,
 * descriptor) triple and the {@link MethodHookTransformer} injects a dispatch
 * call into matching methods at load (or retransform) time.
 *
 * <p>Part of the v26.1-Alpha.8 lower-level API foundation (goal #2).
 *
 * <p>Hooks are keyed by a stable string {@code className.methodName+descriptor}
 * so the injected bytecode only needs to carry one constant. Firing a hook
 * with no listeners is a cheap no-op, so hooks left registered but unused
 * cost almost nothing.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class MethodHookRegistry {

    private static final Logger LOG = Logger.getLogger("aprism.lowlevel");

    private static final Map<String, List<Runnable>> HOOKS = new ConcurrentHashMap<>();
    /** Exit hooks run immediately before a matched method returns (v26.10-Alpha.6). */
    private static final Map<String, List<Runnable>> EXIT_HOOKS = new ConcurrentHashMap<>();
    /** Entry hooks that receive the target instance ({@code this}) (v26.10-Alpha.7). */
    private static final Map<String, List<Consumer<Object>>> RECEIVER_HOOKS =
            new ConcurrentHashMap<>();
    /** Exit hooks that receive the target instance ({@code this}) (v26.10-Alpha.7). */
    private static final Map<String, List<Consumer<Object>>> EXIT_RECEIVER_HOOKS =
            new ConcurrentHashMap<>();

    private MethodHookRegistry() {
    }

    /**
     * Builds the stable hook key for a method.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the method descriptor
     * @return the hook key
     */
    public static String hookKey(String className, String methodName, String descriptor) {
        return className + "." + methodName + descriptor;
    }

    /**
     * Registers a hook listener for a method.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the method descriptor
     * @param listener   the callback invoked each time the hooked method runs
     */
    public static void register(String className, String methodName, String descriptor,
            Runnable listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        HOOKS.computeIfAbsent(hookKey(className, methodName, descriptor),
                k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /**
     * Removes a previously registered hook listener.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the method descriptor
     * @param listener   the callback to remove
     */
    public static void unregister(String className, String methodName, String descriptor,
            Runnable listener) {
        List<Runnable> list = HOOKS.get(hookKey(className, methodName, descriptor));
        if (list != null) {
            list.remove(listener);
        }
    }

    /**
     * Registers a listener that runs immediately before the hooked method
     * returns (all normal return opcodes, v26.10-Alpha.6). This complements
     * the on-enter {@link #register} hook so events such as tick-end can fire
     * after the real method body has completed.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @param listener   the callback invoked before each normal return
     */
    public static void registerExit(String className, String methodName, String descriptor,
            Runnable listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        EXIT_HOOKS.computeIfAbsent(hookKey(className, methodName, descriptor),
                k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /**
     * Removes a previously registered exit hook listener.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @param listener   the callback to remove
     */
    public static void unregisterExit(String className, String methodName, String descriptor,
            Runnable listener) {
        List<Runnable> list = EXIT_HOOKS.get(hookKey(className, methodName, descriptor));
        if (list != null) {
            list.remove(listener);
        }
    }

    /**
     * Whether any exit listener is registered for a method.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @return true when at least one exit listener is registered
     */
    public static boolean hasExitHook(String className, String methodName, String descriptor) {
        List<Runnable> list = EXIT_HOOKS.get(hookKey(className, methodName, descriptor));
        return list != null && !list.isEmpty();
    }

    /**
     * Whether any receiver entry listener is registered for a method.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @return true when at least one receiver entry listener is registered
     */
    public static boolean hasReceiverHook(String className, String methodName,
            String descriptor) {
        List<Consumer<Object>> list =
                RECEIVER_HOOKS.get(hookKey(className, methodName, descriptor));
        return list != null && !list.isEmpty();
    }

    /**
     * Whether any receiver exit listener is registered for a method.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @return true when at least one receiver exit listener is registered
     */
    public static boolean hasExitReceiverHook(String className, String methodName,
            String descriptor) {
        List<Consumer<Object>> list =
                EXIT_RECEIVER_HOOKS.get(hookKey(className, methodName, descriptor));
        return list != null && !list.isEmpty();
    }

    /**
     * Registers an entry listener that receives the target method's
     * {@code this} instance (v26.10-Alpha.7). Intended for instance methods
     * whose callbacks need to inspect the live object, such as capturing a
     * dedicated server instance or reading the current client level.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @param listener   the callback invoked with the receiver instance
     */
    public static void registerReceiver(String className, String methodName,
            String descriptor, Consumer<Object> listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        RECEIVER_HOOKS.computeIfAbsent(hookKey(className, methodName, descriptor),
                k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /**
     * Removes a receiver entry hook listener.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @param listener   the callback to remove
     */
    public static void unregisterReceiver(String className, String methodName,
            String descriptor, Consumer<Object> listener) {
        List<Consumer<Object>> list =
                RECEIVER_HOOKS.get(hookKey(className, methodName, descriptor));
        if (list != null) {
            list.remove(listener);
        }
    }

    /**
     * Registers an exit listener that receives the target method's
     * {@code this} instance immediately before a normal return
     * (v26.10-Alpha.7).
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @param listener   the callback invoked with the receiver instance
     */
    public static void registerExitReceiver(String className, String methodName,
            String descriptor, Consumer<Object> listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        EXIT_RECEIVER_HOOKS.computeIfAbsent(hookKey(className, methodName, descriptor),
                k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /**
     * Removes a receiver exit hook listener.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the JVM descriptor
     * @param listener   the callback to remove
     */
    public static void unregisterExitReceiver(String className, String methodName,
            String descriptor, Consumer<Object> listener) {
        List<Consumer<Object>> list =
                EXIT_RECEIVER_HOOKS.get(hookKey(className, methodName, descriptor));
        if (list != null) {
            list.remove(listener);
        }
    }

    /**
     * Whether any listener is registered for any method of the given class.
     * Used as a fast pre-check by the transformer to skip the ASM pass when
     * no hooks exist for the class at all.
     *
     * @param className the slashed class name
     * @return true when at least one hook is registered for the class
     */
    public static boolean hasAnyHookForClass(String className) {
        String prefix = className + ".";
        for (var entry : HOOKS.entrySet()) {
            if (entry.getKey().startsWith(prefix) && !entry.getValue().isEmpty()) {
                return true;
            }
        }
        for (var entry : EXIT_HOOKS.entrySet()) {
            if (entry.getKey().startsWith(prefix) && !entry.getValue().isEmpty()) {
                return true;
            }
        }
        for (var entry : RECEIVER_HOOKS.entrySet()) {
            if (entry.getKey().startsWith(prefix) && !entry.getValue().isEmpty()) {
                return true;
            }
        }
        for (var entry : EXIT_RECEIVER_HOOKS.entrySet()) {
            if (entry.getKey().startsWith(prefix) && !entry.getValue().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether any listener is registered for a method. Used by the
     * transformer to decide whether a method needs a dispatch injected.
     *
     * @param className  the slashed class name
     * @param methodName the method name
     * @param descriptor the method descriptor
     * @return true when at least one listener is registered
     */
    public static boolean hasHook(String className, String methodName, String descriptor) {
        List<Runnable> list = HOOKS.get(hookKey(className, methodName, descriptor));
        return list != null && !list.isEmpty();
    }

    /**
     * Fires all listeners registered for the given hook key. Called by the
     * bytecode injected by {@link MethodHookTransformer}. A listener that
     * throws is logged and swallowed so a faulty hook never crashes the host
     * game.
     *
     * @param hookKey the hook key (see {@link #hookKey})
     */
    public static void fire(String hookKey) {
        fireListeners(HOOKS, hookKey, "entry");
    }

    /**
     * Fires all exit listeners registered for the given hook key. Called by
     * bytecode injected immediately before a normal return.
     *
     * @param hookKey the hook key (see {@link #hookKey})
     */
    public static void fireExit(String hookKey) {
        fireListeners(EXIT_HOOKS, hookKey, "exit");
    }

    /**
     * Fires all receiver entry listeners for the given hook key.
     *
     * @param hookKey  the hook key (see {@link #hookKey})
     * @param receiver the target method's {@code this} instance
     */
    public static void fireWithReceiver(String hookKey, Object receiver) {
        fireReceiverListeners(RECEIVER_HOOKS, hookKey, receiver, "receiver-entry");
    }

    /**
     * Fires all receiver exit listeners for the given hook key.
     *
     * @param hookKey  the hook key (see {@link #hookKey})
     * @param receiver the target method's {@code this} instance
     */
    public static void fireExitWithReceiver(String hookKey, Object receiver) {
        fireReceiverListeners(EXIT_RECEIVER_HOOKS, hookKey, receiver, "receiver-exit");
    }

    private static void fireReceiverListeners(
            Map<String, List<Consumer<Object>>> registry,
            String hookKey, Object receiver, String phase) {
        List<Consumer<Object>> list = registry.get(hookKey);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (Consumer<Object> listener : list) {
            try {
                listener.accept(receiver);
            } catch (Throwable t) {
                LOG.warning("Method hook " + phase + " " + hookKey + " threw: " + t);
            }
        }
    }

    private static void fireListeners(Map<String, List<Runnable>> registry,
            String hookKey, String phase) {
        List<Runnable> list = registry.get(hookKey);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (Runnable listener : list) {
            try {
                listener.run();
            } catch (Throwable t) {
                LOG.warning("Method hook " + phase + " " + hookKey + " threw: " + t);
            }
        }
    }

    /**
     * Removes all hooks, entry and exit. Called on runtime shutdown for a clean
     * reload cycle.
     */
    public static void clear() {
        HOOKS.clear();
        EXIT_HOOKS.clear();
        RECEIVER_HOOKS.clear();
        EXIT_RECEIVER_HOOKS.clear();
    }
}
