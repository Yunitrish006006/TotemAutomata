package dev.totem.automata.copper;

import dev.totem.automata.excavation.HammerAreaSelection;
import dev.totem.automata.excavation.TotemExcavationHammerAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.golem.CopperGolem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Function;

/** Owns ephemeral, Golem-keyed area jobs; job data is never persisted to entity NBT. */
public final class GolemAreaJobManager {
    public static final long MAX_SELECTION_VOLUME = 262_144L;
    public static final int MAX_RETAINED_CANDIDATES = 4_096;
    public static final int MAX_ACTIVE_JOBS = 32;
    public static final int MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK = 16;
    public static final int MAX_EXTRA_TARGET_COMMITS_PER_SERVER_TICK = 8;
    /** 32 active jobs × 64 comparisons gives a hard 2,048-comparison server-tick ceiling. */
    public static final int SORT_COMPARISONS_PER_JOB_PER_TICK = 64;
    private static final String TOOL = "totem_automata_gathering_tool_stack";

    private final Map<UUID, Job> jobs = new HashMap<>();
    private final Map<UUID, ScanProgress> scans = new HashMap<>();
    private final LinkedHashMap<UUID, JobProgress> completedProgress = new LinkedHashMap<>();
    private long cancelledJobs;
    private long committedTargets;

    /** Starts a job only for a committed trigger break that leaves a usable selected hammer. */
    public boolean observeTriggerResult(
            CopperGolem golem,
            ServerLevel level,
            BlockPos triggerPosition,
            GatheringBlockBreaker.Result result
    ) {
        if (result != GatheringBlockBreaker.Result.BROKEN) {
            return false;
        }
        if (jobs.containsKey(golem.getUUID()) || jobs.size() >= MAX_ACTIVE_JOBS) return false;

        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        if (CopperGolemData.mode(tag) != CopperGolemMode.GATHERING
                || CopperGolemData.gatheringStrategy(tag) != GatheringStrategy.HAMMER_AREA) {
            return false;
        }

        ItemStack tool = CopperGolemData.readItemStack(tag, TOOL, level.registryAccess());
        Optional<HammerAreaSelection> selection = TotemExcavationHammerAdapter.areaSelection(tool, level);
        if (selection.isEmpty()) {
            return false;
        }
        HammerAreaSelection area = selection.orElseThrow();
        GatheringScanCursor.Bounds areaBounds = bounds(area);
        if (areaBounds.volume() > MAX_SELECTION_VOLUME || !areaBounds.contains(triggerPosition)) {
            return false;
        }

        Job job = new Job(
                golem.getUUID(),
                level.dimension(),
                triggerPosition,
                golem.blockPosition(),
                area,
                tool,
                TargetRuleIdentity.capture(tag),
                level.getGameTime()
        );
        jobs.put(golem.getUUID(), job);
        completedProgress.remove(golem.getUUID());
        scans.put(golem.getUUID(), new ScanProgress(areaBounds.volume()));
        return true;
    }

    /** Advances discovery by at most the scheduler grant; never requests an unloaded chunk. */
    public int scan(
            UUID golemId,
            ServerLevel level,
            int budget,
            GatheringScanCursor.Bounds gatheringBounds,
            Predicate<BlockPos> cheapCandidate
    ) {
        Job job = jobs.get(golemId);
        ScanProgress scan = scans.get(golemId);
        if (job == null || scan == null || budget <= 0) return 0;
        if (!job.dimension().equals(level.dimension())) {
            cancel(golemId);
            return 0;
        }

        GatheringScanCursor.Bounds selectedBounds = bounds(job.selection());
        int inspected = 0;
        while (scan.cursor < scan.volume && inspected < budget) {
            BlockPos pos = selectedBounds.topDownPositionAt(scan.cursor++);
            inspected++;
            if (!level.hasChunkAt(pos)) {
                cancel(golemId);
                break;
            }
            if (gatheringBounds.contains(pos) && cheapCandidate.test(pos)) {
                if (scan.candidates.size() >= MAX_RETAINED_CANDIDATES) {
                    cancel(golemId);
                    break;
                }
                scan.candidates.add(pos.immutable());
            }
        }
        if (scan.cursor >= scan.volume) scan.complete = true;
        return inspected;
    }

    public boolean hasJob(UUID golemId) {
        return jobs.containsKey(golemId);
    }

    /** Bounded, server-authoritative progress for the one transient job owned by this Golem. */
    public Optional<JobProgress> progress(UUID golemId) {
        Job job = jobs.get(golemId);
        ScanProgress progress = scans.get(golemId);
        if (job == null || progress == null) return Optional.ofNullable(completedProgress.get(golemId));
        String phase = !progress.complete ? "scanning"
                : progress.validationCursor < progress.candidates.size() ? "validating"
                : !progress.sorter.complete() ? "sorting"
                : progress.dropPlanner == null || !progress.dropPlanner.complete() ? "planning_drops"
                : progress.inFlightTarget != null ? "executing" : "ready";
        int selectedCandidates = progress.sorter.complete()
                ? targetCount(progress.sorter.size(), job.selection().completionFraction()) : 0;
        int admittedTargets = progress.completedTargets
                + (progress.dropPlanner == null ? 0 : Math.max(0,
                progress.dropPlanner.admittedTargetCount() - progress.nextTargetIndex));
        return Optional.of(new JobProgress(phase, progress.cursor, progress.volume, progress.candidates.size(),
                progress.validationCursor, selectedCandidates, admittedTargets, progress.completedTargets,
                Optional.ofNullable(progress.inFlightTarget)));
    }

    public record JobProgress(String phase, long scannedPositions, long selectionPositions,
                              int candidateCount, int validatedCandidateCount, int selectedCandidateCount,
                              int admittedTargetCount, int completedTargetCount,
                              Optional<BlockPos> currentTarget) {
        public JobProgress {
            Objects.requireNonNull(phase, "phase");
            currentTarget = currentTarget.map(BlockPos::immutable);
        }

        @Override public Optional<BlockPos> currentTarget() {
            return currentTarget.map(BlockPos::immutable);
        }
    }

    /** Pending area work is discarded if its captured trigger inputs change. */
    public boolean discoveryIdentityMatches(CopperGolem golem, ServerLevel level) {
        Job job = jobs.get(golem.getUUID());
        ScanProgress progress = scans.get(golem.getUUID());
        if (job == null || progress == null) return false;
        if (!job.dimension().equals(level.dimension())) return false;
        CompoundTag tag = CopperGolemData.readEntityTag(golem);
        if (CopperGolemData.mode(tag) != CopperGolemMode.GATHERING
                || CopperGolemData.gatheringStrategy(tag) != GatheringStrategy.HAMMER_AREA
                || !TargetRuleIdentity.capture(tag).sameConfiguration(job.targetRules())) return false;
        ItemStack liveTool = CopperGolemData.readItemStack(tag, TOOL, level.registryAccess());
        Optional<HammerAreaSelection> liveSelection = TotemExcavationHammerAdapter.areaSelection(liveTool, level);
        return sameToolConfiguration(liveTool, job.toolSnapshot())
                && liveSelection.filter(selection -> selection.equals(job.selection())).isPresent();
    }

    private static boolean sameToolConfiguration(ItemStack left, ItemStack right) {
        ItemStack current = left.copy();
        ItemStack captured = right.copy();
        if (current.isDamageableItem()) current.setDamageValue(0);
        if (captured.isDamageableItem()) captured.setDamageValue(0);
        return ItemStack.isSameItemSameComponents(current, captured);
    }

    public boolean scanComplete(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.complete;
    }

    public List<BlockPos> candidates(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress == null ? List.of() : List.copyOf(progress.candidates);
    }

    public boolean hasPendingValidation(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.complete
                && progress.validationCursor < progress.candidates.size();
    }

    public Optional<BlockPos> nextValidationCandidate(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress == null || !progress.complete
                || progress.validationCursor >= progress.candidates.size()
                ? Optional.empty() : Optional.of(progress.candidates.get(progress.validationCursor));
    }

    public boolean validationConsumed(UUID golemId, long gameTime) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.lastValidationGameTime == gameTime;
    }

    /** Runs no more than one costly candidate check for a Golem during a server tick. */
    public CandidateValidation validateOne(
            UUID golemId,
            long gameTime,
            Predicate<BlockPos> expensiveValidation
    ) {
        return validateOne(golemId, gameTime, expensiveValidation, ignored -> false);
    }

    public CandidateValidation validateOne(
            UUID golemId,
            long gameTime,
            Predicate<BlockPos> expensiveValidation,
            Predicate<BlockPos> efficiencyPriority
    ) {
        ScanProgress progress = scans.get(golemId);
        if (progress == null || !progress.complete
                || progress.validationCursor >= progress.candidates.size()
                || progress.lastValidationGameTime == gameTime) {
            return CandidateValidation.NONE;
        }
        progress.lastValidationGameTime = gameTime;
        BlockPos candidate = progress.candidates.get(progress.validationCursor++);
        Optional<BlockPos> accepted = expensiveValidation.test(candidate)
                ? Optional.of(candidate.immutable()) : Optional.empty();
        Job job = jobs.get(golemId);
        accepted.ifPresent(pos -> progress.sorter.add(pos, efficiencyPriority.test(pos), job.triggerPosition()));
        return new CandidateValidation(true, accepted);
    }

    /** Advances deterministic candidate sorting by at most the granted comparison count. */
    public int sortOne(UUID golemId, long gameTime, int comparisonBudget) {
        ScanProgress progress = scans.get(golemId);
        Job job = jobs.get(golemId);
        if (progress == null || job == null || comparisonBudget <= 0 || !progress.complete
                || progress.validationCursor < progress.candidates.size()
                || progress.lastSortGameTime == gameTime) return 0;
        progress.lastSortGameTime = gameTime;
        return progress.sorter.advance(Math.min(comparisonBudget, SORT_COMPARISONS_PER_JOB_PER_TICK));
    }

    public boolean sortComplete(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.sorter.complete();
    }

    /** Returns the Excavation completion-fraction prefix, only after bounded sorting is complete. */
    public List<BlockPos> plannedTargets(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        Job job = jobs.get(golemId);
        if (progress == null || job == null || !progress.sorter.complete()) return List.of();
        List<BlockPos> sorted = progress.sorter.positions();
        int targetCount = targetCount(sorted.size(), job.selection().completionFraction());
        return sorted.subList(0, targetCount);
    }

    /** Starts or refreshes whole-drop admission after deterministic target ordering is complete. */
    public boolean beginDropPlanning(UUID golemId, int carriedItemCount, int capacity) {
        ScanProgress progress = scans.get(golemId);
        Job job = jobs.get(golemId);
        if (progress == null || job == null || !progress.sorter.complete()
                || progress.validationCursor < progress.candidates.size()) return false;
        if (progress.dropPlanner == null
                || progress.dropPlanner.initialCarriedCount() != carriedItemCount
                || progress.dropPlanner.capacity() != capacity) {
            if (progress.dropPlanner != null && progress.dropPlanner.complete()) {
                List<BoundedAreaDropPlanner.PlannedTarget> admitted = progress.dropPlanner.targets();
                List<BoundedAreaDropPlanner.PlannedTarget> remaining = admitted.subList(
                        Math.min(progress.nextTargetIndex, admitted.size()), admitted.size());
                progress.dropPlanner = BoundedAreaDropPlanner.rebase(remaining, carriedItemCount, capacity);
                progress.nextTargetIndex = 0;
            } else {
                List<BlockPos> sorted = progress.sorter.positions();
                int targetCount = targetCount(sorted.size(), job.selection().completionFraction());
                progress.dropPlanner = new BoundedAreaDropPlanner(
                        sorted.subList(0, targetCount), carriedItemCount, capacity);
            }
        }
        return true;
    }

    public boolean hasPendingDropPlanning(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.dropPlanner != null && !progress.dropPlanner.complete();
    }

    /** Resolves at most one candidate's exact drops, sharing the per-Golem expensive-work credit. */
    public boolean planOneDrops(UUID golemId, long gameTime,
                                Function<BlockPos, Optional<List<ItemStack>>> resolver) {
        ScanProgress progress = scans.get(golemId);
        if (progress == null || progress.dropPlanner == null
                || progress.lastValidationGameTime == gameTime) return false;
        progress.lastValidationGameTime = gameTime;
        return progress.dropPlanner.advance(resolver);
    }

    public boolean dropPlanningComplete(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.dropPlanner != null && progress.dropPlanner.complete();
    }

    public List<BoundedAreaDropPlanner.PlannedTarget> plannedDropTargets(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress == null || progress.dropPlanner == null || !progress.dropPlanner.complete()
                ? List.of() : progress.dropPlanner.targets();
    }

    /** Claims the single extra-target submission slot for this Golem and tick. */
    public boolean claimExtraTargetSubmission(UUID golemId, long gameTime) {
        ScanProgress progress = scans.get(golemId);
        Job job = jobs.get(golemId);
        if (progress == null || job == null || !progress.sorter.complete()
                || progress.dropPlanner == null || !progress.dropPlanner.complete()
                || targetCount(progress.sorter.size(), job.selection().completionFraction()) == 0
                || progress.lastSubmissionGameTime == gameTime) {
            return false;
        }
        progress.lastSubmissionGameTime = gameTime;
        return true;
    }

    /** Claims one planned target and marks it in-flight; only one may be active per Golem. */
    public Optional<BoundedAreaDropPlanner.PlannedTarget> submitNextTarget(UUID golemId, long gameTime) {
        ScanProgress progress = scans.get(golemId);
        if (progress == null || progress.inFlightTarget != null || progress.dropPlanner == null
                || !progress.dropPlanner.complete() || progress.nextTargetIndex >= progress.dropPlanner.targets().size()
                || !claimExtraTargetSubmission(golemId, gameTime)) return Optional.empty();
        BoundedAreaDropPlanner.PlannedTarget target = progress.dropPlanner.targets().get(progress.nextTargetIndex);
        progress.inFlightTarget = target.position();
        return Optional.of(target);
    }

    public boolean isInFlightTarget(UUID golemId, BlockPos position) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.inFlightTarget != null && progress.inFlightTarget.equals(position);
    }

    public boolean hasUnsubmittedTargets(UUID golemId) {
        ScanProgress progress = scans.get(golemId);
        return progress != null && progress.dropPlanner != null && progress.dropPlanner.complete()
                && progress.nextTargetIndex < progress.dropPlanner.targets().size();
    }

    /** Releases a successful or invalid in-flight target without retaining per-target history. */
    public boolean finishInFlightTarget(UUID golemId, BlockPos position) {
        return finishInFlightTarget(golemId, position, false);
    }

    public boolean finishInFlightTarget(UUID golemId, BlockPos position, boolean committed) {
        ScanProgress progress = scans.get(golemId);
        if (progress == null || progress.inFlightTarget == null || !progress.inFlightTarget.equals(position)) return false;
        progress.inFlightTarget = null;
        progress.nextTargetIndex++;
        if (committed) {
            committedTargets = incrementSaturated(committedTargets);
            progress.completedTargets = progress.completedTargets == Integer.MAX_VALUE
                    ? Integer.MAX_VALUE : progress.completedTargets + 1;
        }
        Job job = jobs.get(golemId);
        if (job != null && progress.dropPlanner != null
                && progress.nextTargetIndex >= progress.dropPlanner.targets().size()) removeCompleted(golemId);
        return true;
    }

    /** The controller grants at most eight round-robin commit credits per server tick. */
    public void grantExtraCommitCredit(UUID golemId, long gameTime, boolean granted) {
        ScanProgress progress = scans.get(golemId);
        if (progress == null) return;
        progress.commitCreditGameTime = granted ? gameTime : Long.MIN_VALUE;
    }

    public boolean claimExtraCommit(UUID golemId, BlockPos position, long gameTime) {
        ScanProgress progress = scans.get(golemId);
        if (progress == null || progress.inFlightTarget == null || !progress.inFlightTarget.equals(position)
                || progress.commitCreditGameTime != gameTime || progress.lastCommitGameTime == gameTime) return false;
        progress.lastCommitGameTime = gameTime;
        progress.commitCreditGameTime = Long.MIN_VALUE;
        return true;
    }

    private static int targetCount(int candidateCount, float completionFraction) {
        return Math.min(candidateCount, (int) Math.floor(candidateCount * completionFraction));
    }

    private static GatheringScanCursor.Bounds bounds(HammerAreaSelection selection) {
        BlockPos min = selection.minCorner();
        BlockPos max = selection.maxCorner();
        return new GatheringScanCursor.Bounds(
                min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ());
    }

    public Optional<Job> job(UUID golemId) {
        return Optional.ofNullable(jobs.get(golemId));
    }

    void clearCompletedProgress(UUID golemId) {
        completedProgress.remove(golemId);
    }

    /** Applies only the decisions available when this batch started; cache misses stay denied. */
    public boolean targetRuleAllows(UUID golemId, String blockId, List<String> blockTags) {
        Job job = jobs.get(golemId);
        return job != null && job.targetRules().allows(blockId, blockTags);
    }

    public List<Job> jobs() {
        return List.copyOf(jobs.values());
    }

    public void cancel(UUID golemId) {
        if (jobs.remove(golemId) != null) cancelledJobs = incrementSaturated(cancelledJobs);
        scans.remove(golemId);
        completedProgress.remove(golemId);
    }

    private void removeCompleted(UUID golemId) {
        Job job = jobs.remove(golemId);
        ScanProgress progress = scans.remove(golemId);
        if (job == null || progress == null) return;
        int selectedCandidates = targetCount(progress.sorter.size(), job.selection().completionFraction());
        int admittedTargets = progress.completedTargets
                + (progress.dropPlanner == null ? 0 : Math.max(0,
                progress.dropPlanner.admittedTargetCount() - progress.nextTargetIndex));
        completedProgress.put(golemId, new JobProgress("completed", progress.cursor, progress.volume,
                progress.candidates.size(), progress.validationCursor, selectedCandidates, admittedTargets,
                progress.completedTargets, Optional.empty()));
        while (completedProgress.size() > MAX_ACTIVE_JOBS) {
            completedProgress.remove(completedProgress.keySet().iterator().next());
        }
    }

    private static long incrementSaturated(long value) {
        return value == Long.MAX_VALUE ? value : value + 1;
    }

    public JobDiagnostics diagnostics(long gameTime) {
        long oldestAge = jobs.values().stream()
                .mapToLong(job -> Math.max(0L, gameTime - job.startedAtGameTime()))
                .max().orElse(0L);
        return new JobDiagnostics(jobs.size(), oldestAge, cancelledJobs, committedTargets);
    }

    public record JobDiagnostics(int activeJobs, long oldestJobAgeTicks,
                                 long cancelledJobs, long committedTargets) { }

    public void clear() {
        long droppedJobs = jobs.size();
        cancelledJobs = droppedJobs > Long.MAX_VALUE - cancelledJobs
                ? Long.MAX_VALUE : cancelledJobs + droppedJobs;
        jobs.clear();
        scans.clear();
        completedProgress.clear();
    }

    public record Job(
            UUID golemId,
            ResourceKey<Level> dimension,
            BlockPos triggerPosition,
            BlockPos originPosition,
            HammerAreaSelection selection,
            ItemStack toolSnapshot,
            TargetRuleIdentity targetRules,
            long startedAtGameTime
    ) {
        public Job {
            triggerPosition = triggerPosition.immutable();
            originPosition = originPosition.immutable();
            toolSnapshot = toolSnapshot.copy();
            Objects.requireNonNull(targetRules, "targetRules");
        }

        @Override
        public ItemStack toolSnapshot() {
            return toolSnapshot.copy();
        }
    }

    /** Snapshot of rule inputs; excludes credentials and prompt text while detecting prompt revisions. */
    public record TargetRuleIdentity(
            Optional<GatheringConfiguration.Area> gatheringArea,
            List<String> manualTargets,
            boolean llmUsable,
            int promptRevision,
            List<String> allowedBlocks,
            List<String> deniedBlocks,
            List<String> allowedTags,
            List<String> deniedTags
    ) {
        public TargetRuleIdentity {
            gatheringArea = Objects.requireNonNull(gatheringArea, "gatheringArea");
            manualTargets = List.copyOf(manualTargets);
            allowedBlocks = List.copyOf(allowedBlocks);
            deniedBlocks = List.copyOf(deniedBlocks);
            allowedTags = List.copyOf(allowedTags);
            deniedTags = List.copyOf(deniedTags);
        }

        static TargetRuleIdentity capture(CompoundTag tag) {
            GatheringLlmState.Config llm = GatheringLlmState.read(tag);
            GolemLlmState.Config golemLlm = GolemLlmState.read(tag);
            return new TargetRuleIdentity(
                    GatheringConfiguration.readArea(tag), GatheringConfiguration.manualTargets(tag),
                    llm.usable(golemLlm), llm.promptRevision(),
                    llm.allowedBlockIds(), llm.deniedBlockIds(), llm.allowedTags(), llm.deniedTags());
        }

        boolean allows(String blockId, List<String> blockTags) {
            if (manualTargets.contains(blockId)) return true;
            if (!llmUsable) return false;
            if (allowedBlocks.contains(blockId)) return true;
            if (deniedBlocks.contains(blockId)) return false;
            for (String tag : blockTags) {
                if (allowedTags.contains(tag)) return true;
                if (deniedTags.contains(tag)) return false;
            }
            return false;
        }

        boolean sameConfiguration(TargetRuleIdentity other) {
            return gatheringArea.equals(other.gatheringArea)
                    && manualTargets.equals(other.manualTargets)
                    && llmUsable == other.llmUsable
                    && promptRevision == other.promptRevision;
        }
    }

    public record CandidateValidation(boolean attempted, Optional<BlockPos> acceptedCandidate) {
        private static final CandidateValidation NONE = new CandidateValidation(false, Optional.empty());

        public CandidateValidation {
            acceptedCandidate = acceptedCandidate.map(BlockPos::immutable);
        }
    }

    private static final class ScanProgress {
        private final long volume;
        private final List<BlockPos> candidates = new ArrayList<>();
        private long cursor;
        private boolean complete;
        private int validationCursor;
        private long lastValidationGameTime = Long.MIN_VALUE;
        private long lastSubmissionGameTime = Long.MIN_VALUE;
        private long lastSortGameTime = Long.MIN_VALUE;
        private final BoundedAreaCandidateSorter sorter = new BoundedAreaCandidateSorter();
        private BoundedAreaDropPlanner dropPlanner;
        private int nextTargetIndex;
        private BlockPos inFlightTarget;
        private int completedTargets;
        private long commitCreditGameTime = Long.MIN_VALUE;
        private long lastCommitGameTime = Long.MIN_VALUE;

        private ScanProgress(long volume) {
            this.volume = volume;
        }
    }
}
