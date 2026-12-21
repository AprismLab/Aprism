package com.aprism.loader;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.aprism.api.AprismRegistry;
import com.aprism.api.ExtensionContainer;
import com.aprism.api.ExtensionContext;
import com.aprism.api.ExtensionType;
import com.aprism.loader.commands.CommandRegistrationImpl;
import com.aprism.loader.keybinding.KeyBindingRegistryImpl;
import com.aprism.loader.networking.NetworkingRegistry;
import com.aprism.loader.registry.GameRegistries;
import com.aprism.loader.resourcereload.ResourceReloadRegistryImpl;

class ExtensionHostServicesTest {

    @Test
    void fullContextExposesLiveHostServices() {
        CommandRegistrationImpl commands = new CommandRegistrationImpl();
        KeyBindingRegistryImpl keyBindings = new KeyBindingRegistryImpl();
        NetworkingRegistry networking = new NetworkingRegistry();
        ResourceReloadRegistryImpl reload = new ResourceReloadRegistryImpl();
        GameRegistries registries = new GameRegistries();
        ExtensionHostServices services = new ExtensionHostServices(
                commands, keyBindings, networking, reload,
                registries.items(), registries.blocks(), registries.entities());

        ExtensionContext context = new ExtensionContextImpl(
                container(), new AprismEventBusImpl(), simpleRegistry(),
                (k, f) -> { }, a -> { }, r -> { }, n -> { }, services);

        assertSame(commands, context.getCommandRegistration());
        assertSame(keyBindings, context.getKeyBindingRegistry());
        assertSame(networking, context.getNetworkRegistry());
        assertSame(reload, context.getResourceReloadRegistry());
        assertSame(registries.items(), context.getItemRegistry());
        assertSame(registries.blocks(), context.getBlockRegistry());
        assertSame(registries.entities(), context.getEntityRegistry());
    }

    @Test
    void legacyContextFailsClosedWithUnsupportedOperation() {
        ExtensionContext context = new ExtensionContextImpl(
                container(), new AprismEventBusImpl(), simpleRegistry(),
                (k, f) -> { }, a -> { }, r -> { }, n -> { });

        assertThrows(UnsupportedOperationException.class,
                context::getCommandRegistration);
        assertThrows(UnsupportedOperationException.class,
                context::getKeyBindingRegistry);
        assertThrows(UnsupportedOperationException.class,
                context::getNetworkRegistry);
        assertThrows(UnsupportedOperationException.class,
                context::getResourceReloadRegistry);
        assertThrows(UnsupportedOperationException.class,
                context::getItemRegistry);
        assertThrows(UnsupportedOperationException.class,
                context::getBlockRegistry);
        assertThrows(UnsupportedOperationException.class,
                context::getEntityRegistry);
    }

    private static ExtensionContainer container() {
        return new ExtensionContainer() {
            @Override
            public String getExtensionId() {
                return "test-extension";
            }

            @Override
            public ExtensionType getType() {
                return ExtensionType.LOADER_SUPPORT;
            }

            @Override
            public Path getSourcePath() {
                return Path.of("test.aep");
            }

            @Override
            public Object getInstance() {
                return null;
            }

            @Override
            public <T> Optional<T> getInstance(Class<T> type) {
                return Optional.empty();
            }
        };
    }

    private static AprismRegistry simpleRegistry() {
        return new AprismRegistry() {
            @Override
            public <T> T register(String namespace, String name, T entry) {
                return entry;
            }

            @Override
            public <T> Optional<T> get(String namespace, String name) {
                return Optional.empty();
            }

            @Override
            public java.util.Set<String> getNamespaces() {
                return java.util.Set.of();
            }
        };
    }
}