package dev.totem.automata.network;

import io.netty.buffer.Unpooled;
import dev.totem.automata.copper.GolemAreaJobManager;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CopperGolemAreaJobStatusPayloadTest {
    @Test
    void roundTripsBoundedProgressAndTarget() {
        var payload = new CopperGolemAreaJobStatusPayload(UUID.randomUUID(), 9, true, "executing",
                128, 512, 12, 11, 9, 8, 3, "minecraft:overworld", -4, 64, 7);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CopperGolemAreaJobStatusPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, CopperGolemAreaJobStatusPayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsInconsistentOrUnboundedState() {
        UUID golem = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new CopperGolemAreaJobStatusPayload(
                golem, 0, true, "scanning", 20, 10, 0, 0, 0, 0, 0, "", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CopperGolemAreaJobStatusPayload(
                golem, 0, true, "unknown", 0, 10, 0, 0, 0, 0, 0, "", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CopperGolemAreaJobStatusPayload(
                golem, 0, true, "ready", 0, 10, 2, 1, 1, 2, 0, "", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CopperGolemAreaJobStatusPayload(
                golem, 0, true, "scanning", 0, GolemAreaJobManager.MAX_SELECTION_VOLUME + 1L,
                0, 0, 0, 0, 0, "", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CopperGolemAreaJobStatusPayload(
                golem, 0, true, "validating", 0, 10,
                GolemAreaJobManager.MAX_RETAINED_CANDIDATES + 1, 0, 0, 0, 0, "", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CopperGolemAreaJobStatusPayload(
                golem, 0, true, "ready", 0, 10, 3, 3, 3,
                GolemAreaJobManager.MAX_RETAINED_CANDIDATES + 1, 0, "", 0, 0, 0));
    }
}
