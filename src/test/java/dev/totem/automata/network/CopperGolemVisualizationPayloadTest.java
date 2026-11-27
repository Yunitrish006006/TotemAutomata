package dev.totem.automata.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CopperGolemVisualizationPayloadTest {
    @Test
    void computesInclusiveIntersectionAndRejectsEmptyOrCrossDimensionAreas() {
        var hammer = area("minecraft:overworld", 0, 0, 0, 8, 8, 8);
        var work = area("minecraft:overworld", 4, -2, 3, 10, 5, 6);
        assertEquals(area("minecraft:overworld", 4, 0, 3, 8, 5, 6),
                CopperGolemVisualizationPayload.AreaEntry.intersection(hammer, work));
        assertNull(CopperGolemVisualizationPayload.AreaEntry.intersection(
                hammer, area("minecraft:overworld", 9, 0, 0, 12, 3, 3)));
        assertNull(CopperGolemVisualizationPayload.AreaEntry.intersection(
                hammer, area("minecraft:the_nether", 0, 0, 0, 2, 2, 2)));
    }

    @Test
    void codecPreservesHammerSelectionAndEffectiveIntersection() {
        var hammer = area("minecraft:overworld", 0, 0, 0, 8, 8, 8);
        var effective = area("minecraft:overworld", 2, 1, 2, 6, 7, 6);
        var payload = new CopperGolemVisualizationPayload(UUID.randomUUID(), true, "minecraft:overworld",
                1, 2, 3, "gathering", "working", null, null, hammer, effective, null, List.of());
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CopperGolemVisualizationPayload.CODEC.encode(buffer, payload);
            var decoded = CopperGolemVisualizationPayload.CODEC.decode(buffer);
            assertEquals(hammer, decoded.hammerSelectionArea());
            assertEquals(effective, decoded.effectiveGatheringArea());
        } finally {
            buffer.release();
        }
    }

    private static CopperGolemVisualizationPayload.AreaEntry area(
            String dimension, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return new CopperGolemVisualizationPayload.AreaEntry(dimension, true, minX, minY, minZ,
                true, maxX, maxY, maxZ);
    }
}
