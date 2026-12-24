package com.aprism.loader.contentbind;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.aprism.api.commands.CommandRegistration;
import com.aprism.api.commands.CommandSpec;
import com.aprism.loader.contentbind.BrigadierCommandBinder.BindResult;
// GitHub@NDBlockConnect | BlockConnect@StarsailsClover

/**
 * Tests for {@link BrigadierCommandBinder} against the test-sourceset
 * Brigadier stubs (live-game dispatcher discovery is a follow-up milestone).
 */
class BrigadierCommandBinderTest {

    @Test
    void bindsFrozenSpecsIntoLiveDispatcher() {
        var reg = new com.aprism.loader.commands.CommandRegistrationImpl();
        reg.openWindow();
        boolean[] ran = {false};
        reg.register(new CommandSpec("aprism_ping", "test", (Runnable) () -> ran[0] = true));
        reg.freezeWindow();

        BrigadierCommandBinder installer = new BrigadierCommandBinder(reg);
        installer.attachDispatcher(
                new com.mojang.brigadier.CommandDispatcher<Object>());
        List<BindResult> results = installer.bindAll();

        assertEquals(1, results.size());
        assertTrue(results.get(0).ok(), "refusal=" + results.get(0).refusal());
    }

    @Test
    @SuppressWarnings("unchecked")
    void proxyOnlyRunsHandlerForRunMethod() {
        var reg = new com.aprism.loader.commands.CommandRegistrationImpl();
        reg.openWindow();
        java.util.concurrent.atomic.AtomicInteger runs =
                new java.util.concurrent.atomic.AtomicInteger();
        reg.register(new CommandSpec("aprism_only_run", "test",
                (Runnable) runs::incrementAndGet));
        reg.freezeWindow();

        var dispatcher = new com.mojang.brigadier.CommandDispatcher<Object>();
        var binder = new BrigadierCommandBinder(reg);
        binder.attachDispatcher(dispatcher);
        binder.bindAll();

        var command = (com.mojang.brigadier.Command<Object>)
                dispatcher.registered.get("aprism_only_run");
        assertNotNull(command);
        assertTrue(command.toString().contains("aprism_only_run"));
        assertEquals(System.identityHashCode(command), command.hashCode());
        assertEquals(0, runs.get(), "toString/hashCode must not execute the handler");
        assertEquals(1, command.run(null));
        assertEquals(1, runs.get());
    }

    @Test
    void noDispatcherRefusesFailClosed() {
        var reg = new com.aprism.loader.commands.CommandRegistrationImpl();
        reg.openWindow();
        reg.register(new CommandSpec("aprism_x", "test", (Runnable) () -> { }));
        reg.freezeWindow();

        List<BindResult> results = new BrigadierCommandBinder(reg).bindAll();
        assertEquals(1, results.size());
        assertFalse(results.get(0).ok());
        assertEquals("NO_DISPATCHER", results.get(0).refusal());
    }

    @Test
    void remapProfileRefusesEverything() {
        var reg = new com.aprism.loader.commands.CommandRegistrationImpl();
        reg.openWindow();
        reg.register(new CommandSpec("aprism_y", "test", (Runnable) () -> { }));
        reg.freezeWindow();

        BrigadierCommandBinder installer = new BrigadierCommandBinder(reg);
        installer.setRemapProfile(true);
        List<BindResult> results = installer.bindAll();
        assertEquals("PROFILE_UNSUPPORTED", results.get(0).refusal());
    }

    @Test
    void emptyRegistrationBindsNothing() {
        var reg = new com.aprism.loader.commands.CommandRegistrationImpl();
        List<BindResult> results =
                new BrigadierCommandBinder(reg).bindAll();
        assertTrue(results.isEmpty());
    }
}
