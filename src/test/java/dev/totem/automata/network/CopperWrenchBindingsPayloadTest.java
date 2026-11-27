package dev.totem.automata.network;

import org.junit.jupiter.api.Test;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CopperWrenchBindingsPayloadTest {
    @Test
    void preservesLegacyIdentifierAndCompleteSnapshotShape() {
        CopperWrenchBindingsPayload.BindingEntry binding = new CopperWrenchBindingsPayload.BindingEntry(
                "minecraft:overworld", 4, 70, -2, "minecraft:chest", "minecraft:diamond", true, true,
                true, "sort gems", 2, 1, List.of("minecraft:diamond"), List.of(), List.of("minecraft:gems"), List.of());
        CopperWrenchBindingsPayload payload = new CopperWrenchBindingsPayload(
                UUID.randomUUID(), 4, true, "sorting", "transporting", "minecraft:nether_star", 3, 120, true,
                "minecraft:iron_pickaxe", 1, 2, 250, "minecraft:cobblestone", 16,
                "https://example.invalid/v1", "secret", "model", 1, binding,
                new CopperWrenchBindingsPayload.GatheringAreaEntry("minecraft:overworld", true, 0, 64, 0,
                        true, 8, 70, 8), List.of("minecraft:stone"), true, "mine stone", 2, 1,
                List.of("minecraft:stone"), List.of(), List.of("minecraft:base_stone_overworld"), List.of(),
                List.of(binding));

        assertEquals("totem:copper_wrench_bindings", payload.type().id().toString());
        assertEquals(1, payload.bindings().size());
        assertEquals("minecraft:overworld", payload.gatheringArea().dimension());
        assertEquals("minecraft:diamond", payload.bindings().getFirst().itemId());
        assertTrue(payload.infiniteFuel());
    }

    @Test
    void gatheringStrategyAndOptionalModuleAvailabilityRoundTrip() {
        CopperWrenchBindingsPayload legacyShape = new CopperWrenchBindingsPayload(
                UUID.randomUUID(), 1, false, "gathering", "stopped", "minecraft:air", 0, 0, false,
                "minecraft:air", 0, 0, 0, "minecraft:air", 0, "", "", "", 0,
                null, null, List.of(), false, "", 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        CopperWrenchBindingsPayload payload = new CopperWrenchBindingsPayload(
                legacyShape.golemId(), legacyShape.revision(), legacyShape.running(), legacyShape.mode(), legacyShape.activity(),
                legacyShape.fuelItemId(), legacyShape.fuelCount(), legacyShape.fuelTicks(), legacyShape.infiniteFuel(),
                legacyShape.gatheringToolItemId(), legacyShape.gatheringToolCount(), legacyShape.gatheringToolDamage(),
                legacyShape.gatheringToolMaxDamage(), legacyShape.gatheringStorageItemId(), legacyShape.gatheringStorageCount(),
                legacyShape.llmApiUrl(), legacyShape.llmApiKey(), legacyShape.llmModel(), legacyShape.llmActiveCount(),
                legacyShape.sourceContainer(), legacyShape.gatheringArea(), legacyShape.gatheringManualTargets(),
                legacyShape.gatheringLlmEnabled(), legacyShape.gatheringLlmPrompt(), legacyShape.gatheringLlmCachedBlockIds(),
                legacyShape.gatheringLlmCachedTags(), legacyShape.gatheringLlmAllowedBlockIds(), legacyShape.gatheringLlmDeniedBlockIds(),
                legacyShape.gatheringLlmAllowedTags(), legacyShape.gatheringLlmDeniedTags(), legacyShape.bindings(),
                "hammer-area", true, 13, 32, true);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CopperWrenchBindingsPayload.CODEC.encode(buffer, payload);
            CopperWrenchBindingsPayload decoded = CopperWrenchBindingsPayload.CODEC.decode(buffer);
            assertEquals("hammer-area", decoded.gatheringStrategy());
            assertTrue(decoded.hammerAreaAvailable());
            assertEquals(13, decoded.gatheringCarriedCount());
            assertEquals(32, decoded.gatheringCapacity());
            assertTrue(decoded.hammerAreaSelectionValid());
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsUnboundedCarriedStorageStatus() {
        CopperWrenchBindingsPayload payload = new CopperWrenchBindingsPayload(
                UUID.randomUUID(), 1, false, "gathering", "stopped", "minecraft:air", 0, 0, false,
                "minecraft:air", 0, 0, 0, "minecraft:air", 0, "", "", "", 0,
                null, null, List.of(), false, "", 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CopperWrenchBindingsPayload(payload.golemId(), payload.revision(), payload.running(),
                        payload.mode(), payload.activity(), payload.fuelItemId(), payload.fuelCount(), payload.fuelTicks(),
                        payload.infiniteFuel(), payload.gatheringToolItemId(), payload.gatheringToolCount(),
                        payload.gatheringToolDamage(), payload.gatheringToolMaxDamage(), payload.gatheringStorageItemId(),
                        payload.gatheringStorageCount(), payload.llmApiUrl(), payload.llmApiKey(), payload.llmModel(),
                        payload.llmActiveCount(), payload.sourceContainer(), payload.gatheringArea(),
                        payload.gatheringManualTargets(), payload.gatheringLlmEnabled(), payload.gatheringLlmPrompt(),
                        payload.gatheringLlmCachedBlockIds(), payload.gatheringLlmCachedTags(),
                        payload.gatheringLlmAllowedBlockIds(), payload.gatheringLlmDeniedBlockIds(),
                        payload.gatheringLlmAllowedTags(), payload.gatheringLlmDeniedTags(), payload.bindings(),
                        "hammer-area", true, 65, 64, false));
    }

    @Test
    void observerProtocolTwoOwnerBytesRetainTheirOriginalShape() {
        CopperWrenchBindingsPayload payload = new CopperWrenchBindingsPayload(
                UUID.randomUUID(), 3, true, "gathering", "working", "minecraft:coal", 2, 80, false,
                "totem:excavation/iron_hammer", 1, 4, 250, "minecraft:stone", 5,
                "", "", "", 0, null, null, List.of("minecraft:stone"), false, "", 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), "hammer-area", true,
                12, 32, true);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CopperWrenchBindingsPayload.OBSERVER_PROTOCOL_V2_CODEC.encode(buffer, payload);
            CopperWrenchBindingsPayload decoded = CopperWrenchBindingsPayload.OBSERVER_PROTOCOL_V2_CODEC.decode(buffer);
            assertEquals(payload.golemId(), decoded.golemId());
            assertEquals("hammer-area", decoded.gatheringStrategy());
            assertEquals(0, decoded.gatheringCarriedCount());
            assertEquals(16, decoded.gatheringCapacity());
            assertTrue(!decoded.hammerAreaSelectionValid());
        } finally {
            buffer.release();
        }
    }
}
