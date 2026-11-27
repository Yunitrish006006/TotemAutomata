package dev.totem.automata.copper;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.golem.CopperGolem;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Discovers, tracks and ticks managed Copper Golems without assuming handler internals. */
public final class CopperGolemController {
    private static final int PRUNE_BINDINGS_INTERVAL_TICKS = 20;

    private final GolemAreaJobManager areaJobs;
    private final CopperGolemAreaJobStatusPublisher areaStatusPublisher = new CopperGolemAreaJobStatusPublisher();
    private final Map<UUID, ResourceKey<Level>> tracked = new ConcurrentHashMap<>();
    private final Map<UUID, CopperGolem> trackedEntities = new ConcurrentHashMap<>();
    private int pruneBindingsTicker;
    private int ordinaryScanRotationIndex;
    private int areaScanRotationIndex;
    private int sharedScanRotationIndex;
    private int validationRotationIndex;
    private int commitRotationIndex;
    private Diagnostics diagnostics = Diagnostics.EMPTY;

    public CopperGolemController() {
        this(new GolemAreaJobManager());
    }

    public CopperGolemController(GolemAreaJobManager areaJobs) {
        this.areaJobs = areaJobs;
    }

    public void tick(MinecraftServer server, CopperGolemBehavior behavior) {
        boolean shouldPruneBindings = ++pruneBindingsTicker >= PRUNE_BINDINGS_INTERVAL_TICKS;
        if (shouldPruneBindings) pruneBindingsTicker = 0;
        tickTracked(server, behavior, shouldPruneBindings);
    }

    public void track(CopperGolem golem) {
        if (!golem.level().isClientSide() && !golem.isRemoved()) {
            tracked.put(golem.getUUID(), golem.level().dimension());
            trackedEntities.put(golem.getUUID(), golem);
        }
    }

    public void untrack(CopperGolem golem) {
        tracked.remove(golem.getUUID());
        trackedEntities.remove(golem.getUUID());
        GatheringNavigation.forget(golem.getUUID());
        areaJobs.cancel(golem.getUUID());
    }

    public void clear() {
        tracked.clear();
        trackedEntities.clear();
        areaJobs.clear();
        areaStatusPublisher.clear();
        ordinaryScanRotationIndex = 0;
        areaScanRotationIndex = 0;
        sharedScanRotationIndex = 0;
        validationRotationIndex = 0;
        commitRotationIndex = 0;
        diagnostics = Diagnostics.EMPTY;
        GatheringNavigation.clearTransientState();
    }

    private void tickTracked(MinecraftServer server, CopperGolemBehavior behavior, boolean shouldPruneBindings) {
        List<LoadedGolem> loaded = new ArrayList<>();
        for (Map.Entry<UUID, ResourceKey<Level>> entry : tracked.entrySet()) {
            ServerLevel level = server.getLevel(entry.getValue());
            if (level == null) {
                tracked.remove(entry.getKey());
                trackedEntities.remove(entry.getKey());
                GatheringNavigation.forget(entry.getKey());
                continue;
            }
            var entity = level.getEntity(entry.getKey());
            // Entity insertion can lag one server tick behind the lifecycle event
            // that registered the golem. Keep the UUID until the level can resolve
            // it; removing it here loses a live golem during pressure bursts.
            if (entity == null) {
                CopperGolem known = trackedEntities.get(entry.getKey());
                if (known != null && (known.isRemoved() || !known.isAlive())) {
                    tracked.remove(entry.getKey());
                    trackedEntities.remove(entry.getKey());
                    GatheringNavigation.forget(entry.getKey());
                }
                continue;
            }
            if (!(entity instanceof CopperGolem golem) || golem.isRemoved() || !golem.isAlive()) {
                tracked.remove(entry.getKey());
                trackedEntities.remove(entry.getKey());
                GatheringNavigation.forget(entry.getKey());
                continue;
            }
            loaded.add(new LoadedGolem(level, golem, behavior.scheduling(level, golem)));
        }
        loaded.sort(Comparator.comparing(value -> value.golem().getUUID()));

        List<UUID> ordinarySearchers = loaded.stream()
                .filter(value -> value.scheduling().shouldTick() && value.scheduling().needsOrdinaryScanBudget())
                .map(value -> value.golem().getUUID())
                .toList();
        List<UUID> areaSearchers = loaded.stream()
                .filter(value -> value.scheduling().shouldTick() && value.scheduling().needsAreaScanBudget())
                .map(value -> value.golem().getUUID())
                .toList();
        CopperGolemScanBudget.SharedAllocation scanAllocation = CopperGolemScanBudget.allocateShared(
                ordinarySearchers, areaSearchers, ordinaryScanRotationIndex,
                areaScanRotationIndex, sharedScanRotationIndex);
        ordinaryScanRotationIndex = scanAllocation.nextOrdinaryStartIndex();
        areaScanRotationIndex = scanAllocation.nextAreaStartIndex();
        sharedScanRotationIndex = scanAllocation.nextSharedStartIndex();
        List<UUID> searchers = loaded.stream()
                .filter(value -> value.scheduling().shouldTick() && value.scheduling().needsScanBudget())
                .map(value -> value.golem().getUUID())
                .toList();
        List<UUID> areaJobsReady = loaded.stream()
                .filter(value -> value.scheduling().shouldTick()
                        && value.scheduling().needsAreaScanBudget()
                        && areaJobs.hasJob(value.golem().getUUID()))
                .map(value -> value.golem().getUUID())
                .toList();
        CopperGolemScanBudget.Allocation validationAllocation = CopperGolemScanBudget.allocate(
                searchers, validationRotationIndex, 1,
                GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK);
        validationRotationIndex = validationAllocation.nextStartIndex();
        CopperGolemScanBudget.Allocation commitAllocation = CopperGolemScanBudget.allocate(
                areaJobsReady, commitRotationIndex, 1,
                GolemAreaJobManager.MAX_EXTRA_TARGET_COMMITS_PER_SERVER_TICK);
        commitRotationIndex = commitAllocation.nextStartIndex();

        int ticked = 0;
        int inspected = 0;
        for (LoadedGolem value : loaded) {
            if (!value.scheduling().shouldTick()) {
                continue;
            }
            inspected += behavior.tickScheduled(
                    server,
                    value.level(),
                    value.golem(),
                    shouldPruneBindings,
                    scanAllocation.ordinaryGrant(value.golem().getUUID()),
                    scanAllocation.areaGrant(value.golem().getUUID()),
                    validationAllocation.grant(value.golem().getUUID()) > 0,
                    commitAllocation.grant(value.golem().getUUID()) > 0
            ).scanPositionsInspected();
            ticked++;
        }
        long gameTime = loaded.stream().mapToLong(value -> value.level().getGameTime()).max().orElse(0L);
        GolemAreaJobManager.JobDiagnostics jobDiagnostics = areaJobs.diagnostics(gameTime);
        int ordinaryCredits = scanAllocation.ordinaryGrants().values().stream().mapToInt(Integer::intValue).sum();
        int areaCredits = scanAllocation.areaGrants().values().stream().mapToInt(Integer::intValue).sum();
        diagnostics = new Diagnostics(
                tracked.size(), ticked, searchers.size(), inspected,
                jobDiagnostics.activeJobs(), jobDiagnostics.oldestJobAgeTicks(),
                ordinaryCredits, areaCredits, validationAllocation.totalGranted(), commitAllocation.totalGranted(),
                scanAllocation.totalGranted() >= CopperGolemScanBudget.SERVER_LIMIT,
                validationAllocation.totalGranted() >= GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK,
                commitAllocation.totalGranted() >= GolemAreaJobManager.MAX_EXTRA_TARGET_COMMITS_PER_SERVER_TICK,
                jobDiagnostics.cancelledJobs(), jobDiagnostics.committedTargets());
        areaStatusPublisher.tick(server, areaJobs);
    }

    public Diagnostics diagnostics() {
        return diagnostics;
    }

    boolean isTracked(UUID golemId) {
        return tracked.containsKey(golemId);
    }

    private record LoadedGolem(ServerLevel level, CopperGolem golem, CopperGolemBehavior.Scheduling scheduling) {
    }

    public record Diagnostics(int tracked, int ticked, int searchers, int scanPositionsInspected,
                              int activeAreaJobs, long oldestAreaJobAgeTicks,
                              int ordinaryScanCreditsGranted, int areaScanCreditsGranted,
                              int costlyValidationCreditsGranted, int extraCommitCreditsGranted,
                              boolean scanBudgetExhausted, boolean validationBudgetExhausted,
                              boolean commitBudgetExhausted,
                              long cancelledAreaJobs, long committedAreaTargets) {
        private static final Diagnostics EMPTY = new Diagnostics(
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, false, false, 0, 0);
    }
}
