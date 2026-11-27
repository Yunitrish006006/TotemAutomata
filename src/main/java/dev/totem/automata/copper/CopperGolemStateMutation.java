package dev.totem.automata.copper;

import dev.totem.automata.network.CopperGolemGatheringTargetPayload;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayList;
import java.util.List;

/** Server-authoritative mutations for the persisted Copper Golem schema. */
public final class CopperGolemStateMutation {
    private static final String TRIED_DESTINATIONS = "totem_automata_tried_destinations";
    private static final String SOURCE_SLOT = "totem_automata_source_slot";
    private static final String GATHERING_TOOL = "totem_automata_gathering_tool_stack";
    private static final String GATHERING_STORAGE = "totem_automata_gathering_storage_stack";
    private static final String GATHERING_STORAGE_SLOT_PREFIX = "totem_automata_gathering_storage_slot_";
    private static final List<String> SORTING_BLOCKED_KEYS = List.of(
            "totem_automata_sorting_blocked",
            "totem_automata_blocked_source_container_dim",
            "totem_automata_blocked_source_container_x",
            "totem_automata_blocked_source_container_y",
            "totem_automata_blocked_source_container_z",
            "totem_automata_blocked_source_hash",
            "totem_automata_blocked_bindings_hash",
            "totem_automata_blocked_targets_hash"
    );

    private CopperGolemStateMutation() { }

    public static void setTransportEnabled(CompoundTag tag, boolean enabled) {
        tag.putBoolean(CopperGolemData.TAG_TRANSPORT_ENABLED, enabled);
        clearSortingBlocked(tag);
        CopperGolemData.bumpRevision(tag);
    }

    public static boolean canSwitchMode(CompoundTag tag, boolean hasSortingHandItem) {
        if (tag.getBooleanOr(CopperGolemData.TAG_TRANSPORT_ENABLED, false)) return false;
        CopperGolemMode current = CopperGolemData.mode(tag);
        if (current == CopperGolemMode.SORTING) return !hasSortingHandItem && !tag.contains(SOURCE_SLOT);
        return !tag.contains(GATHERING_TOOL) && !hasGatheringStorage(tag) && GatheringRuntimeState.target(tag).isEmpty();
    }

    public static void setMode(CompoundTag tag, CopperGolemMode mode) {
        tag.putString(CopperGolemData.TAG_MODE, mode.id());
        tag.remove(TRIED_DESTINATIONS);
        GatheringRuntimeState.resetSearch(tag, true);
        clearSortingBlocked(tag);
        CopperGolemData.bumpRevision(tag);
    }

    public static boolean setGatheringStrategy(CompoundTag tag, GatheringStrategy strategy) {
        GatheringStrategy current = CopperGolemData.gatheringStrategy(tag);
        if (current == strategy) return false;
        tag.putString(CopperGolemData.TAG_GATHERING_STRATEGY, strategy.id());
        GatheringRuntimeState.resetSearch(tag, true);
        CopperGolemData.bumpRevision(tag);
        return true;
    }

    public static void configureGolemLlm(CompoundTag tag, String apiUrl, String apiKey, String model) {
        GolemLlmState.write(tag, new GolemLlmState.Config(apiUrl, apiKey, model));
        clearSortingBlocked(tag);
        CopperGolemData.bumpRevision(tag);
    }

    public static void configureBindingLlm(CompoundTag tag, CopperGolemBinding binding, boolean enabled, String prompt) {
        SortingLlmState.configure(tag, binding, enabled, prompt);
        clearSortingBlocked(tag);
        CopperGolemData.bumpRevision(tag);
    }

    public static void moveBindingLlmCache(CompoundTag tag, CopperGolemBinding binding, String value, boolean tagValue, boolean allowed) {
        SortingLlmState.Config current = SortingLlmState.get(tag, binding);
        List<String> allowedItems = new ArrayList<>(current.allowedItemIds());
        List<String> deniedItems = new ArrayList<>(current.deniedItemIds());
        List<String> allowedTags = new ArrayList<>(current.allowedTags());
        List<String> deniedTags = new ArrayList<>(current.deniedTags());
        move(value, allowed, tagValue ? allowedTags : allowedItems, tagValue ? deniedTags : deniedItems);
        SortingLlmState.replace(tag, new SortingLlmState.Config(binding, current.enabled(), current.prompt(), allowedItems, deniedItems, allowedTags, deniedTags));
        clearSortingBlocked(tag);
        CopperGolemData.bumpRevision(tag);
    }

    public static void configureGatheringLlm(CompoundTag tag, boolean enabled, String prompt) {
        GatheringLlmState.configure(tag, enabled, prompt);
        GatheringRuntimeState.resetSearch(tag, true);
        clearSortingBlocked(tag);
        CopperGolemData.bumpRevision(tag);
    }

    public static boolean removeGatheringTarget(CompoundTag tag, String value, boolean tagValue, CopperGolemGatheringTargetPayload.TargetSet targetSet) {
        boolean changed = switch (targetSet) {
            case MANUAL -> !tagValue && GatheringConfiguration.removeManualTarget(tag, value);
            case ALLOWED -> GatheringLlmState.removeCachedDecision(tag, value, tagValue, true);
            case DENIED -> GatheringLlmState.removeCachedDecision(tag, value, tagValue, false);
        };
        if (changed) {
            GatheringRuntimeState.resetSearch(tag, true);
            CopperGolemData.bumpRevision(tag);
        }
        return changed;
    }

    public static void clearSortingBlocked(CompoundTag tag) {
        for (String key : SORTING_BLOCKED_KEYS) tag.remove(key);
    }

    private static boolean hasGatheringStorage(CompoundTag tag) {
        if (tag.contains(GATHERING_STORAGE)) return true;
        for (int slot = 0; slot < GatheringStorage.MAX_STACK_SIZE; slot++) {
            if (tag.contains(GATHERING_STORAGE_SLOT_PREFIX + slot)) return true;
        }
        return false;
    }

    private static void move(String value, boolean allowed, List<String> allowedValues, List<String> deniedValues) {
        if (value == null || value.isBlank()) return;
        String normalized = value.trim();
        List<String> destination = allowed ? allowedValues : deniedValues;
        List<String> opposite = allowed ? deniedValues : allowedValues;
        if (!destination.contains(normalized)) destination.add(normalized);
        opposite.remove(normalized);
    }
}
