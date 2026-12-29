package dev.totem.automata.client;

import dev.totem.automata.menu.CopperGolemMenu;
import dev.totem.automata.menu.CopperGolemMenuOpenData;
import dev.totem.automata.menu.CopperGolemMenuRegistration;
import dev.totem.core.api.v1.client.observer.ObserverRemoteCursor;
import dev.totem.core.api.v1.client.observer.ObserverScreenContext;
import dev.totem.core.api.v1.client.observer.ObserverScreenHandle;
import dev.totem.core.api.v1.client.observer.ObserverScreenProvider;
import dev.totem.core.api.v1.client.observer.ObserverScreenSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import dev.totem.automata.network.CopperWrenchBindingsPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.Optional;
import java.util.Map;
import java.util.HashMap;

/** Automata-owned factory for the real Copper Golem screen. */
public final class AutomataObserverScreenProvider implements ObserverScreenProvider {
    public static final int PROTOCOL_VERSION = 2;

    @Override public String familyId() { return "automata_copper_golem"; }
    @Override public int protocolVersion() { return PROTOCOL_VERSION; }
    @Override public Set<String> variants() { return Set.of(""); }

    @Override public Optional<ObserverScreenSnapshot> capture(Screen candidate, long sequence) {
        if (!(candidate instanceof CopperGolemMenuScreen screen) || screen.totem$isObserverReadOnly()) {
            return Optional.empty();
        }
        return screen.observerCaptureSource().map(source -> {
            CopperWrenchBindingsPayload safe = redact(source);
            Map<String, String> metadata = new HashMap<>();
            metadata.put("golem_id", safe.golemId().toString());
            metadata.put("gathering_carried_count", Integer.toString(safe.gatheringCarriedCount()));
            metadata.put("gathering_storage_page", Integer.toString(screen.getMenu().gatheringStoragePage()));
            metadata.put("gathering_capacity", Integer.toString(safe.gatheringCapacity()));
            metadata.put("hammer_area_selection_valid", Boolean.toString(safe.hammerAreaSelectionValid()));
            screen.observerAreaJobStatus().ifPresent(status -> {
                metadata.put("area_job_active", Boolean.toString(status.active()));
                metadata.put("area_job_sequence", Long.toString(status.sequence()));
                metadata.put("area_job_phase", status.phase());
                metadata.put("area_job_scanned", Long.toString(status.scannedPositions()));
                metadata.put("area_job_total", Long.toString(status.selectionPositions()));
                metadata.put("area_job_candidates", Integer.toString(status.candidateCount()));
                metadata.put("area_job_validated", Integer.toString(status.validatedCandidateCount()));
                metadata.put("area_job_selected", Integer.toString(status.selectedCandidateCount()));
                metadata.put("area_job_admitted", Integer.toString(status.admittedTargetCount()));
                metadata.put("area_job_completed", Integer.toString(status.completedTargetCount()));
                metadata.put("area_job_dimension", status.targetDimension());
                metadata.put("area_job_x", Integer.toString(status.targetX()));
                metadata.put("area_job_y", Integer.toString(status.targetY()));
                metadata.put("area_job_z", Integer.toString(status.targetZ()));
            });
            return new ObserverScreenSnapshot(familyId(), "", protocolVersion(), sequence, screen.getTitle(),
                    screen.getMenu().getItems(), new int[0], Map.copyOf(metadata),
                    encode(safe));
        });
    }

    @Override
    public ObserverScreenHandle create(ObserverScreenContext context, ObserverScreenSnapshot snapshot) {
        if (!supports(snapshot)) throw new IllegalArgumentException("Incompatible Automata Observer snapshot");
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) throw new IllegalStateException("Observer player is unavailable");
        UUID golemId;
        try {
            golemId = UUID.fromString(snapshot.metadata().getOrDefault("golem_id", context.targetId().toString()));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid observer golem identity", invalid);
        }
        Inventory detachedInventory = new Inventory(minecraft.player, new EntityEquipment());
        CopperGolemMenu menu = new CopperGolemMenu(CopperGolemMenuRegistration.TYPE, -1,
                detachedInventory, new CopperGolemMenuOpenData(golemId));
        CopperGolemMenuScreen screen = new CopperGolemMenuScreen(menu, detachedInventory,
                snapshot.title(), true, context.stopObserving());
        screen.acceptObserverAreaJobStatus(readAreaJobStatus(snapshot.metadata(), golemId));
        return new Handle(screen, menu, snapshot);
    }

    private final class Handle implements ObserverScreenHandle {
        private final CopperGolemMenuScreen screen;
        private final CopperGolemMenu menu;
        private long sequence = -1;
        private long cursorSequence = -1;

        private Handle(CopperGolemMenuScreen screen, CopperGolemMenu menu, ObserverScreenSnapshot initial) {
            this.screen = screen;
            this.menu = menu;
            applySnapshot(initial);
        }

        @Override public Screen screen() { return screen; }

        @Override public void applySnapshot(ObserverScreenSnapshot snapshot) {
            if (!AutomataObserverScreenProvider.this.supports(snapshot)
                    || snapshot.sequence() <= sequence) return;
            // Older protocol 2 producers omitted this optional, zero-based display page.
            int page = Integer.parseInt(snapshot.metadata().getOrDefault("gathering_storage_page", "0"));
            var items = new ArrayList<ItemStack>(menu.slots.size());
            var remoteSlots = snapshot.slots();
            for (int i = 0; i < menu.slots.size(); i++) {
                items.add(i < remoteSlots.size() ? remoteSlots.get(i).copy() : ItemStack.EMPTY);
            }
            menu.initializeContents((int) Math.min(Integer.MAX_VALUE, snapshot.sequence()), items, menu.getCarried());
            CopperWrenchBindingsPayload owner = applyAreaFeedback(
                    decode(snapshot.ownerPayload()), snapshot.metadata());
            menu.setGatheringStoragePage(page);
            screen.acceptObserverSnapshot(owner);
            screen.acceptObserverAreaJobStatus(readAreaJobStatus(snapshot.metadata(), owner.golemId()));
            int[] data = snapshot.data();
            for (int i = 0; i < data.length; i++) menu.setData(i, data[i]);
            sequence = snapshot.sequence();
        }

        @Override public void applyCursor(ObserverRemoteCursor cursor) {
            if (cursor.sequence() <= cursorSequence) return;
            cursorSequence = cursor.sequence();
            menu.setCarried(cursor.carriedStack());
        }
    }

    private static byte[] encode(CopperWrenchBindingsPayload value) {
        var raw = Unpooled.buffer();
        FriendlyByteBuf buffer = new FriendlyByteBuf(raw);
        try {
            CopperWrenchBindingsPayload.OBSERVER_PROTOCOL_V2_CODEC.encode(buffer, value);
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.getBytes(buffer.readerIndex(), bytes);
            return bytes;
        } finally { buffer.release(); }
    }

    private static CopperWrenchBindingsPayload decode(byte[] bytes) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            CopperWrenchBindingsPayload result = CopperWrenchBindingsPayload.OBSERVER_PROTOCOL_V2_CODEC.decode(buffer);
            if (buffer.readableBytes() != 0) throw new IllegalArgumentException("Trailing Automata Observer bytes");
            return result;
        } finally { buffer.release(); }
    }

    private static CopperWrenchBindingsPayload applyAreaFeedback(
            CopperWrenchBindingsPayload source, Map<String, String> metadata) {
        try {
            int carried = Integer.parseInt(metadata.getOrDefault("gathering_carried_count", "0"));
            int capacity = Integer.parseInt(metadata.getOrDefault("gathering_capacity", "16"));
            boolean selectionValid = Boolean.parseBoolean(
                    metadata.getOrDefault("hammer_area_selection_valid", "false"));
            return new CopperWrenchBindingsPayload(source.golemId(), source.revision(), source.running(),
                    source.mode(), source.activity(), source.fuelItemId(), source.fuelCount(), source.fuelTicks(),
                    source.infiniteFuel(), source.gatheringToolItemId(), source.gatheringToolCount(),
                    source.gatheringToolDamage(), source.gatheringToolMaxDamage(), source.gatheringStorageItemId(),
                    source.gatheringStorageCount(), source.llmApiUrl(), source.llmApiKey(), source.llmModel(),
                    source.llmActiveCount(), source.sourceContainer(), source.gatheringArea(),
                    source.gatheringManualTargets(), source.gatheringLlmEnabled(), source.gatheringLlmPrompt(),
                    source.gatheringLlmCachedBlockIds(), source.gatheringLlmCachedTags(),
                    source.gatheringLlmAllowedBlockIds(), source.gatheringLlmDeniedBlockIds(),
                    source.gatheringLlmAllowedTags(), source.gatheringLlmDeniedTags(), source.bindings(),
                    source.gatheringStrategy(), source.hammerAreaAvailable(), carried, capacity, selectionValid);
        } catch (IllegalArgumentException malformed) {
            return source;
        }
    }

    private static java.util.Optional<dev.totem.automata.network.CopperGolemAreaJobStatusPayload> readAreaJobStatus(
            Map<String, String> metadata, UUID golemId) {
        if (!Boolean.parseBoolean(metadata.getOrDefault("area_job_active", "false"))) return java.util.Optional.empty();
        try {
            return java.util.Optional.of(new dev.totem.automata.network.CopperGolemAreaJobStatusPayload(
                    golemId, Long.parseLong(metadata.getOrDefault("area_job_sequence", "0")), true,
                    metadata.getOrDefault("area_job_phase", ""),
                    Long.parseLong(metadata.getOrDefault("area_job_scanned", "0")),
                    Long.parseLong(metadata.getOrDefault("area_job_total", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_candidates", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_validated", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_selected", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_admitted", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_completed", "0")),
                    metadata.getOrDefault("area_job_dimension", ""),
                    Integer.parseInt(metadata.getOrDefault("area_job_x", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_y", "0")),
                    Integer.parseInt(metadata.getOrDefault("area_job_z", "0"))));
        } catch (IllegalArgumentException malformed) {
            return java.util.Optional.empty();
        }
    }

    /** Security boundary: no credential, endpoint, model or editable prompt leaves the target. */
    private static CopperWrenchBindingsPayload redact(CopperWrenchBindingsPayload s) {
        var bindings = s.bindings().stream().map(b -> new CopperWrenchBindingsPayload.BindingEntry(
                b.dimension(), b.x(), b.y(), b.z(), b.blockId(), b.itemId(), b.loaded(), b.available(),
                b.llmEnabled(), "", b.llmCachedItemIds(), b.llmCachedTags(), b.llmAllowedItemIds(),
                b.llmDeniedItemIds(), b.llmAllowedTags(), b.llmDeniedTags())).toList();
        CopperWrenchBindingsPayload.BindingEntry source = s.sourceContainer();
        if (source != null) source = new CopperWrenchBindingsPayload.BindingEntry(
                source.dimension(), source.x(), source.y(), source.z(), source.blockId(), source.itemId(),
                source.loaded(), source.available(), source.llmEnabled(), "", source.llmCachedItemIds(),
                source.llmCachedTags(), source.llmAllowedItemIds(), source.llmDeniedItemIds(),
                source.llmAllowedTags(), source.llmDeniedTags());
        return new CopperWrenchBindingsPayload(s.golemId(), s.revision(), s.running(), s.mode(), s.activity(),
                s.fuelItemId(), s.fuelCount(), s.fuelTicks(), s.infiniteFuel(), s.gatheringToolItemId(),
                s.gatheringToolCount(), s.gatheringToolDamage(), s.gatheringToolMaxDamage(),
                s.gatheringStorageItemId(), s.gatheringStorageCount(), "", "", "", s.llmActiveCount(),
                source, s.gatheringArea(), s.gatheringManualTargets(), s.gatheringLlmEnabled(), "",
                s.gatheringLlmCachedBlockIds(), s.gatheringLlmCachedTags(), s.gatheringLlmAllowedBlockIds(),
                s.gatheringLlmDeniedBlockIds(), s.gatheringLlmAllowedTags(), s.gatheringLlmDeniedTags(), bindings,
                s.gatheringStrategy(), s.hammerAreaAvailable(), s.gatheringCarriedCount(),
                s.gatheringCapacity(), s.hammerAreaSelectionValid());
    }
}
