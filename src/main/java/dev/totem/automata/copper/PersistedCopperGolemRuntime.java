package dev.totem.automata.copper;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.golem.CopperGolem;

/**
 * Complete external server tick seam for Copper Golem persisted state.
 *
 * <p>Normal sorting transport remains supplied by the matching external
 * mixin, while this runtime owns discovery, pruning, blocked sorting, and the
 * entire gathering path. It becomes live only through the atomic cutover
 * composition.</p>
 */
public final class PersistedCopperGolemRuntime implements CopperGolemBehavior {
    private static final String SORTING_BLOCKED = "totem_automata_sorting_blocked";

    private final GolemAreaJobManager areaJobs;
    private final SortingOperations sorting = new PersistedSortingOperations(new DefaultItemMetadata());
    private final PersistedGatheringBehavior gathering;

    public PersistedCopperGolemRuntime() {
        this(new GolemAreaJobManager());
    }

    public PersistedCopperGolemRuntime(GolemAreaJobManager areaJobs) {
        this.areaJobs = areaJobs;
        this.gathering = new PersistedGatheringBehavior(new DefaultGatheringWorldOperations(areaJobs));
    }

    @Override
    public boolean shouldTrack(CopperGolem golem) {
        if (golem.isRemoved() || !golem.isAlive()) {
            return false;
        }
        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        return CopperGolemData.mode(tag) == CopperGolemMode.GATHERING
                || tag.getBooleanOr(SORTING_BLOCKED, false)
                || !SortingBindingService.getBindings(tag).isEmpty()
                || SortingBindingService.getSourceContainer(tag).isPresent();
    }

    @Override
    public boolean needsScanBudget(CopperGolem golem) {
        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        return CopperGolemData.mode(tag) == CopperGolemMode.GATHERING
                && tag.getBooleanOr(CopperGolemData.TAG_TRANSPORT_ENABLED, false)
                && (areaJobs.hasJob(golem.getUUID()) || GatheringRuntimeState.target(tag).isEmpty());
    }

    @Override
    public Scheduling scheduling(ServerLevel level, CopperGolem golem) {
        if (golem.isRemoved() || !golem.isAlive()) return new Scheduling(false, false);
        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        CopperGolemMode mode = CopperGolemData.mode(tag);
        boolean shouldTick = mode == CopperGolemMode.GATHERING
                || tag.getBooleanOr(SORTING_BLOCKED, false)
                || !SortingBindingService.getBindings(tag).isEmpty()
                || SortingBindingService.getSourceContainer(tag).isPresent();
        if (!shouldTick || mode != CopperGolemMode.GATHERING
                || !tag.getBooleanOr(CopperGolemData.TAG_TRANSPORT_ENABLED, false)) {
            return new Scheduling(shouldTick, false);
        }
        boolean areaJob = areaJobs.hasJob(golem.getUUID());
        boolean ordinarySearch = GatheringRuntimeState.target(tag).isEmpty();
        if (!areaJob && !ordinarySearch) return new Scheduling(shouldTick, false);
        boolean ordinaryWaiting = ordinarySearch && CopperGolemData.activity(tag) == CopperGolemActivity.BLOCKED_NO_VALID_TARGET
                && level.getGameTime() < GatheringRuntimeState.retryTick(tag);
        boolean prerequisites = GatheringConfiguration.scanBounds(tag, level.dimension()).isPresent()
                && GatheringHomeResolver.resolve(tag, level).isPresent()
                && CopperGolemFuelService.hasFuelAvailable(tag, level)
                && !CopperGolemData.readItemStack(tag, "totem_automata_gathering_tool_stack", level.registryAccess()).isEmpty()
                && GatheringTargetPolicy.hasRules(
                        GatheringConfiguration.manualTargets(tag),
                        GatheringLlmState.read(tag),
                        GolemLlmState.read(tag)
                );
        if (prerequisites) {
            var storage = GatheringStorage.read(tag, level.registryAccess());
            CopperGolemActivity activity = CopperGolemData.activity(tag);
            GatheringTickPlan.Action action = GatheringTickPlan.decide(
                    true,
                    true,
                    GatheringStorage.full(storage),
                    activity
            );
            prerequisites = storage.isEmpty() || action != GatheringTickPlan.Action.DEPOSIT;
        }
        boolean ordinaryReady = prerequisites && ordinarySearch && !ordinaryWaiting;
        boolean areaReady = prerequisites && areaJob;
        return new Scheduling(true, ordinaryReady || areaReady, ordinaryReady, areaReady);
    }

    @Override
    public void tick(MinecraftServer server, ServerLevel level, CopperGolem golem, boolean shouldPruneBindings) {
        tick(server, level, golem, shouldPruneBindings, GatheringScanCursor.DEFAULT_BUDGET);
    }

    @Override
    public void tick(MinecraftServer server, ServerLevel level, CopperGolem golem,
                     boolean shouldPruneBindings, int scanBudget) {
        tickScheduled(server, level, golem, shouldPruneBindings, scanBudget);
    }

    @Override
    public TickResult tickScheduled(MinecraftServer server, ServerLevel level, CopperGolem golem,
                                    boolean shouldPruneBindings, int scanBudget) {
        return tickScheduled(server, level, golem, shouldPruneBindings, scanBudget, scanBudget > 0);
    }

    @Override
    public TickResult tickScheduled(MinecraftServer server, ServerLevel level, CopperGolem golem,
                                    boolean shouldPruneBindings, int scanBudget,
                                    boolean costlyValidationCredit) {
        return tickScheduled(server, level, golem, shouldPruneBindings, scanBudget,
                costlyValidationCredit, false);
    }

    @Override
    public TickResult tickScheduled(MinecraftServer server, ServerLevel level, CopperGolem golem,
                                    boolean shouldPruneBindings, int scanBudget,
                                    boolean costlyValidationCredit, boolean extraTargetCommitCredit) {
        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        int areaScanBudget = areaJobs.hasJob(golem.getUUID())
                ? (GatheringRuntimeState.target(tag).isEmpty() ? scanBudget / 2 : scanBudget) : 0;
        return tickScheduled(server, level, golem, shouldPruneBindings,
                scanBudget - areaScanBudget, areaScanBudget,
                costlyValidationCredit, extraTargetCommitCredit);
    }

    @Override
    public TickResult tickScheduled(MinecraftServer server, ServerLevel level, CopperGolem golem,
                                    boolean shouldPruneBindings, int ordinaryScanBudget, int areaScanBudget,
                                    boolean costlyValidationCredit, boolean extraTargetCommitCredit) {
        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        if (CopperGolemData.migrate(tag)) {
            CopperGolemData.writeEntityTag(golem, tag);
        }
        if (shouldPruneBindings) {
            CopperGolemBindingPruner.prune(golem, server);
            tag = CopperGolemData.readEntityTag(golem);
        }

        CopperGolemMode mode = CopperGolemData.mode(tag);
        if (mode == CopperGolemMode.SORTING
                && tag.getBooleanOr(CopperGolemData.TAG_TRANSPORT_ENABLED, false)
                && tag.getBooleanOr(SORTING_BLOCKED, false)) {
            SortingModeController.tickBlocked(golem, level, sorting);
            return TickResult.NONE;
        }
        if (mode != CopperGolemMode.GATHERING) {
            return TickResult.NONE;
        }
        if (GatheringRuntimeState.isAreaJobTarget(tag) && !areaJobs.hasJob(golem.getUUID())) {
            GatheringRuntimeState.clearTarget(tag);
            GatheringBreakProgress.clear(tag);
            CopperGolemData.writeEntityTag(golem, tag);
            golem.getNavigation().stop();
            return TickResult.NONE;
        }
        if (tag.getBooleanOr(CopperGolemData.TAG_TRANSPORT_ENABLED, false)) {
            int areaInspected = 0;
            long gameTime = level.getGameTime();
            if (areaJobs.hasJob(golem.getUUID())
                    && !areaJobs.discoveryIdentityMatches(golem, level)) {
                areaJobs.cancel(golem.getUUID());
            }
            if (GatheringRuntimeState.isAreaJobTarget(tag) && !areaJobs.hasJob(golem.getUUID())) {
                GatheringRuntimeState.clearTarget(tag);
                GatheringBreakProgress.clear(tag);
                CopperGolemData.writeEntityTag(golem, tag);
                golem.getNavigation().stop();
                return TickResult.NONE;
            }
            areaJobs.grantExtraCommitCredit(golem.getUUID(), gameTime, extraTargetCommitCredit);
            if (areaJobs.hasJob(golem.getUUID()) && areaScanBudget > 0) {
                areaInspected = gathering.scanAreaJob(golem, level, tag, areaScanBudget);
            }
            if (costlyValidationCredit && areaJobs.hasPendingValidation(golem.getUUID())
                    && !areaJobs.validationConsumed(golem.getUUID(), gameTime)) {
                var candidate = areaJobs.nextValidationCandidate(golem.getUUID());
                if (candidate.isPresent() && !level.hasChunkAt(candidate.get())) {
                    areaJobs.cancel(golem.getUUID());
                } else {
                    CompoundTag validationTag = tag;
                    areaJobs.validateOne(
                            golem.getUUID(), gameTime,
                            pos -> gathering.isValidAreaCandidate(golem, level, validationTag, pos),
                            pos -> gathering.isAreaEfficiencyPriority(level, pos)
                    );
                }
            }
            areaJobs.sortOne(golem.getUUID(), gameTime,
                    GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
            if (areaJobs.sortComplete(golem.getUUID())
                    && !areaJobs.hasPendingValidation(golem.getUUID())) {
                int carriedCount = GatheringStorage.totalCount(GatheringStorage.read(tag, level.registryAccess()));
                areaJobs.beginDropPlanning(golem.getUUID(), carriedCount,
                        AutomataServerConfig.maxCarriedItemCount());
                if (costlyValidationCredit && areaJobs.hasPendingDropPlanning(golem.getUUID())
                        && !areaJobs.validationConsumed(golem.getUUID(), gameTime)) {
                    CompoundTag planningTag = tag;
                    areaJobs.planOneDrops(golem.getUUID(), gameTime, pos ->
                            gathering.resolveAreaCandidateDrops(golem, level, planningTag, pos));
                }
            }
            if (areaJobs.dropPlanningComplete(golem.getUUID())
                    && GatheringRuntimeState.target(tag).isEmpty()) {
                var submitted = areaJobs.submitNextTarget(golem.getUUID(), gameTime);
                if (submitted.isPresent()) {
                    GatheringRuntimeState.assignAreaJobTarget(tag, submitted.orElseThrow().position());
                    CopperGolemData.writeEntityTag(golem, tag);
                } else if (!areaJobs.hasUnsubmittedTargets(golem.getUUID())) {
                    areaJobs.cancel(golem.getUUID());
                }
            }
            TickResult gatheringResult = gathering.tickScheduled(
                    server, level, golem, false,
                    areaJobs.hasJob(golem.getUUID()) ? 0 : ordinaryScanBudget,
                    costlyValidationCredit && !areaJobs.validationConsumed(golem.getUUID(), gameTime));
            return new TickResult(areaInspected + gatheringResult.scanPositionsInspected());
        } else {
            if (CopperGolemData.activity(tag) != CopperGolemActivity.STOPPED) {
                gathering.stop(golem, tag);
            }
            return TickResult.NONE;
        }
    }
}
