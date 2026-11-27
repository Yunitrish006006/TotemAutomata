package dev.totem.automata.copper;

import dev.totem.automata.menu.CopperGolemMenu;
import dev.totem.automata.network.CopperGolemAreaJobStatusPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.golem.CopperGolem;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Publishes bounded progress only to current, authorized menu viewers and only when it changes. */
final class CopperGolemAreaJobStatusPublisher {
    private static final int UPDATE_INTERVAL_TICKS = 5;
    private final Map<ViewerKey, PublishedState> lastPublished = new HashMap<>();
    private long sequence;

    void tick(MinecraftServer server, GolemAreaJobManager jobs) {
        if (server.getTickCount() % UPDATE_INTERVAL_TICKS != 0) return;
        Set<ViewerKey> viewers = new HashSet<>();
        Set<UUID> completedPublished = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.containerMenu instanceof CopperGolemMenu menu) || !menu.stillValid(player)) continue;
            UUID golemId = menu.golemId();
            ViewerKey key = new ViewerKey(player.getUUID(), golemId, menu.containerId);
            viewers.add(key);
            if (!ServerPlayNetworking.canSend(player, CopperGolemAreaJobStatusPayload.TYPE)) continue;
            GolemAreaJobManager.JobProgress progress = jobs.progress(golemId).orElse(null);
            if (progress == null) {
                PublishedState previous = lastPublished.get(key);
                if (previous != null && previous.active()) send(player, key, PublishedState.IDLE);
                continue;
            }
            GolemAreaJobManager.Job job = jobs.job(golemId).orElse(null);
            if (job == null && !"completed".equals(progress.phase())) continue;
            var target = progress.currentTarget().orElse(null);
            PublishedState state = new PublishedState(true, progress.phase(), progress.scannedPositions(),
                    progress.selectionPositions(), progress.candidateCount(), progress.validatedCandidateCount(),
                    progress.selectedCandidateCount(), progress.admittedTargetCount(), progress.completedTargetCount(),
                    target == null || job == null ? "" : job.dimension().identifier().toString(),
                    target == null ? 0 : target.getX(), target == null ? 0 : target.getY(), target == null ? 0 : target.getZ());
            if (!state.equals(lastPublished.get(key))) {
                send(player, key, state);
                if ("completed".equals(progress.phase())) completedPublished.add(golemId);
            }
        }
        lastPublished.keySet().removeIf(key -> !viewers.contains(key));
        completedPublished.forEach(jobs::clearCompletedProgress);
    }

    private void send(ServerPlayer player, ViewerKey key, PublishedState state) {
        long nextSequence = sequence == Long.MAX_VALUE ? Long.MAX_VALUE : ++sequence;
        ServerPlayNetworking.send(player, new CopperGolemAreaJobStatusPayload(key.golemId(), nextSequence,
                state.active(), state.phase(), state.scannedPositions(), state.selectionPositions(),
                state.candidateCount(), state.validatedCandidateCount(), state.selectedCandidateCount(),
                state.admittedTargetCount(), state.completedTargetCount(), state.targetDimension(),
                state.targetX(), state.targetY(), state.targetZ()));
        lastPublished.put(key, state);
    }

    void clear() {
        lastPublished.clear();
        sequence = 0;
    }

    private record ViewerKey(UUID playerId, UUID golemId, int menuSessionId) { }
    private record PublishedState(boolean active, String phase, long scannedPositions, long selectionPositions,
                                  int candidateCount, int validatedCandidateCount, int selectedCandidateCount,
                                  int admittedTargetCount, int completedTargetCount, String targetDimension,
                                  int targetX, int targetY, int targetZ) {
        private static final PublishedState IDLE = new PublishedState(false, "idle", 0, 0, 0, 0, 0, 0, 0, "", 0, 0, 0);
    }
}
