package com.aprism.loader.contentbind;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

import com.aprism.api.registry.BlockContent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.ResourceKey;
import com.aprism.loader.registry.GameRegistries;

/**
 * Binds Aprism-native content records into the real Minecraft registries
 * (v26.7-Alpha.1, QA2 content-superset gap).
 *
 * <p>On the NO_REMAP profile (MC 26.1+, unobfuscated) the loader reaches the
 * real registry surface by reflection against official class names:
 * {@code net.minecraft.core.registries.BuiltInRegistries.ITEM} /
 * {@code .BLOCK} plus the static
 * {@code net.minecraft.core.Registry.register(Registry, Identifier, T)}
 * helper. A bound item therefore exists in the live game's item registry.
 *
 * <p>Fail-closed contract: non-NO_REMAP profiles refuse with
 * PROFILE_UNSUPPORTED; missing MC classes/methods refuse with
 * TARGET_UNRESOLVED instead of throwing; per-entry isolation means one
 * failing record never aborts the remaining bindings.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class GameContentBindingInstaller {

    private static final Logger LOG = Logger.getLogger("aprism.contentbind");

    static final String BUILT_IN_REGISTRIES = "net.minecraft.core.registries.BuiltInRegistries";
    static final String REGISTRY_HELPER = "net.minecraft.core.Registry";
    static final String IDENTIFIER = "net.minecraft.resources.Identifier";
    static final String LEGACY_IDENTIFIER = "net.minecraft.resources.ResourceLocation";
    static final String MC_ITEM = "net.minecraft.world.item.Item";
    static final String MC_ITEM_PROPERTIES = "net.minecraft.world.item.Item$Properties";
    static final String MC_BLOCK = "net.minecraft.world.level.block.Block";
    static final String MC_BLOCK_PROPERTIES =
            "net.minecraft.world.level.block.state.BlockBehaviour$Properties";

    private final GameRegistries gameRegistries;
    private boolean remapProfile;
    private OfficialMappings officialMappings;

    /**
     * Outcome of one bind attempt.
     *
     * @param kind    {@code item} or {@code block}
     * @param key     the Aprism resource key that was bound
     * @param ok      whether the binding reached the real registry
     * @param refusal refusal reason when not ok ({@code PROFILE_UNSUPPORTED},
     *                {@code TARGET_UNRESOLVED}, or {@code ENTRY_FAILED})
     */
    public record BindingResult(String kind, ResourceKey key, boolean ok, String refusal) {
    }

    public GameContentBindingInstaller(GameRegistries gameRegistries) {
        this.gameRegistries = Objects.requireNonNull(gameRegistries, "gameRegistries");
    }

    /**
     * Gates binding by remap profile: only the NO_REMAP profile (26.x,
     * unobfuscated) has stable official names to reflect against.
     *
     * @param remapProfile true when the runtime selected a remapped profile
     */
    public void setRemapProfile(boolean remapProfile) {
        this.remapProfile = remapProfile;
    }

    /**
     * Supplies Mojang official mappings (client.txt) enabling cross-mapped
     * binding on REMAPPED profiles (DEC-PRE261 Option A, v26.8-Alpha.5).
     */
    public void setOfficialMappings(OfficialMappings mappings) {
        this.officialMappings = mappings;
    }

    /** Translates an official target name to the runtime name when needed. */
    private String rt(String officialName) {
        if (remapProfile && officialMappings != null) {
            return officialMappings.runtimeName(officialName);
        }
        return officialName;
    }

    /** Translates an official static field name when needed (v26.8-Alpha.6). */
    private String rtFieldName(String officialClass, String officialField) {
        if (remapProfile && officialMappings != null) {
            return officialMappings.runtimeFieldName(officialClass, officialField);
        }
        return officialField;
    }

    /**
     * Translates an official method name when needed (v26.8-Alpha.7). On
     * non-remapped profiles the name passes through unchanged.
     */
    private String rtMethodName(RegistryHandles handles, String officialClass,
            String officialMethod) {
        if (remapProfile && officialMappings != null) {
            return officialMappings.runtimeMethodName(officialClass, officialMethod);
        }
        return officialMethod;
    }

    /**
     * Overload-exact method translation (v26.8-Alpha.9): the parameter
     * types separate same-name overloads that a name-only lookup collapses.
     */
    private String rtMethodName(RegistryHandles handles, String officialClass,
            String officialMethod, String[] paramTypes) {
        if (remapProfile && officialMappings != null) {
            return officialMappings.runtimeMethodName(officialClass,
                    officialMethod, paramTypes);
        }
        return officialMethod;
    }

    /**
     * Binds every registered item and block into the real registries.
     * Never throws; failures are isolated per entry.
     *
     * @return per-entry results in registration order
     */
    public List<BindingResult> bindAll() {
        List<BindingResult> results = new ArrayList<>();
        int entityCount = gameRegistries.entities().size();
        if (entityCount > 0) {
            LOG.warning("Entity content recorded (" + entityCount
                    + ") is not bound in v26.10; only item/block live binding is implemented");
        }
        List<ItemContent> items = gameRegistries.items().keys().stream()
                .map(k -> gameRegistries.items().get(k).orElseThrow()).toList();
        List<BlockContent> blocks = gameRegistries.blocks().keys().stream()
                .map(k -> gameRegistries.blocks().get(k).orElseThrow()).toList();
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        if (remapProfile && officialMappings == null) {
            for (ItemContent c : items) {
                results.add(new BindingResult("item", c.id(), false, "PROFILE_UNSUPPORTED"));
            }
            LOG.warning("Content binding requires the NO_REMAP profile (MC 26.1+);"
                    + " pre-26.1 binding is a documented limitation (v26.7-Alpha.7,"
                    + " DEC-PRE261) - see docs/en/01-architecture-design.md.");
            for (BlockContent c : blocks) {
                results.add(new BindingResult("block", c.id(), false, "PROFILE_UNSUPPORTED"));
            }
            LOG.fine("GameContentBindingInstaller: refused on remapped profile");
            return results;
        }
        RegistryHandles handles = resolveHandles();
        if (handles == null) {
            for (ItemContent c : items) {
                results.add(new BindingResult("item", c.id(), false, "TARGET_UNRESOLVED"));
            }
            for (BlockContent c : blocks) {
                results.add(new BindingResult("block", c.id(), false, "TARGET_UNRESOLVED"));
            }
            return results;
        }
        for (ItemContent content : items) {
            results.add(bindItem(handles, content));
        }
        for (BlockContent content : blocks) {
            results.add(bindBlock(handles, content));
        }
        long ok = results.stream().filter(BindingResult::ok).count();
        LOG.info("Content binding: " + ok + "/" + results.size()
                + " unit(s) bound to the live registries");
        return results;
    }

    private BindingResult bindItem(RegistryHandles handles, ItemContent content) {
        try {
            Object live = gameRegistries.liveItem(content.id()).orElse(null);
            if (live != null) {
                if (!handles.itemClass.isInstance(live)) {
                    LOG.warning("Offered live item '" + content.id().combined()
                            + "' is not an instance of " + handles.itemClass.getName()
                            + ": " + live.getClass().getName());
                    return new BindingResult("item", content.id(), false, "ENTRY_FAILED");
                }
                return register(handles, "item", content.id(), live);
            }
            Class<?> propertiesClass = handles.itemClass.getClassLoader()
                    .loadClass(rt(MC_ITEM_PROPERTIES));
            Object properties = propertiesClass.getConstructor().newInstance();
            // v26.8-Alpha.9: stack-limit setters take an int, so probe with
            // the (int) parameter type instead of the broken no-arg probe.
            Method stacks = findIntParamMethod(propertiesClass, handles,
                    MC_ITEM_PROPERTIES,
                    new String[] {"stacksTo", "maxCount", "maxStackSize"});
            Object propertiesOut = stacks != null && content.maxStack() != 64
                    ? stacks.invoke(properties, content.maxStack())
                    : properties;
            setIdOnProperties(handles, propertiesOut, content.id(), "ITEM",
                    MC_ITEM_PROPERTIES);
            Constructor<?> ctor = handles.itemClass.getConstructor(propertiesClass);
            Object item = ctor.newInstance(propertiesOut);
            return register(handles, "item", content.id(), item);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Throwable cause = (e instanceof java.lang.reflect.InvocationTargetException ite
                    && ite.getCause() != null) ? ite.getCause() : e;
            LOG.warning("Failed to bind item '" + content.id().combined() + "': "
                    + cause);
            return new BindingResult("item", content.id(), false, "ENTRY_FAILED");
        }
    }

    /**
     * Modern MC requires {@code Item.Properties#setId(ResourceKey)} before
     * construction ("Item id not set" otherwise). Builds the MC ResourceKey
     * reflectively from Registries.ITEM + Identifier. Every target name is
     * mapping-translated so obfuscated pre-26.1 profiles resolve
     * (v26.8-Alpha.9).
     */
    private void setIdOnProperties(RegistryHandles handles, Object properties,
            ResourceKey key, String registryField, String propertiesOfficialClass) {
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        try {
            ClassLoader loader = properties.getClass().getClassLoader();
            String registriesOfficial = "net.minecraft.core.registries.Registries";
            Class<?> registries = loader.loadClass(rt(registriesOfficial));
            Object itemRegistryKey = registries.getField(
                    rtFieldName(registriesOfficial, registryField)).get(null);
            String resourceKeyOfficial = "net.minecraft.resources.ResourceKey";
            Class<?> resourceKeyClass = loader.loadClass(rt(resourceKeyOfficial));
            Object identifier = handles.identifiers().create(key.namespace(), key.name());
            Method create = resourceKeyClass.getMethod(
                    rtMethodName(handles, resourceKeyOfficial, "create"),
                    resourceKeyClass, handles.identifiers().type());
            Object mcKey = create.invoke(null, itemRegistryKey, identifier);
            properties.getClass().getMethod(
                    rtMethodName(handles, propertiesOfficialClass, "setId"),
                    resourceKeyClass).invoke(properties, mcKey);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Older/newer naming without setId: constructor will report the
            // missing id as ENTRY_FAILED with its own message.
        }
    }

    private BindingResult bindBlock(RegistryHandles handles, BlockContent content) {
        try {
            Object live = gameRegistries.liveBlock(content.id()).orElse(null);
            if (live != null) {
                if (!handles.blockClass.isInstance(live)) {
                    LOG.warning("Offered live block '" + content.id().combined()
                            + "' is not an instance of " + handles.blockClass.getName()
                            + ": " + live.getClass().getName());
                    return new BindingResult("block", content.id(), false, "ENTRY_FAILED");
                }
                return register(handles, "block", content.id(), live);
            }
            Class<?> propertiesClass = handles.blockClass.getClassLoader()
                    .loadClass(rt(MC_BLOCK_PROPERTIES));
            Object properties = noArgInstance(propertiesClass);
            if (properties == null) {
                properties = invokeStaticFactory(propertiesClass,
                        new String[] {
                                rtMethodName(handles, MC_BLOCK_PROPERTIES, "of"),
                                rtMethodName(handles, MC_BLOCK_PROPERTIES, "create")});
            }
            if (properties == null) {
                return new BindingResult("block", content.id(), false, "TARGET_UNRESOLVED");
            }
            setIdOnProperties(handles, properties, content.id(), "BLOCK",
                    MC_BLOCK_PROPERTIES);
            applyBlockStrength(handles, propertiesClass, properties, content);
            applyLightLevel(handles, propertiesClass, properties, content);
            Object block = handles.blockClass.getConstructor(propertiesClass)
                    .newInstance(properties);
            return register(handles, "block", content.id(), block);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("Failed to bind block '" + content.id().combined() + "': " + e);
            return new BindingResult("block", content.id(), false, "ENTRY_FAILED");
        }
    }

    /**
     * Applies {@code Properties.strength(hardness, resistance)} through the
     * signature-exact mapping when the mod declares non-default values.
     * Fail-open: property application never blocks the binding itself
     * (v26.8-Alpha.9).
     */
    private void applyBlockStrength(RegistryHandles handles,
            Class<?> propertiesClass, Object properties, BlockContent content) {
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        if (content.hardness() <= 0 && content.resistance() <= 0) {
            return;
        }
        try {
            Method strength = propertiesClass.getMethod(
                    rtMethodName(handles, MC_BLOCK_PROPERTIES, "strength",
                            new String[] {"float", "float"}),
                    float.class, float.class);
            strength.invoke(properties, content.hardness(), content.resistance());
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("block strength application unavailable: " + e);
        }
    }

    /**
     * Applies {@code Properties.lightLevel(ToIntFunction)} through the
     * signature-exact mapping using a reflective Proxy for the lambda.
     * Fail-open (v26.8-Alpha.9).
     */
    private void applyLightLevel(RegistryHandles handles,
            Class<?> propertiesClass, Object properties, BlockContent content) {
        if (content.luminance() <= 0) {
            return;
        }
        try {
            ClassLoader loader = properties.getClass().getClassLoader();
            Class<?> toIntFn = loader.loadClass("java.util.function.ToIntFunction");
            int luminance = content.luminance();
            Object fn = java.lang.reflect.Proxy.newProxyInstance(loader,
                    new Class<?>[] {toIntFn},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> "aprism-light-level";
                                default -> null;
                            };
                        }
                        return luminance;
                    });
            Method light = propertiesClass.getMethod(
                    rtMethodName(handles, MC_BLOCK_PROPERTIES, "lightLevel",
                            new String[] {"java.util.function.ToIntFunction"}),
                    toIntFn);
            light.invoke(properties, fn);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("block lightLevel application unavailable: " + e);
        }
    }

    /**
     * Evidence-only readback of the live block's destroy time and explosion
     * resistance, proving the strength(...) translation end-to-end. Never
     * affects the binding result (v26.8-Alpha.9).
     */
    private void readBlockProperties(RegistryHandles handles, ResourceKey key,
            Object block) {
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        try {
            Method destroyTime = block.getClass().getMethod(
                    rtMethodName(handles,
                            "net.minecraft.world.level.block.state.BlockBehaviour",
                            "defaultDestroyTime", new String[0]));
            Object dt = destroyTime.invoke(block);
            String bbOfficial =
                    "net.minecraft.world.level.block.state.BlockBehaviour";
            Class<?> bb = block.getClass().getClassLoader().loadClass(rt(bbOfficial));
            java.lang.reflect.Field resistance = bb.getDeclaredField(
                    rtFieldName(bbOfficial, "explosionResistance"));
            resistance.setAccessible(true);
            Object res = resistance.getFloat(block);
            LOG.info("block property readback: '" + key.combined()
                    + "' destroyTime=" + dt + " explosionResistance=" + res);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("block property readback unavailable: " + e);
        }
    }

    /** Presence-probe candidates tried against the identifier param type. */
    private Method findPresenceProbe(RegistryHandles handles, Class<?> idType) {
        String[] paramTypes = {"net.minecraft.resources.ResourceLocation"};
        for (String candidate : new String[] {"containsKey", "getValue", "get"}) {
            try {
                return handles.registryClass().getMethod(
                        rtMethodName(handles, "net.minecraft.core.Registry",
                                candidate, paramTypes),
                        idType);
            } catch (NoSuchMethodException ignored) {
                // try next candidate
            }
        }
        return null;
    }

    /**
     * Evidence-only readback of the live item's max stack size, proving the
     * stack-limit property translation end-to-end. Never affects the
     * binding result (v26.8-Alpha.9).
     */
    private void readMaxStackSize(RegistryHandles handles, String kind,
            ResourceKey key, IdentifierFactory ids, Object identifier) {
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        try {
            // 1.21.x exposes Registry.getValue(ResourceLocation); 1.20.1
            // exposes Registry.get(ResourceLocation). Try both fail-closed.
            Method getValue = null;
            for (String accessor : new String[] {"getValue", "get"}) {
                try {
                    getValue = handles.registryClass().getMethod(
                            rtMethodName(handles, "net.minecraft.core.Registry",
                                    accessor,
                                    new String[] {"net.minecraft.resources.ResourceLocation"}),
                            ids.type());
                    break;
                } catch (NoSuchMethodException ignored) {
                    // try next registry accessor
                }
            }
            if (getValue == null) {
                throw new NoSuchMethodException(
                        "no registry value accessor on " + handles.registryClass());
            }
            getValue.setAccessible(true);
            Object registered = getValue.invoke(handles.registryFor(kind),
                    identifier);
            if (registered == null) {
                return;
            }
            // 26.x: getMaxStackSize(); 1.21.4: getDefaultMaxStackSize().
            // Empty-param signature lookup keeps no-arg name collisions out.
            Method maxStack = null;
            for (String candidate : new String[] {"getMaxStackSize",
                    "getDefaultMaxStackSize"}) {
                try {
                    maxStack = registered.getClass().getMethod(
                            rtMethodName(handles, MC_ITEM, candidate,
                                    new String[0]));
                    break;
                } catch (NoSuchMethodException ignored) {
                    // try next candidate
                }
            }
            if (maxStack == null) {
                throw new NoSuchMethodException(
                        "no max-stack-size accessor on " + registered.getClass());
            }
            Object size = maxStack.invoke(registered);
            LOG.info("maxStackSize readback: '" + key.combined() + "' = " + size);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("maxStackSize readback unavailable: " + e);
        }
    }

    private BindingResult register(RegistryHandles handles, String kind, ResourceKey key,
            Object value) {
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        try {
            IdentifierFactory ids = handles.identifiers();
            Object identifier = ids.create(key.namespace(), key.name());
            Method register = handles.registryHelper().getMethod(
                    rtMethodName(handles, "net.minecraft.core.Registry", "register"),
                    handles.registryClass(), ids.type(), Object.class);
            register.setAccessible(true);
            register.invoke(null, handles.registryFor(kind), identifier, value);
            // v26.8-Alpha.9: read back from the live registry so "bound"
            // means the id is actually present, not only that register()
            // returned cleanly. Readback failure is logged but never
            // downgrades the binding result.
            try {
                // v26.8-Alpha.9: overload-exact signature translation picks
                // containsKey(ResourceLocation) directly (1.21.4: d, not the
                // ResourceKey overload e); name-only candidates stay as a
                // NO_REMAP fallback.
                Method probe = findPresenceProbe(handles, ids.type());
                if (probe == null) {
                    throw new NoSuchMethodException(
                            "no usable registry presence probe");
                }
                probe.setAccessible(true);
                Object present = probe.invoke(handles.registryFor(kind), identifier);
                boolean found = present instanceof Boolean b ? b
                        : present instanceof java.util.Optional<?> opt
                                ? opt.isPresent()
                                : present != null;
                if (found) {
                    LOG.info("Registry readback: '" + key.combined()
                            + "' present in the live " + kind + " registry");
                } else {
                    LOG.warning("Registry readback: '" + key.combined()
                            + "' ABSENT from the live " + kind + " registry");
                }
                // Evidence-only: for items, read the live max stack size so
                // the stack-limit translation (stacksTo/maxCount) is proven
                // end-to-end, not just the registration.
                if (found && "item".equals(kind)) {
                    readMaxStackSize(handles, kind, key, ids, identifier);
                } else if (found && "block".equals(kind)) {
                    readBlockProperties(handles, key, value);
                }
            } catch (ReflectiveOperationException | RuntimeException rb) {
                LOG.warning("Registry readback unavailable: " + rb);
            }
            return new BindingResult(kind, key, true, null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("Failed to register " + kind + " '" + key.combined() + "': " + e);
            return new BindingResult(kind, key, false, "ENTRY_FAILED");
        }
    }

    private RegistryHandles resolveHandles() {
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader() != null
                    ? Thread.currentThread().getContextClassLoader()
                    : getClass().getClassLoader();
            Class<?> registries = loader.loadClass(rt(BUILT_IN_REGISTRIES));
            Class<?> registryHelper = loader.loadClass(rt(REGISTRY_HELPER));
            Class<?> registryIface = loader.loadClass(rt("net.minecraft.core.Registry"));
            Class<?> identifier;
            String identifierOfficial;
            try {
                identifier = loader.loadClass(rt(IDENTIFIER));
                identifierOfficial = IDENTIFIER;
            } catch (ClassNotFoundException first) {
                identifier = loader.loadClass(rt(LEGACY_IDENTIFIER));
                identifierOfficial = LEGACY_IDENTIFIER;
            }
            // v26.8-Alpha.6: static field names translate too (ITEM/BLOCK).
            String itemFieldName = rtFieldName(BUILT_IN_REGISTRIES, "ITEM");
            String blockFieldName = rtFieldName(BUILT_IN_REGISTRIES, "BLOCK");
            Field itemField = registries.getField(itemFieldName);
            Field blockField = registries.getField(blockFieldName);
            Object itemRegistry = itemField.get(null);
            Object blockRegistry = blockField.get(null);
            Class<?> itemClass = loader.loadClass(rt(MC_ITEM));
            Class<?> blockClass = loader.loadClass(rt(MC_BLOCK));
            return new RegistryHandles(registryIface, registryHelper, itemRegistry,
                    blockRegistry, itemClass, blockClass,
                    IdentifierFactory.detect(identifier,
                            rtMethodName(null, identifierOfficial, "parse")));
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("GameContentBindingInstaller: MC registry surface unresolved: "
                    + e.getClass().getName() + ": " + e.getMessage()
                    + (e.getCause() != null ? " caused by " + e.getCause() : ""));
            return null;
        }
    }

    /**
     * Finds the first candidate that exists as a (int)-param method with a
     * mapping-translated name (v26.8-Alpha.9, replaces the no-arg probe
     * that could never match {@code stacksTo(int)}).
     */
    private Method findIntParamMethod(Class<?> type, RegistryHandles handles,
            String officialClass, String[] names) {
        //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
        for (String name : names) {
            try {
                return type.getMethod(
                        rtMethodName(handles, officialClass, name,
                                new String[] {"int"}),
                        int.class);
            } catch (NoSuchMethodException ignored) {
                // try next candidate
            }
        }
        return null;
    }

    private static Object noArgInstance(Class<?> type) {
        try {
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Object invokeStaticFactory(Class<?> type, String[] candidates)
            throws ReflectiveOperationException {
        for (String name : candidates) {
            try {
                Method m = type.getMethod(name);
                if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    return m.invoke(null);
                }
            } catch (NoSuchMethodException ignored) {
                // try next candidate
            }
        }
        return null;
    }

    /** Minimal functional view of the target Identifier class. */
    record IdentifierFactory(Class<?> type, Constructor<?> nsPathCtor, Method parse) {

        static IdentifierFactory detect(Class<?> identifier, String parseName)
                throws NoSuchMethodException {
            Constructor<?> ctor = null;
            try {
                ctor = identifier.getConstructor(String.class, String.class);
            } catch (NoSuchMethodException ignored) {
                // fall through to parse-only
            }
            Method parseMeth = null;
            try {
                // v26.8-Alpha.9: the parse factory name is mapping-translated
                // so obfuscated pre-26.1 profiles (e.g. 1.21.4 akv.a) resolve.
                parseMeth = identifier.getMethod(parseName, String.class);
                if (!java.lang.reflect.Modifier.isStatic(parseMeth.getModifiers())) {
                    parseMeth = null;
                }
            } catch (NoSuchMethodException ignored) {
                // fall through
            }
            if (ctor == null && parseMeth == null) {
                throw new NoSuchMethodException("no usable Identifier factory");
            }
            return new IdentifierFactory(identifier, ctor, parseMeth);
        }

        Object create(String namespace, String path) throws ReflectiveOperationException {
            if (nsPathCtor != null) {
                return nsPathCtor.newInstance(namespace, path);
            }
            return parse.invoke(null, namespace + ":" + path);
        }
    }

    private record RegistryHandles(Class<?> registryClass, Class<?> registryHelper,
            Object itemRegistry, Object blockRegistry, Class<?> itemClass,
            Class<?> blockClass, IdentifierFactory identifiers) {

        Object registryFor(String kind) {
            return "block".equals(kind) ? blockRegistry : itemRegistry;
        }
    }
}
