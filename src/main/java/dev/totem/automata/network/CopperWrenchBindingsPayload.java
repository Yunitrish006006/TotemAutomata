package dev.totem.automata.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Complete server-authoritative Copper Wrench menu snapshot.
 *
 * <p>The payload uses the canonical Automata wire identifier and is registered
 * by the production Wrench authority.</p>
 */
public record CopperWrenchBindingsPayload(
        UUID golemId, int revision, boolean running, String mode, String activity,
        String fuelItemId, int fuelCount, int fuelTicks, boolean infiniteFuel,
        String gatheringToolItemId, int gatheringToolCount, int gatheringToolDamage, int gatheringToolMaxDamage,
        String gatheringStorageItemId, int gatheringStorageCount,
        String llmApiUrl, String llmApiKey, String llmModel, int llmActiveCount,
        BindingEntry sourceContainer, GatheringAreaEntry gatheringArea, List<String> gatheringManualTargets,
        boolean gatheringLlmEnabled, String gatheringLlmPrompt, int gatheringLlmCachedBlockIds,
        int gatheringLlmCachedTags, List<String> gatheringLlmAllowedBlockIds,
        List<String> gatheringLlmDeniedBlockIds, List<String> gatheringLlmAllowedTags,
        List<String> gatheringLlmDeniedTags, List<BindingEntry> bindings,
        String gatheringStrategy, boolean hammerAreaAvailable,
        int gatheringCarriedCount, int gatheringCapacity, boolean hammerAreaSelectionValid
) implements CustomPacketPayload {

    public CopperWrenchBindingsPayload {
        if (gatheringCarriedCount < 0 || gatheringCarriedCount > 64
                || gatheringCapacity < 1 || gatheringCapacity > 64) {
            throw new IllegalArgumentException("Copper Golem carried-storage status is out of range");
        }
    }

    /** Compatibility constructor for legacy-shaped snapshot producers. */
    public CopperWrenchBindingsPayload(UUID golemId, int revision, boolean running, String mode, String activity,
            String fuelItemId, int fuelCount, int fuelTicks, boolean infiniteFuel,
            String gatheringToolItemId, int gatheringToolCount, int gatheringToolDamage, int gatheringToolMaxDamage,
            String gatheringStorageItemId, int gatheringStorageCount, String llmApiUrl, String llmApiKey,
            String llmModel, int llmActiveCount, BindingEntry sourceContainer, GatheringAreaEntry gatheringArea,
            List<String> gatheringManualTargets, boolean gatheringLlmEnabled, String gatheringLlmPrompt,
            int gatheringLlmCachedBlockIds, int gatheringLlmCachedTags, List<String> gatheringLlmAllowedBlockIds,
            List<String> gatheringLlmDeniedBlockIds, List<String> gatheringLlmAllowedTags,
            List<String> gatheringLlmDeniedTags, List<BindingEntry> bindings) {
        this(golemId, revision, running, mode, activity, fuelItemId, fuelCount, fuelTicks, infiniteFuel,
                gatheringToolItemId, gatheringToolCount, gatheringToolDamage, gatheringToolMaxDamage,
                gatheringStorageItemId, gatheringStorageCount, llmApiUrl, llmApiKey, llmModel, llmActiveCount,
                sourceContainer, gatheringArea, gatheringManualTargets, gatheringLlmEnabled, gatheringLlmPrompt,
                gatheringLlmCachedBlockIds, gatheringLlmCachedTags, gatheringLlmAllowedBlockIds,
                gatheringLlmDeniedBlockIds, gatheringLlmAllowedTags, gatheringLlmDeniedTags, bindings,
                "single-target", false, 0, 16, false);
    }

    /** Compatibility constructor for snapshots before server-authoritative area feedback was added. */
    public CopperWrenchBindingsPayload(UUID golemId, int revision, boolean running, String mode, String activity,
            String fuelItemId, int fuelCount, int fuelTicks, boolean infiniteFuel,
            String gatheringToolItemId, int gatheringToolCount, int gatheringToolDamage, int gatheringToolMaxDamage,
            String gatheringStorageItemId, int gatheringStorageCount,
            String llmApiUrl, String llmApiKey, String llmModel, int llmActiveCount,
            BindingEntry sourceContainer, GatheringAreaEntry gatheringArea, List<String> gatheringManualTargets,
            boolean gatheringLlmEnabled, String gatheringLlmPrompt, int gatheringLlmCachedBlockIds,
            int gatheringLlmCachedTags, List<String> gatheringLlmAllowedBlockIds,
            List<String> gatheringLlmDeniedBlockIds, List<String> gatheringLlmAllowedTags,
            List<String> gatheringLlmDeniedTags, List<BindingEntry> bindings,
            String gatheringStrategy, boolean hammerAreaAvailable) {
        this(golemId, revision, running, mode, activity, fuelItemId, fuelCount, fuelTicks, infiniteFuel,
                gatheringToolItemId, gatheringToolCount, gatheringToolDamage, gatheringToolMaxDamage,
                gatheringStorageItemId, gatheringStorageCount, llmApiUrl, llmApiKey, llmModel, llmActiveCount,
                sourceContainer, gatheringArea, gatheringManualTargets, gatheringLlmEnabled, gatheringLlmPrompt,
                gatheringLlmCachedBlockIds, gatheringLlmCachedTags, gatheringLlmAllowedBlockIds,
                gatheringLlmDeniedBlockIds, gatheringLlmAllowedTags, gatheringLlmDeniedTags, bindings,
                gatheringStrategy, hammerAreaAvailable, 0, 16, false);
    }

    public static final Type<CopperWrenchBindingsPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("totem", "copper_wrench_bindings"));
    private static final int MAX_CACHE_VALUES = 64;
    private static final int MAX_CACHE_VALUE_LENGTH = 256;
    private static final int MAX_BINDINGS = 128;

    public record BindingEntry(String dimension, int x, int y, int z, String blockId, String itemId,
                               boolean loaded, boolean available, boolean llmEnabled, String llmPrompt,
                               int llmCachedItemIds, int llmCachedTags, List<String> llmAllowedItemIds,
                               List<String> llmDeniedItemIds, List<String> llmAllowedTags,
                               List<String> llmDeniedTags) { }

    public record GatheringAreaEntry(String dimension, boolean hasCornerA, int cornerAX, int cornerAY, int cornerAZ,
                                     boolean hasCornerB, int cornerBX, int cornerBY, int cornerBZ) { }

    public static final StreamCodec<FriendlyByteBuf, CopperWrenchBindingsPayload> CODEC = codec(true);
    /** Stable owner-byte codec for Observer protocol 2; new bounded status lives in semantic metadata. */
    public static final StreamCodec<FriendlyByteBuf, CopperWrenchBindingsPayload> OBSERVER_PROTOCOL_V2_CODEC = codec(false);

    private static StreamCodec<FriendlyByteBuf, CopperWrenchBindingsPayload> codec(boolean includeAreaFeedback) {
        return StreamCodec.of(
                (buf, payload) -> {
                    buf.writeUUID(payload.golemId()); buf.writeInt(payload.revision()); buf.writeBoolean(payload.running());
                    buf.writeUtf(payload.mode(), 32); buf.writeUtf(payload.activity(), 64); buf.writeUtf(payload.fuelItemId(), 128);
                    buf.writeInt(payload.fuelCount()); buf.writeInt(payload.fuelTicks()); buf.writeBoolean(payload.infiniteFuel());
                    buf.writeUtf(payload.gatheringToolItemId(), 128);
                    buf.writeInt(payload.gatheringToolCount()); buf.writeInt(payload.gatheringToolDamage()); buf.writeInt(payload.gatheringToolMaxDamage());
                    buf.writeUtf(payload.gatheringStorageItemId(), 128); buf.writeInt(payload.gatheringStorageCount());
                    buf.writeUtf(payload.llmApiUrl(), 2048); buf.writeUtf(payload.llmApiKey(), 512); buf.writeUtf(payload.llmModel(), 256);
                    buf.writeInt(payload.llmActiveCount()); writeOptionalBindingEntry(buf, payload.sourceContainer());
                    writeOptionalGatheringArea(buf, payload.gatheringArea()); writeStringList(buf, payload.gatheringManualTargets());
                    buf.writeBoolean(payload.gatheringLlmEnabled()); buf.writeUtf(payload.gatheringLlmPrompt(), 2048);
                    buf.writeInt(payload.gatheringLlmCachedBlockIds()); buf.writeInt(payload.gatheringLlmCachedTags());
                    writeStringList(buf, payload.gatheringLlmAllowedBlockIds()); writeStringList(buf, payload.gatheringLlmDeniedBlockIds());
                    writeStringList(buf, payload.gatheringLlmAllowedTags()); writeStringList(buf, payload.gatheringLlmDeniedTags());
                    List<BindingEntry> bindings = payload.bindings() == null ? List.of() : payload.bindings();
                    buf.writeInt(Math.min(bindings.size(), MAX_BINDINGS));
                    for (int i = 0; i < bindings.size() && i < MAX_BINDINGS; i++) writeBindingEntry(buf, bindings.get(i));
                    buf.writeUtf(payload.gatheringStrategy(), 32); buf.writeBoolean(payload.hammerAreaAvailable());
                    if (includeAreaFeedback) {
                        buf.writeVarInt(payload.gatheringCarriedCount()); buf.writeVarInt(payload.gatheringCapacity());
                        buf.writeBoolean(payload.hammerAreaSelectionValid());
                    }
                },
                buf -> {
                    UUID golemId = buf.readUUID(); int revision = buf.readInt(); boolean running = buf.readBoolean();
                    String mode = buf.readUtf(32); String activity = buf.readUtf(64); String fuelItemId = buf.readUtf(128);
                    int fuelCount = buf.readInt(); int fuelTicks = buf.readInt(); boolean infiniteFuel = buf.readBoolean();
                    String toolId = buf.readUtf(128); int toolCount = buf.readInt(); int toolDamage = buf.readInt();
                    int toolMaxDamage = buf.readInt(); String storageId = buf.readUtf(128); int storageCount = buf.readInt();
                    String apiUrl = buf.readUtf(2048); String apiKey = buf.readUtf(512); String model = buf.readUtf(256);
                    int llmActiveCount = buf.readInt(); BindingEntry source = readOptionalBindingEntry(buf);
                    GatheringAreaEntry area = readOptionalGatheringArea(buf); List<String> manualTargets = readStringList(buf);
                    boolean gatheringLlmEnabled = buf.readBoolean(); String gatheringLlmPrompt = buf.readUtf(2048);
                    int cachedBlocks = buf.readInt(); int cachedTags = buf.readInt();
                    List<String> allowedBlocks = readStringList(buf); List<String> deniedBlocks = readStringList(buf);
                    List<String> allowedTags = readStringList(buf); List<String> deniedTags = readStringList(buf);
                    List<BindingEntry> bindings = readBindings(buf); String strategy = buf.readUtf(32);
                    boolean hammerAvailable = buf.readBoolean();
                    if (includeAreaFeedback) {
                        return new CopperWrenchBindingsPayload(golemId, revision, running, mode, activity,
                                fuelItemId, fuelCount, fuelTicks, infiniteFuel, toolId, toolCount, toolDamage,
                                toolMaxDamage, storageId, storageCount, apiUrl, apiKey, model, llmActiveCount,
                                source, area, manualTargets, gatheringLlmEnabled, gatheringLlmPrompt, cachedBlocks,
                                cachedTags, allowedBlocks, deniedBlocks, allowedTags, deniedTags, bindings,
                                strategy, hammerAvailable, buf.readVarInt(), buf.readVarInt(), buf.readBoolean());
                    }
                    return new CopperWrenchBindingsPayload(golemId, revision, running, mode, activity,
                            fuelItemId, fuelCount, fuelTicks, infiniteFuel, toolId, toolCount, toolDamage,
                            toolMaxDamage, storageId, storageCount, apiUrl, apiKey, model, llmActiveCount,
                            source, area, manualTargets, gatheringLlmEnabled, gatheringLlmPrompt, cachedBlocks,
                            cachedTags, allowedBlocks, deniedBlocks, allowedTags, deniedTags, bindings,
                            strategy, hammerAvailable);
                });
    }

    private static List<BindingEntry> readBindings(FriendlyByteBuf buf) {
        int count = buf.readInt();
        if (count < 0 || count > MAX_BINDINGS) throw new IllegalArgumentException("Copper Wrench binding count out of range");
        List<BindingEntry> bindings = new ArrayList<>(count);
        for (int i = 0; i < count; i++) bindings.add(readBindingEntry(buf));
        return bindings;
    }

    private static void writeOptionalBindingEntry(FriendlyByteBuf buf, BindingEntry binding) {
        buf.writeBoolean(binding != null); if (binding != null) writeBindingEntry(buf, binding);
    }

    private static BindingEntry readOptionalBindingEntry(FriendlyByteBuf buf) {
        return buf.readBoolean() ? readBindingEntry(buf) : null;
    }

    private static void writeOptionalGatheringArea(FriendlyByteBuf buf, GatheringAreaEntry area) {
        buf.writeBoolean(area != null);
        if (area == null) return;
        buf.writeUtf(area.dimension(), 128); buf.writeBoolean(area.hasCornerA()); buf.writeInt(area.cornerAX());
        buf.writeInt(area.cornerAY()); buf.writeInt(area.cornerAZ()); buf.writeBoolean(area.hasCornerB());
        buf.writeInt(area.cornerBX()); buf.writeInt(area.cornerBY()); buf.writeInt(area.cornerBZ());
    }

    private static GatheringAreaEntry readOptionalGatheringArea(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        return new GatheringAreaEntry(buf.readUtf(128), buf.readBoolean(), buf.readInt(), buf.readInt(), buf.readInt(),
                buf.readBoolean(), buf.readInt(), buf.readInt(), buf.readInt());
    }

    private static void writeBindingEntry(FriendlyByteBuf buf, BindingEntry binding) {
        buf.writeUtf(binding.dimension(), 128); buf.writeInt(binding.x()); buf.writeInt(binding.y()); buf.writeInt(binding.z());
        buf.writeUtf(binding.blockId(), 128); buf.writeUtf(binding.itemId(), 128); buf.writeBoolean(binding.loaded());
        buf.writeBoolean(binding.available()); buf.writeBoolean(binding.llmEnabled()); buf.writeUtf(binding.llmPrompt(), 2048);
        buf.writeInt(binding.llmCachedItemIds()); buf.writeInt(binding.llmCachedTags()); writeStringList(buf, binding.llmAllowedItemIds());
        writeStringList(buf, binding.llmDeniedItemIds()); writeStringList(buf, binding.llmAllowedTags()); writeStringList(buf, binding.llmDeniedTags());
    }

    private static BindingEntry readBindingEntry(FriendlyByteBuf buf) {
        return new BindingEntry(buf.readUtf(128), buf.readInt(), buf.readInt(), buf.readInt(), buf.readUtf(128), buf.readUtf(128),
                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readUtf(2048), buf.readInt(), buf.readInt(),
                readStringList(buf), readStringList(buf), readStringList(buf), readStringList(buf));
    }

    private static void writeStringList(FriendlyByteBuf buf, List<String> values) {
        List<String> normalized = values == null ? List.of() : values.stream()
                .filter(value -> value != null && !value.isBlank()).limit(MAX_CACHE_VALUES).toList();
        buf.writeInt(normalized.size());
        for (String value : normalized) buf.writeUtf(value, MAX_CACHE_VALUE_LENGTH);
    }

    private static List<String> readStringList(FriendlyByteBuf buf) {
        int count = buf.readInt();
        if (count < 0 || count > MAX_CACHE_VALUES) throw new IllegalArgumentException("Copper Wrench cache size out of range");
        List<String> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String value = buf.readUtf(MAX_CACHE_VALUE_LENGTH);
            if (!value.isBlank()) values.add(value);
        }
        return values;
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
