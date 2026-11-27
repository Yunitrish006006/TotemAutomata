package dev.totem.automata.client;

import dev.totem.automata.network.CopperWrenchBindingsPayload;
import dev.totem.automata.network.CopperGolemAreaJobStatusPayload;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;

class CopperGolemMenuPayloadStateTest {
    @Test void holdsOtherGolemPayloadUntilItsScreenOpens() {
        UUID id = UUID.randomUUID(); CopperWrenchBindingsPayload payload = new CopperWrenchBindingsPayload(id, 0, false, "sorting", "stopped", "minecraft:air", 0, 0, false, "minecraft:air", 0, 0, 0, "minecraft:air", 0, "", "", "", 0, null, null, List.of(), false, "", 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        CopperGolemMenuPayloadState state = new CopperGolemMenuPayloadState(); AtomicReference<CopperWrenchBindingsPayload> received = new AtomicReference<>();
        state.receive(payload); state.open(id, received::set); assertSame(payload, received.get());
    }

    @Test void routesOnlyLiveAreaStatusAndDropsUpdatesAfterClose() {
        UUID id = UUID.randomUUID();
        CopperGolemMenuPayloadState state = new CopperGolemMenuPayloadState();
        AtomicReference<CopperGolemAreaJobStatusPayload> received = new AtomicReference<>();
        java.util.function.Consumer<CopperWrenchBindingsPayload> fullConsumer = ignored -> { };
        var status = new CopperGolemAreaJobStatusPayload(id, 1, true, "scanning",
                0, 10, 0, 0, 0, 0, 0, "", 0, 0, 0);
        state.receiveAreaStatus(status);
        assertNull(received.get());
        state.open(id, fullConsumer, received::set);
        state.receiveAreaStatus(status);
        assertSame(status, received.get());
        state.close(fullConsumer);
        state.receiveAreaStatus(new CopperGolemAreaJobStatusPayload(id, 2, true, "scanning",
                1, 10, 0, 0, 0, 0, 0, "", 0, 0, 0));
        assertSame(status, received.get());
    }
}
