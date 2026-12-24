package com.aprism.loader.contentbind;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for dedicated-server instance capture (v26.10-Alpha.7).
 *
 * @author AprismLab@StarsailsClover
 */
class LiveInstanceDiscoveryTest {

    static final class FakeMinecraftServer {
        private final Object dispatcher;

        FakeMinecraftServer(Object dispatcher) {
            this.dispatcher = dispatcher;
        }

        public Object getCommands() {
            return new FakeCommands(dispatcher);
        }
    }

    static final class FakeCommands {
        private final Object dispatcher;

        FakeCommands(Object dispatcher) {
            this.dispatcher = dispatcher;
        }

        public Object getDispatcher() {
            return dispatcher;
        }
    }

    @AfterEach
    void tearDown() {
        LiveInstanceDiscovery.reset();
    }

    @Test
    void capturesDedicatedServerAndResolvesDispatcher() {
        Object dispatcher = new Object();
        LiveInstanceDiscovery.captureServerInstance(
                new FakeMinecraftServer(dispatcher));

        assertThat(LiveInstanceDiscovery.capturedServerInstance()).isNotNull();
        assertThat(LiveInstanceDiscovery.dedicatedCommandDispatcher())
                .isSameAs(dispatcher);
        assertThat(LiveInstanceDiscovery.liveCommandDispatcher()).isSameAs(dispatcher);
    }

    @Test
    void ignoresNonServerCandidates() {
        LiveInstanceDiscovery.captureServerInstance("not-a-server");
        assertThat(LiveInstanceDiscovery.capturedServerInstance()).isNull();
    }
}