package dev.totem.automata.copper;

import dev.totem.automata.excavation.TotemExcavationHammerAdapter;
import dev.totem.automata.menu.PersistedCopperGolemMenuAuthority;
import dev.totem.automata.network.CopperGolemAreaJobStatusPayload;
import dev.totem.excavation.HammerTier;
import dev.totem.excavation.component.AreaSelection;
import dev.totem.excavation.component.ExcavationDataComponents;
import dev.totem.excavation.registry.ExcavationItems;
import dev.totem.excavation.session.ExcavationSessions;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.golem.CopperGolem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runtime contract tests for the optional Totem Excavation gathering adapter. */
public final class CopperGolemHammerGameTest {
    private static final List<ScheduledAreaBatchRun> SCHEDULED_AREA_BATCH_RUNS = new ArrayList<>();

    static {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ScheduledAreaBatchRun run : List.copyOf(SCHEDULED_AREA_BATCH_RUNS)) {
                try {
                    run.tick(server);
                } catch (RuntimeException | Error failure) {
                    run.cleanup();
                    throw failure;
                }
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server ->
                SCHEDULED_AREA_BATCH_RUNS.removeIf(run -> run.level.getServer() == server));
    }

    private static final String TOOL = "totem_automata_gathering_tool_stack";
    private static final String STORAGE = "totem_automata_gathering_storage_stack";

    @GameTest(maxTicks = 40)
    public void canonicalHammersAreAcceptedWithoutLosingComponents(GameTestHelper helper) {
        require(helper, TotemExcavationHammerAdapter.isAvailable(),
                "Totem Excavation was not present in the integration GameTest runtime");
        PersistedCopperGolemMenuAuthority authority = new PersistedCopperGolemMenuAuthority((viewer, golem) -> { });
        for (HammerTier tier : HammerTier.values()) {
            ItemStack canonical = new ItemStack(item("totem:excavation/" + tier.path() + "_hammer"));
            require(helper, TotemExcavationHammerAdapter.isSupported(canonical),
                    "Canonical " + tier.path() + " hammer was not recognised");
            require(helper, authority.isGatheringTool(canonical),
                    "Menu rejected canonical " + tier.path() + " hammer");
        }
        require(helper, !authority.isGatheringTool(new ItemStack(Items.STICK)), "Menu accepted a stick as a gathering tool");
        require(helper, !authority.isGatheringTool(new ItemStack(Items.COPPER_INGOT)), "Menu accepted an ingot as a gathering tool");

        CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, golem != null, "Could not spawn a Copper Golem for hammer storage");
        ItemStack configured = new ItemStack(ExcavationItems.DIAMOND_HAMMER);
        configured.setDamageValue(7);
        configured.set(DataComponents.CUSTOM_NAME, Component.literal("Configured hammer"));
        AreaSelection selection = AreaSelection.firstCorner(Level.OVERWORLD, new BlockPos(2, 64, 2));
        configured.set(ExcavationDataComponents.AREA_SELECTION, selection);
        authority.setGatheringTool(golem, configured);
        ItemStack stored = authority.gatheringTool(golem);
        require(helper, stored.getCount() == 1 && ItemStack.isSameItemSameComponents(stored, configured),
                "Copper Golem did not preserve the configured hammer stack");
        require(helper, selection.equals(stored.get(ExcavationDataComponents.AREA_SELECTION)),
                "Copper Golem lost the hammer selection Component");
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void areaBridgeValidatesSelectionVersionDimensionTierAndPriority(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack hammer = new ItemStack(ExcavationItems.WOODEN_HAMMER);
        var efficiency = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.EFFICIENCY);
        EnchantmentHelper.updateEnchantments(hammer, enchantments -> enchantments.set(efficiency, 1));
        AreaSelection valid = AreaSelection.firstCorner(level.dimension(), new BlockPos(2, 64, 2))
                .withSecondCorner(new BlockPos(5, 65, 2));
        hammer.set(ExcavationDataComponents.AREA_SELECTION, valid);

        var profile = TotemExcavationHammerAdapter.areaSelection(hammer, level).orElse(null);
        require(helper, profile != null, "A complete same-dimension selection was rejected");
        require(helper, profile.dataVersion() == AreaSelection.CURRENT_DATA_VERSION,
                "Validated area did not retain its component version");
        require(helper, profile.dimension().equals(level.dimension()), "Validated area changed dimension");
        require(helper, profile.minCorner().equals(new BlockPos(2, 64, 2))
                        && profile.maxCorner().equals(new BlockPos(5, 65, 2)),
                "Validated area bounds were not normalized");
        require(helper, profile.tierPath().equals("wooden") && profile.maxAxisRange() == 4,
                "Hammer tier or Efficiency-adjusted range was not resolved");
        require(helper, Math.abs(profile.completionFraction() - 0.15F) < 0.0001F,
                "Efficiency-adjusted completion fraction did not match Excavation");
        require(helper, TotemExcavationHammerAdapter.isEfficiencyPriority(Blocks.OAK_PLANKS.defaultBlockState()),
                "Excavation efficiency-priority block tag was not exposed");
        require(helper, !TotemExcavationHammerAdapter.isEfficiencyPriority(Blocks.DIRT.defaultBlockState()),
                "An ordinary block was incorrectly marked as efficiency-priority");

        ItemStack incomplete = hammer.copy();
        incomplete.set(ExcavationDataComponents.AREA_SELECTION,
                AreaSelection.firstCorner(level.dimension(), new BlockPos(2, 64, 2)));
        require(helper, TotemExcavationHammerAdapter.areaSelection(incomplete, level).isEmpty(),
                "An incomplete selection was accepted");

        ItemStack oldVersion = hammer.copy();
        oldVersion.set(ExcavationDataComponents.AREA_SELECTION, new AreaSelection(
                AreaSelection.CURRENT_DATA_VERSION - 1,
                level.dimension(),
                new BlockPos(2, 64, 2),
                java.util.Optional.of(new BlockPos(3, 64, 2))
        ));
        require(helper, TotemExcavationHammerAdapter.areaSelection(oldVersion, level).isEmpty(),
                "An unsupported area component version was accepted");

        ItemStack otherDimension = hammer.copy();
        otherDimension.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection
                .firstCorner(Level.NETHER, new BlockPos(2, 64, 2))
                .withSecondCorner(new BlockPos(3, 64, 2)));
        require(helper, TotemExcavationHammerAdapter.areaSelection(otherDimension, level).isEmpty(),
                "A selection from another dimension was accepted");

        ItemStack outOfTierRange = new ItemStack(ExcavationItems.WOODEN_HAMMER);
        outOfTierRange.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection
                .firstCorner(level.dimension(), new BlockPos(2, 64, 2))
                .withSecondCorner(new BlockPos(6, 64, 2)));
        require(helper, TotemExcavationHammerAdapter.areaSelection(outOfTierRange, level).isEmpty(),
                "A selection exceeding the live hammer tier range was accepted");
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void onlySuccessfulOptedInTriggerBreakCreatesEphemeralAreaJob(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos relativeTarget = new BlockPos(2, 2, 1);
        BlockPos secondRelativeTarget = relativeTarget.offset(1, 0, 0);
        BlockPos target = helper.absolutePos(relativeTarget);
        BlockPos secondTarget = helper.absolutePos(secondRelativeTarget);
        helper.setBlock(relativeTarget, Blocks.OAK_PLANKS);
        helper.setBlock(secondRelativeTarget, Blocks.STONE);

        CopperGolem areaGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, areaGolem != null, "Could not spawn area-mode trigger Golem");
        ServerPlayer areaOperator = helper.makeMockServerPlayerInLevel();
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        ItemStack selectedHammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        selectedHammer.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection
                .firstCorner(level.dimension(), target.offset(-1, 0, -1))
                .withSecondCorner(target.offset(1, 1, 1)));
        configureTriggerGolem(helper, areaGolem, areaOperator, GatheringStrategy.HAMMER_AREA, selectedHammer);
        DefaultGatheringWorldOperations areaOperations = new DefaultGatheringWorldOperations(areaJobs);
        require(helper, breakTrigger(helper, areaOperations, areaGolem, target),
                "Opted-in Golem did not complete its ordinary trigger break");
        GolemAreaJobManager.Job job = areaJobs.job(areaGolem.getUUID()).orElse(null);
        require(helper, job != null, "Successful hammer-area trigger did not create its ephemeral job");
        var initialProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, initialProgress.phase().equals("scanning")
                        && initialProgress.scannedPositions() == 0
                        && initialProgress.selectionPositions() <= GolemAreaJobManager.MAX_SELECTION_VOLUME,
                "Area job progress did not expose bounded server scan state");
        require(helper, areaJobs.diagnostics(level.getGameTime()).activeJobs() == 1,
                "Aggregate job diagnostics did not report the active area job");
        require(helper, job.triggerPosition().equals(target) && job.dimension().equals(level.dimension()),
                "Area job did not capture the trigger position and dimension");
        require(helper, ItemStack.isSameItemSameComponents(job.toolSnapshot(),
                        CopperGolemData.readItemStack(CopperGolemData.readEntityTag(areaGolem), TOOL, level.registryAccess())),
                "Area job did not capture the post-transaction hammer state");
        require(helper, areaJobs.discoveryIdentityMatches(areaGolem, level),
                "Area job rejected its unchanged trigger identity");
        var capturedTriggerTag = CopperGolemData.readEntityTag(areaGolem);
        var changedRules = capturedTriggerTag.copy();
        GatheringConfiguration.toggleManualTarget(changedRules, "minecraft:stone");
        CopperGolemData.writeEntityTag(areaGolem, changedRules);
        require(helper, !areaJobs.discoveryIdentityMatches(areaGolem, level),
                "Area discovery survived a target-rule change");
        CopperGolemData.writeEntityTag(areaGolem, capturedTriggerTag);
        var changedSelectionTag = capturedTriggerTag.copy();
        ItemStack changedSelectionHammer = CopperGolemData.readItemStack(
                changedSelectionTag, TOOL, level.registryAccess());
        changedSelectionHammer.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection
                .firstCorner(level.dimension(), target.offset(-1, 0, -1))
                .withSecondCorner(target.offset(0, 1, 1)));
        CopperGolemData.writeItemStack(changedSelectionTag, TOOL, changedSelectionHammer, level.registryAccess());
        CopperGolemData.writeEntityTag(areaGolem, changedSelectionTag);
        require(helper, !areaJobs.discoveryIdentityMatches(areaGolem, level),
                "Area discovery survived a hammer-selection change");
        CopperGolemData.writeEntityTag(areaGolem, capturedTriggerTag);
        GatheringScanCursor.Bounds selectionBounds = new GatheringScanCursor.Bounds(
                target.getX() - 1, target.getY(), target.getZ() - 1,
                target.getX() + 1, target.getY() + 1, target.getZ() + 1);
        int firstGrant = areaJobs.scan(areaGolem.getUUID(), level, 7, selectionBounds,
                pos -> pos.equals(target) || pos.equals(secondTarget));
        require(helper, firstGrant == 7 && !areaJobs.scanComplete(areaGolem.getUUID()),
                "Area discovery exceeded or ignored its partial scheduler grant");
        int secondGrant = areaJobs.scan(areaGolem.getUUID(), level, 20, selectionBounds,
                pos -> pos.equals(target) || pos.equals(secondTarget));
        require(helper, secondGrant == 11 && areaJobs.scanComplete(areaGolem.getUUID()),
                "Area discovery did not finish within the remaining granted positions");
        require(helper, areaJobs.candidates(areaGolem.getUUID()).size() == 2
                        && areaJobs.candidates(areaGolem.getUUID()).containsAll(List.of(target, secondTarget)),
                "Incremental area discovery did not retain both cheap candidates");
        var discoveredProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, discoveredProgress.scannedPositions() == 18 && discoveredProgress.candidateCount() == 2
                        && discoveredProgress.phase().equals("validating"),
                "Area job progress did not follow incremental discovery and validation state");
        var changedAfterDiscovery = capturedTriggerTag.copy();
        GatheringConfiguration.toggleManualTarget(changedAfterDiscovery, "minecraft:dirt");
        CopperGolemData.writeEntityTag(areaGolem, changedAfterDiscovery);
        require(helper, !areaJobs.discoveryIdentityMatches(areaGolem, level),
                "Completed discovery retained candidates after target rules changed");
        CopperGolemData.writeEntityTag(areaGolem, capturedTriggerTag);
        long validationTick = level.getGameTime();
        var validation = areaJobs.validateOne(areaGolem.getUUID(), validationTick,
                candidate -> candidate.equals(target) || candidate.equals(secondTarget));
        require(helper, validation.attempted()
                        && List.of(target, secondTarget).contains(validation.acceptedCandidate().orElseThrow()),
                "Completed discovery did not validate its candidate");
        var partialValidationProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, partialValidationProgress.phase().equals("validating")
                        && partialValidationProgress.validatedCandidateCount() == 1,
                "Area job progress did not retain the partial-validation phase");
        require(helper, !areaJobs.validateOne(areaGolem.getUUID(), validationTick,
                        candidate -> { throw new AssertionError("Second costly validation ran in one tick"); })
                        .attempted(),
                "Area job allowed a second costly validation in the same tick");
        long secondValidationTick = validationTick + 1;
        require(helper, areaJobs.validateOne(areaGolem.getUUID(), secondValidationTick,
                        candidate -> candidate.equals(target) || candidate.equals(secondTarget)).attempted(),
                "Area job did not validate its second candidate on a later tick");
        var sortingProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, sortingProgress.phase().equals("sorting")
                        && sortingProgress.validatedCandidateCount() == 2
                        && sortingProgress.selectedCandidateCount() == 0,
                "Area job progress did not expose the bounded sorting phase");
        int sortComparisons = areaJobs.sortOne(areaGolem.getUUID(), secondValidationTick, 64);
        require(helper, sortComparisons <= GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK
                        && areaJobs.sortComplete(areaGolem.getUUID()),
                "Validated candidates did not enter a bounded deterministic sort");
        require(helper, areaJobs.sortOne(areaGolem.getUUID(), secondValidationTick, 64) == 0,
                "Area planner exceeded its per-Golem sort credit in one server tick");
        List<BlockPos> orderedTargets = areaJobs.plannedTargets(areaGolem.getUUID());
        require(helper, orderedTargets.size() == 2 && orderedTargets.containsAll(List.of(target, secondTarget)),
                "Sorted candidate prefix did not honor the hammer completion fraction");
        require(helper, areaJobs.beginDropPlanning(areaGolem.getUUID(), 5, 16),
                "Completed sort did not start bounded whole-drop admission");
        var dropPlanningProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, dropPlanningProgress.phase().equals("planning_drops")
                        && dropPlanningProgress.selectedCandidateCount() == 2
                        && dropPlanningProgress.admittedTargetCount() == 0,
                "Area job progress did not expose bounded whole-drop admission");
        long dropPlanningTick = secondValidationTick + 1;
        require(helper, areaJobs.planOneDrops(areaGolem.getUUID(), dropPlanningTick, candidate ->
                        java.util.Optional.of(List.of(new ItemStack(Items.STONE, 2), new ItemStack(Items.COAL, 1)))),
                "Drop planner did not resolve one candidate");
        require(helper, areaJobs.planOneDrops(areaGolem.getUUID(), dropPlanningTick + 1, candidate ->
                        java.util.Optional.of(List.of(new ItemStack(Items.STONE, 2), new ItemStack(Items.COAL, 1)))),
                "Drop planner did not resolve the second candidate");
        require(helper, areaJobs.dropPlanningComplete(areaGolem.getUUID())
                        && areaJobs.plannedDropTargets(areaGolem.getUUID()).size() == 2
                        && GatheringStorage.totalCount(areaJobs.plannedDropTargets(areaGolem.getUUID()).getFirst().drops()) == 3,
                "Drop planner did not retain the complete mixed drop result");
        var plannedProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, plannedProgress.phase().equals("ready") && plannedProgress.selectedCandidateCount() == 2
                        && plannedProgress.admittedTargetCount() == 2 && plannedProgress.completedTargetCount() == 0,
                "Area job progress did not report selected, capacity-admitted and completed counts");
        BlockPos firstTarget = orderedTargets.getFirst();
        BlockPos remainingTarget = orderedTargets.get(1);
        var submitted = areaJobs.submitNextTarget(areaGolem.getUUID(), dropPlanningTick + 2);
        require(helper, submitted.isPresent() && submitted.orElseThrow().position().equals(firstTarget)
                        && areaJobs.isInFlightTarget(areaGolem.getUUID(), firstTarget),
                "Completed drop plan did not submit its first area target");
        require(helper, areaJobs.progress(areaGolem.getUUID()).orElseThrow().phase().equals("executing")
                        && areaJobs.progress(areaGolem.getUUID()).orElseThrow().currentTarget().orElseThrow().equals(firstTarget),
                "Area job progress did not identify the authorized in-flight target");
        require(helper, areaJobs.submitNextTarget(areaGolem.getUUID(), dropPlanningTick + 2).isEmpty(),
                "Area job submitted a second target in the same tick");
        areaJobs.grantExtraCommitCredit(areaGolem.getUUID(), dropPlanningTick + 2, true);
        require(helper, areaJobs.claimExtraCommit(areaGolem.getUUID(), firstTarget, dropPlanningTick + 2)
                        && !areaJobs.claimExtraCommit(areaGolem.getUUID(), firstTarget, dropPlanningTick + 2),
                "Area job did not enforce one authorized commit per Golem and tick");
        require(helper, areaJobs.finishInFlightTarget(areaGolem.getUUID(), firstTarget, true)
                        && areaJobs.hasJob(areaGolem.getUUID()),
                "Finished first area target unexpectedly completed the transient job");
        var committedProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, committedProgress.admittedTargetCount() == 2 && committedProgress.completedTargetCount() == 1,
                "Progress lost an admitted target after its first commit");
        require(helper, areaJobs.beginDropPlanning(areaGolem.getUUID(), 8, 16),
                "Changed carried capacity did not rebase the uncommitted target plan");
        var rebasedProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, rebasedProgress.admittedTargetCount() == 2 && rebasedProgress.completedTargetCount() == 1,
                "Rebased progress did not combine completed and remaining admitted targets");
        new CopperGolemAreaJobStatusPayload(areaGolem.getUUID(), 1, true, rebasedProgress.phase(),
                rebasedProgress.scannedPositions(), rebasedProgress.selectionPositions(), rebasedProgress.candidateCount(),
                rebasedProgress.validatedCandidateCount(), rebasedProgress.selectedCandidateCount(),
                rebasedProgress.admittedTargetCount(), rebasedProgress.completedTargetCount(),
                "minecraft:overworld", remainingTarget.getX(), remainingTarget.getY(), remainingTarget.getZ());
        require(helper, areaJobs.plannedDropTargets(areaGolem.getUUID()).size() == 1
                        && areaJobs.plannedDropTargets(areaGolem.getUUID()).getFirst().position().equals(remainingTarget),
                "Capacity rebase did not retain only the uncommitted target");
        var secondSubmitted = areaJobs.submitNextTarget(areaGolem.getUUID(), dropPlanningTick + 3);
        require(helper, secondSubmitted.isPresent() && secondSubmitted.orElseThrow().position().equals(remainingTarget),
                "Rebased plan did not submit its remaining target");
        require(helper, areaJobs.finishInFlightTarget(areaGolem.getUUID(), remainingTarget, true)
                        && !areaJobs.hasJob(areaGolem.getUUID()),
                "Finished final area target did not complete the transient job");
        var completedProgress = areaJobs.progress(areaGolem.getUUID()).orElseThrow();
        require(helper, completedProgress.phase().equals("completed")
                        && completedProgress.completedTargetCount() == 2
                        && completedProgress.admittedTargetCount() == 2,
                "Completed area-job progress was not retained long enough for the status publisher");
        var jobDiagnostics = areaJobs.diagnostics(level.getGameTime());
        require(helper, jobDiagnostics.activeJobs() == 0 && jobDiagnostics.committedTargets() == 2
                        && jobDiagnostics.cancelledJobs() == 0,
                "Aggregate diagnostics misreported area target throughput or completion");

        // The selected hammer cuboid is larger than the Golem's configured work
        // area. A candidate in the hammer-only portion must never enter the job.
        GolemAreaJobManager intersectionJobs = new GolemAreaJobManager();
        require(helper, intersectionJobs.observeTriggerResult(areaGolem, level, target,
                        GatheringBlockBreaker.Result.BROKEN),
                "Could not seed the partial-intersection area-job check");
        GatheringScanCursor.Bounds partialWorkArea = new GatheringScanCursor.Bounds(
                target.getX(), target.getY(), target.getZ(), target.getX(), target.getY(), target.getZ());
        intersectionJobs.scan(areaGolem.getUUID(), level, 32, partialWorkArea,
                pos -> pos.equals(target) || pos.equals(secondTarget));
        require(helper, intersectionJobs.scanComplete(areaGolem.getUUID())
                        && intersectionJobs.candidates(areaGolem.getUUID()).equals(List.of(target)),
                "A hammer candidate outside the Golem-area intersection was retained");
        intersectionJobs.cancel(areaGolem.getUUID());

        // Model a server restart with an uncommitted target: manager state is
        // ephemeral, while the golem's persistent settings and committed cargo survive.
        helper.setBlock(relativeTarget, Blocks.OAK_PLANKS);
        require(helper, breakTrigger(helper, areaOperations, areaGolem, target)
                        && areaJobs.hasJob(areaGolem.getUUID()),
                "Could not create a second transient job for restart recovery coverage");
        var persistedBeforeRestart = CopperGolemData.readEntityTag(areaGolem);
        GatheringStorage.write(persistedBeforeRestart, List.of(new ItemStack(Items.STONE, 4)), level.registryAccess());
        GatheringRuntimeState.assignAreaJobTarget(persistedBeforeRestart, target.offset(1, 0, 0));
        CopperGolemData.writeEntityTag(areaGolem, persistedBeforeRestart);
        areaJobs.clear();
        require(helper, areaJobs.diagnostics(level.getGameTime()).activeJobs() == 0
                        && areaJobs.diagnostics(level.getGameTime()).cancelledJobs() == 1,
                "Restart cleanup retained an ephemeral job or omitted its cancellation diagnostic");
        PersistedCopperGolemRuntime restartedRuntime = new PersistedCopperGolemRuntime(new GolemAreaJobManager());
        restartedRuntime.tickScheduled(level.getServer(), level, areaGolem, false, 0, 0, false, false);
        var afterRestartRecovery = CopperGolemData.readEntityTag(areaGolem);
        require(helper, GatheringRuntimeState.target(afterRestartRecovery).isEmpty()
                        && !GatheringRuntimeState.isAreaJobTarget(afterRestartRecovery),
                "Restart recovery left a stale in-flight target on the Golem");
        require(helper, CopperGolemData.gatheringStrategy(afterRestartRecovery) == GatheringStrategy.HAMMER_AREA
                        && CopperGolemData.readItemStack(afterRestartRecovery, STORAGE, level.registryAccess()).getCount() == 4,
                "Restart recovery erased the persistent gathering mode or committed cargo");

        helper.setBlock(relativeTarget, Blocks.OAK_PLANKS);
        require(helper, breakTrigger(helper, areaOperations, areaGolem, target)
                        && areaJobs.hasJob(areaGolem.getUUID()),
                "Could not create a transient job for stop/cancel coverage");
        PersistedGatheringBehavior gatheringBehavior = new PersistedGatheringBehavior(areaOperations);
        var stopTag = CopperGolemData.readEntityTag(areaGolem);
        GatheringRuntimeState.assignAreaJobTarget(stopTag, target.offset(1, 0, 0));
        CopperGolemData.writeEntityTag(areaGolem, stopTag);
        require(helper, GatheringRuntimeState.target(stopTag).isPresent()
                        && GatheringRuntimeState.isAreaJobTarget(stopTag),
                "Stop coverage did not seed an uncommitted in-flight area target");
        gatheringBehavior.stop(areaGolem, stopTag);
        var afterStop = CopperGolemData.readEntityTag(areaGolem);
        require(helper, !areaJobs.hasJob(areaGolem.getUUID())
                        && GatheringRuntimeState.target(afterStop).isEmpty()
                        && !GatheringRuntimeState.isAreaJobTarget(afterStop),
                "Stopping gathering retained an area job or its uncommitted target");
        require(helper, CopperGolemData.gatheringStrategy(afterStop) == GatheringStrategy.HAMMER_AREA
                        && GatheringStorage.totalCount(GatheringStorage.read(afterStop, level.registryAccess())) >= 4,
                "Stopping the area job erased persistent mode or already committed cargo");

        BlockPos singleTarget = target;
        helper.setBlock(relativeTarget, Blocks.OAK_PLANKS);
        CopperGolem singleGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, singleGolem != null, "Could not spawn single-target Golem");
        ServerPlayer singleOperator = helper.makeMockServerPlayerInLevel();
        GolemAreaJobManager singleJobs = new GolemAreaJobManager();
        configureTriggerGolem(helper, singleGolem, singleOperator, GatheringStrategy.SINGLE_TARGET,
                new ItemStack(Items.IRON_PICKAXE));
        require(helper, breakTrigger(helper, new DefaultGatheringWorldOperations(singleJobs), singleGolem, singleTarget),
                "Default single-target Golem did not complete its ordinary break");
        require(helper, singleJobs.job(singleGolem.getUUID()).isEmpty(),
                "Single-target gathering unexpectedly created an area job");

        BlockPos unauthorizedTarget = target;
        helper.setBlock(relativeTarget, Blocks.OAK_PLANKS);
        CopperGolem unauthorizedGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, unauthorizedGolem != null, "Could not spawn unauthorized trigger Golem");
        GolemAreaJobManager unauthorizedJobs = new GolemAreaJobManager();
        ItemStack unauthorizedHammer = new ItemStack(ExcavationItems.DIAMOND_HAMMER);
        unauthorizedHammer.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection
                .firstCorner(level.dimension(), unauthorizedTarget.offset(-1, 0, -1))
                .withSecondCorner(unauthorizedTarget.offset(1, 1, 1)));
        configureTriggerGolem(helper, unauthorizedGolem, null, GatheringStrategy.HAMMER_AREA, unauthorizedHammer);
        breakTrigger(helper, new DefaultGatheringWorldOperations(unauthorizedJobs), unauthorizedGolem, unauthorizedTarget);
        require(helper, !level.getBlockState(unauthorizedTarget).isAir(),
                "Trigger block without a live authorized operator was destroyed");
        require(helper, unauthorizedJobs.job(unauthorizedGolem.getUUID()).isEmpty(),
                "Rejected trigger break created an area job");

        areaJobs.clear();
        singleJobs.clear();
        unauthorizedJobs.clear();
        areaOperator.discard();
        singleOperator.discard();
        areaGolem.discard();
        singleGolem.discard();
        unauthorizedGolem.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 160)
    public void scheduledAreaBatchCommitsExactDropsFuelAndDurability(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos triggerRelative = new BlockPos(2, 1, 1);
        BlockPos candidateRelative = triggerRelative.east();
        BlockPos trigger = helper.absolutePos(triggerRelative);
        BlockPos candidate = helper.absolutePos(candidateRelative);
        BlockPos homeRelative = new BlockPos(4, 1, 2);
        BlockPos home = helper.absolutePos(homeRelative);
        helper.setBlock(triggerRelative, Blocks.STONE);
        helper.setBlock(candidateRelative, Blocks.STONE);
        Block copperChest = BuiltInRegistries.BLOCK.getValue(
                Identifier.fromNamespaceAndPath("minecraft", "copper_chest"));
        require(helper, copperChest != null && copperChest != Blocks.AIR,
                "Missing copper chest block for scheduled area harvest");
        helper.setBlock(homeRelative, copperChest);
        require(helper, level.getBlockEntity(home) instanceof net.minecraft.world.Container,
                "Copper chest did not create the area-job home container");

        CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, golem != null, "Could not spawn a Golem for scheduled area harvest");
        CopperGolemLifecycleRegistration.untrackForTesting(golem);
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        ItemStack hammer = areaHammer(level, trigger, candidate);
        configureTriggerGolem(helper, golem, operator, GatheringStrategy.HAMMER_AREA, hammer);
        CompoundTag configured = CopperGolemData.readEntityTag(golem);
        SortingBindingService.writeSourceContainer(configured,
                new CopperGolemBinding(level.dimension(), home));
        GatheringConfiguration.setCorner(configured, level.dimension(), trigger, false);
        GatheringConfiguration.setCorner(configured, level.dimension(), candidate, true);
        GatheringConfiguration.toggleManualTarget(configured, "minecraft:stone");
        CopperGolemData.writeEntityTag(golem, configured);

        DefaultGatheringWorldOperations operations = new DefaultGatheringWorldOperations(areaJobs);
        require(helper, breakTrigger(helper, operations, golem, trigger),
                "Authorized trigger transaction did not break the first stone");
        require(helper, areaJobs.hasJob(golem.getUUID()),
                "Successful trigger did not create an area job for scheduler execution");
        golem.snapTo(trigger.getX() + 0.5D, trigger.getY(), trigger.getZ() + 0.5D, 0.0F, 0.0F);
        CompoundTag afterTrigger = CopperGolemData.readEntityTag(golem);
        int fuelTicksAfterTrigger = afterTrigger.getIntOr(CopperGolemData.TAG_FUEL_TICKS, 0);
        int toolDamageAfterTrigger = CopperGolemData.readItemStack(afterTrigger, TOOL,
                level.registryAccess()).getDamageValue();
        require(helper, GatheringStorage.totalCount(GatheringStorage.read(afterTrigger,
                        level.registryAccess())) == 1,
                "Trigger transaction did not retain its exact stone drop");
        require(helper, operations.resolveAreaCandidateDrops(golem, level, afterTrigger, candidate).isPresent(),
                "Area drop resolver rejected the untouched candidate; state="
                        + level.getBlockState(candidate) + ", destinations="
                        + GatheringNavigation.destinations(level, golem, candidate));

        PersistedCopperGolemRuntime behavior = new PersistedCopperGolemRuntime(areaJobs);
        CopperGolemController controller = new CopperGolemController(areaJobs);
        controller.track(golem);
        SCHEDULED_AREA_BATCH_RUNS.add(new ScheduledAreaBatchRun(helper, level, candidate,
                golem, operator, areaJobs, controller, behavior,
                fuelTicksAfterTrigger, toolDamageAfterTrigger));
    }

    private static final class ScheduledAreaBatchRun {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos candidate;
        private final CopperGolem golem;
        private final ServerPlayer operator;
        private final GolemAreaJobManager areaJobs;
        private final CopperGolemController controller;
        private final PersistedCopperGolemRuntime behavior;
        private final int fuelTicksAfterTrigger;
        private final int toolDamageAfterTrigger;
        private int elapsedTicks;

        private ScheduledAreaBatchRun(GameTestHelper helper, ServerLevel level, BlockPos candidate,
                                      CopperGolem golem, ServerPlayer operator,
                                      GolemAreaJobManager areaJobs, CopperGolemController controller,
                                      PersistedCopperGolemRuntime behavior,
                                      int fuelTicksAfterTrigger, int toolDamageAfterTrigger) {
            this.helper = helper;
            this.level = level;
            this.candidate = candidate.immutable();
            this.golem = golem;
            this.operator = operator;
            this.areaJobs = areaJobs;
            this.controller = controller;
            this.behavior = behavior;
            this.fuelTicksAfterTrigger = fuelTicksAfterTrigger;
            this.toolDamageAfterTrigger = toolDamageAfterTrigger;
        }

        private void tick(MinecraftServer server) {
            if (server != level.getServer()) return;
            controller.tick(server, behavior);
            if (level.getBlockState(candidate).isAir()) {
                // Complete from the GameTest tick so its batch listener is notified.
                SCHEDULED_AREA_BATCH_RUNS.remove(this);
                helper.runAfterDelay(1, () -> {
                    try {
                        CompoundTag completed = CopperGolemData.readEntityTag(golem);
                        ItemStack carriedTool = CopperGolemData.readItemStack(completed, TOOL,
                                level.registryAccess());
                        List<ItemStack> carried = GatheringStorage.read(completed, level.registryAccess());
                        require(helper, GatheringStorage.totalCount(carried) == 2
                                        && carried.stream().anyMatch(stack -> stack.is(Items.COBBLESTONE)
                                                && stack.getCount() == 2),
                                "Scheduled area transaction did not retain both exact stone drops");
                        require(helper, carriedTool.getDamageValue() == toolDamageAfterTrigger + 1,
                                "Scheduled area transaction did not apply exactly one tool durability cost");
                        require(helper, completed.getIntOr(CopperGolemData.TAG_FUEL_TICKS, 0)
                                        == fuelTicksAfterTrigger - CopperGolemFuelService.FUEL_TICKS_PER_TRANSPORT,
                                "Scheduled area transaction did not consume exactly one transport fuel charge");
                        require(helper, !areaJobs.hasJob(golem.getUUID())
                                        && controller.diagnostics().committedAreaTargets() == 1,
                                "Scheduler did not complete exactly one additional area target; job="
                                        + areaJobs.progress(golem.getUUID()) + ", controller="
                                        + controller.diagnostics() + ", jobDiagnostics="
                                        + areaJobs.diagnostics(level.getGameTime()));
                    } finally {
                        cleanup();
                    }
                    helper.succeed();
                });
                return;
            }
            if (++elapsedTicks >= 120) {
                var progress = areaJobs.progress(golem.getUUID()).orElse(null);
                CompoundTag stalled = CopperGolemData.readEntityTag(golem);
                var controllerState = controller.diagnostics();
                var jobState = areaJobs.diagnostics(level.getGameTime());
                String failure = "Scheduled area job did not commit its candidate within 120 ticks; progress="
                        + progress + ", controller=" + controllerState + ", jobs="
                        + jobState + ", activity="
                        + CopperGolemData.activity(stalled) + ", workArea="
                        + GatheringConfiguration.scanBounds(stalled, level.dimension()) + ", operator="
                        + GatheringOperator.operatorId(golem) + ", golemPos=" + golem.blockPosition();
                cleanup();
                helper.runAfterDelay(1, () -> helper.fail(failure));
            }
        }

        private void cleanup() {
            SCHEDULED_AREA_BATCH_RUNS.remove(this);
            controller.clear();
            operator.discard();
            golem.discard();
        }
    }

    @GameTest(maxTicks = 40)
    public void canceledBreakEventKeepsHammerFuelAndBlockAndDoesNotStartAreaJob(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos relativeTarget = new BlockPos(2, 2, 1);
        BlockPos target = helper.absolutePos(relativeTarget);
        helper.setBlock(relativeTarget, Blocks.STONE);
        CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, golem != null, "Could not spawn a Golem for canceled-break coverage");
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        hammer.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection.firstCorner(
                level.dimension(), target.offset(-1, 0, -1)).withSecondCorner(target.offset(1, 1, 1)));
        configureTriggerGolem(helper, golem, operator, GatheringStrategy.HAMMER_AREA, hammer);
        CompoundTag before = CopperGolemData.readEntityTag(golem);
        ItemStack toolBefore = CopperGolemData.readItemStack(before, TOOL, level.registryAccess());
        ItemStack fuelBefore = CopperGolemFuelService.readFuelStack(before, level);
        int fuelTicksBefore = before.getIntOr(CopperGolemData.TAG_FUEL_TICKS, 0);
        AtomicBoolean cancelThisBlock = new AtomicBoolean(true);
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) ->
                !cancelThisBlock.get() || !pos.equals(target));
        try {
            GatheringBlockBreaker.Result result = GatheringBlockBreaker.breakTarget(golem, level, operator, target);
            cancelThisBlock.set(false);
            CompoundTag after = CopperGolemData.readEntityTag(golem);
            require(helper, result == GatheringBlockBreaker.Result.REJECTED
                            && !level.getBlockState(target).isAir(),
                    "Canceled break event did not preserve the target block");
            require(helper, ItemStack.isSameItemSameComponents(toolBefore,
                            CopperGolemData.readItemStack(after, TOOL, level.registryAccess()))
                            && ItemStack.isSameItemSameComponents(fuelBefore,
                            CopperGolemFuelService.readFuelStack(after, level))
                            && fuelTicksBefore == after.getIntOr(CopperGolemData.TAG_FUEL_TICKS, 0),
                    "Canceled break event consumed hammer durability or fuel");
            require(helper, !areaJobs.observeTriggerResult(golem, level, target, result)
                            && !areaJobs.hasJob(golem.getUUID()),
                    "Canceled break event started an area job");
            helper.succeed();
        } finally {
            cancelThisBlock.set(false);
            operator.discard();
            golem.discard();
            areaJobs.clear();
        }
    }

    @GameTest(maxTicks = 40)
    public void entityUnloadCancelsAreaJobAndReloadClearsItsUncommittedTarget(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos target = helper.absolutePos(new BlockPos(2, 2, 1));
        CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, golem != null, "Could not spawn a Golem for entity-unload coverage");
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        CopperGolemController controller = new CopperGolemController(areaJobs);
        ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        hammer.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection.firstCorner(
                level.dimension(), target.offset(-1, 0, -1)).withSecondCorner(target.offset(1, 1, 1)));
        configureTriggerGolem(helper, golem, operator, GatheringStrategy.HAMMER_AREA, hammer);
        CompoundTag persisted = CopperGolemData.readEntityTag(golem);
        GatheringStorage.write(persisted, List.of(new ItemStack(Items.STONE, 3)), level.registryAccess());
        CopperGolemData.writeEntityTag(golem, persisted);
        require(helper, areaJobs.observeTriggerResult(golem, level, target,
                        GatheringBlockBreaker.Result.BROKEN),
                "Could not seed an area job before entity unload");
        CompoundTag inFlight = CopperGolemData.readEntityTag(golem);
        GatheringRuntimeState.assignAreaJobTarget(inFlight, target.offset(1, 0, 0));
        CopperGolemData.writeEntityTag(golem, inFlight);

        controller.track(golem);
        controller.untrack(golem);
        require(helper, !areaJobs.hasJob(golem.getUUID())
                        && areaJobs.diagnostics(level.getGameTime()).cancelledJobs() == 1,
                "Entity unload retained the transient area job");
        new PersistedCopperGolemRuntime(areaJobs).tickScheduled(
                level.getServer(), level, golem, false, 0, 0, false, false);
        CompoundTag reloaded = CopperGolemData.readEntityTag(golem);
        require(helper, GatheringRuntimeState.target(reloaded).isEmpty()
                        && !GatheringRuntimeState.isAreaJobTarget(reloaded),
                "Reload retained the uncommitted area target after its job was canceled");
        require(helper, CopperGolemData.mode(reloaded) == CopperGolemMode.GATHERING
                        && CopperGolemData.gatheringStrategy(reloaded) == GatheringStrategy.HAMMER_AREA
                        && GatheringStorage.totalCount(GatheringStorage.read(reloaded, level.registryAccess())) == 3,
                "Entity unload or reload erased persistent area settings or carried items");
        operator.discard();
        golem.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void retainedCandidateBoundCancelsBeforeKeepingAnUnboundedPlan(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(BlockPos.ZERO);
        int minX = Math.floorDiv(anchor.getX(), 16) * 16;
        int minZ = Math.floorDiv(anchor.getZ(), 16) * 16;
        int minY = anchor.getY();
        BlockPos min = new BlockPos(minX, minY, minZ);
        BlockPos max = new BlockPos(minX + 15, minY + 16, minZ + 15);
        require(helper, level.hasChunkAt(min) && level.hasChunkAt(max),
                "Candidate-bound selection escaped the loaded test chunk");

        CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, golem != null, "Could not spawn a Golem for candidate-bound coverage");
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        hammer.set(ExcavationDataComponents.AREA_SELECTION,
                AreaSelection.firstCorner(level.dimension(), min).withSecondCorner(max));
        configureTriggerGolem(helper, golem, operator, GatheringStrategy.HAMMER_AREA, hammer);
        BlockPos trigger = min.offset(1, 1, 1);
        long selectionVolume = 16L * 17L * 16L;
        require(helper, selectionVolume == 4_352
                        && selectionVolume <= GolemAreaJobManager.MAX_SELECTION_VOLUME,
                "Candidate-bound fixture does not represent a valid bounded hammer selection");
        require(helper, areaJobs.observeTriggerResult(golem, level, trigger,
                        GatheringBlockBreaker.Result.BROKEN),
                "Valid trigger did not start the candidate-bound fixture job");

        int inspected = areaJobs.scan(golem.getUUID(), level, 5_000,
                new GatheringScanCursor.Bounds(min.getX(), min.getY(), min.getZ(),
                        max.getX(), max.getY(), max.getZ()), pos -> true);
        require(helper, inspected == GolemAreaJobManager.MAX_RETAINED_CANDIDATES + 1
                        && !areaJobs.hasJob(golem.getUUID())
                        && areaJobs.diagnostics(level.getGameTime()).cancelledJobs() == 1,
                "Candidate overflow retained a job instead of canceling at the configured bound");
        operator.discard();
        golem.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void areaFailurePathsStayBoundedWithoutLoadingOrSubmittingInvalidTargets(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();

        // A valid hammer selection outside the loaded test region must be canceled
        // after the first bounded inspection without requesting its chunk.
        CopperGolem unloadedGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, unloadedGolem != null, "Could not spawn a Golem for unloaded-area coverage");
        unloadedGolem.setNoAi(true);
        BlockPos far = helper.absolutePos(new BlockPos(1_000_000, 2, 1_000_000));
        int farChunkX = Math.floorDiv(far.getX(), 16);
        int farChunkZ = Math.floorDiv(far.getZ(), 16);
        require(helper, !level.hasChunkAt(far)
                        && level.getChunkSource().getChunkNow(farChunkX, farChunkZ) == null,
                "Unloaded-area fixture unexpectedly began with its distant chunk loaded");
        ItemStack unloadedHammer = areaHammer(level, far, far.offset(1, 1, 1));
        configureTriggerGolem(helper, unloadedGolem, null, GatheringStrategy.HAMMER_AREA, unloadedHammer);
        GolemAreaJobManager unloadedJobs = new GolemAreaJobManager();
        require(helper, unloadedJobs.observeTriggerResult(unloadedGolem, level, far,
                        GatheringBlockBreaker.Result.BROKEN),
                "Unloaded-area selection did not create its bounded job");
        GatheringScanCursor.Bounds farBounds = bounds(far, far.offset(1, 1, 1));
        int unloadedInspected = unloadedJobs.scan(unloadedGolem.getUUID(), level,
                CopperGolemScanBudget.PER_GOLEM_LIMIT, farBounds, ignored -> true);
        require(helper, unloadedInspected == 1 && !unloadedJobs.hasJob(unloadedGolem.getUUID())
                        && unloadedJobs.diagnostics(level.getGameTime()).cancelledJobs() == 1,
                "Unloaded-area discovery did not cancel within its first scan grant");
        require(helper, level.getChunkSource().getChunkNow(farChunkX, farChunkZ) == null
                        && unloadedJobs.scan(unloadedGolem.getUUID(), level,
                        CopperGolemScanBudget.PER_GOLEM_LIMIT, farBounds, ignored -> true) == 0,
                "Canceled unloaded-area work loaded a chunk or continued scanning");

        // A target invalidated after discovery is rechecked once, rejected, and
        // cannot acquire an in-flight commit slot.
        BlockPos vanished = helper.absolutePos(new BlockPos(3, 2, 2));
        helper.setBlock(new BlockPos(3, 2, 2), Blocks.OAK_PLANKS);
        CopperGolem vanishedGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, vanishedGolem != null, "Could not spawn a Golem for invalidated-target coverage");
        vanishedGolem.setNoAi(true);
        configureTriggerGolem(helper, vanishedGolem, null, GatheringStrategy.HAMMER_AREA,
                areaHammer(level, vanished, vanished));
        GolemAreaJobManager vanishedJobs = new GolemAreaJobManager();
        require(helper, vanishedJobs.observeTriggerResult(vanishedGolem, level, vanished,
                        GatheringBlockBreaker.Result.BROKEN),
                "Invalidated-target fixture did not create its job");
        GatheringScanCursor.Bounds vanishedBounds = bounds(vanished, vanished);
        require(helper, vanishedJobs.scan(vanishedGolem.getUUID(), level,
                        CopperGolemScanBudget.PER_GOLEM_LIMIT, vanishedBounds, pos -> pos.equals(vanished)) == 1,
                "Invalidated-target scan did not stay inside one Golem grant");
        level.setBlock(vanished, Blocks.AIR.defaultBlockState(), 3);
        long validationTick = level.getGameTime() + 1;
        var vanishedValidation = vanishedJobs.validateOne(vanishedGolem.getUUID(), validationTick,
                pos -> !level.getBlockState(pos).isAir());
        require(helper, vanishedValidation.attempted() && vanishedValidation.acceptedCandidate().isEmpty()
                        && !vanishedJobs.validateOne(vanishedGolem.getUUID(), validationTick,
                        pos -> !level.getBlockState(pos).isAir()).attempted()
                        && vanishedJobs.progress(vanishedGolem.getUUID()).orElseThrow().validatedCandidateCount() == 1,
                "Invalidated target was accepted or revalidated repeatedly within one tick");
        vanishedJobs.sortOne(vanishedGolem.getUUID(), validationTick + 1,
                GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
        require(helper, !vanishedJobs.hasUnsubmittedTargets(vanishedGolem.getUUID())
                        && vanishedJobs.submitNextTarget(vanishedGolem.getUUID(), validationTick + 2).isEmpty()
                        && vanishedJobs.diagnostics(level.getGameTime()).committedTargets() == 0,
                "Invalidated target entered the commit queue");

        // Full storage still permits bounded planning, but the exact whole drop
        // is rejected and no target is submitted or committed.
        BlockPos fullTarget = helper.absolutePos(new BlockPos(4, 2, 2));
        helper.setBlock(new BlockPos(4, 2, 2), Blocks.OAK_PLANKS);
        CopperGolem fullGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, fullGolem != null, "Could not spawn a Golem for full-storage coverage");
        fullGolem.setNoAi(true);
        configureTriggerGolem(helper, fullGolem, null, GatheringStrategy.HAMMER_AREA,
                areaHammer(level, fullTarget, fullTarget));
        CompoundTag fullTag = CopperGolemData.readEntityTag(fullGolem);
        GatheringStorage.write(fullTag, List.of(new ItemStack(Items.STONE, 16)), level.registryAccess());
        CopperGolemData.writeEntityTag(fullGolem, fullTag);
        List<ItemStack> fullStorage = GatheringStorage.read(fullTag, level.registryAccess());
        List<ItemStack> oneDrop = List.of(new ItemStack(Items.COAL, 1));
        require(helper, GatheringStorage.totalCount(fullStorage) == 16
                        && !GatheringStorage.canStore(fullStorage, oneDrop),
                "Full-storage fixture does not consume the complete default capacity");
        GolemAreaJobManager fullJobs = new GolemAreaJobManager();
        require(helper, fullJobs.observeTriggerResult(fullGolem, level, fullTarget,
                        GatheringBlockBreaker.Result.BROKEN),
                "Full-storage fixture did not create its job");
        GatheringScanCursor.Bounds fullBounds = bounds(fullTarget, fullTarget);
        require(helper, fullJobs.scan(fullGolem.getUUID(), level, CopperGolemScanBudget.PER_GOLEM_LIMIT,
                        fullBounds, pos -> pos.equals(fullTarget)) == 1,
                "Full-storage scan exceeded its one-position fixture");
        long fullValidationTick = level.getGameTime() + 3;
        require(helper, fullJobs.validateOne(fullGolem.getUUID(), fullValidationTick, ignored -> true).attempted(),
                "Full-storage target was not validated once");
        fullJobs.sortOne(fullGolem.getUUID(), fullValidationTick + 1,
                GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
        require(helper, fullJobs.beginDropPlanning(fullGolem.getUUID(), 16, 16),
                "Full-storage job did not enter bounded drop planning");
        int[] dropResolutions = {0};
        long dropTick = fullValidationTick + 2;
        require(helper, fullJobs.planOneDrops(fullGolem.getUUID(), dropTick, ignored -> {
                    dropResolutions[0]++;
                    return java.util.Optional.of(oneDrop);
                })
                        && !fullJobs.planOneDrops(fullGolem.getUUID(), dropTick, ignored -> {
                            dropResolutions[0]++;
                            return java.util.Optional.of(oneDrop);
                        })
                        && dropResolutions[0] == 1
                        && fullJobs.dropPlanningComplete(fullGolem.getUUID())
                        && fullJobs.plannedDropTargets(fullGolem.getUUID()).isEmpty()
                        && fullJobs.submitNextTarget(fullGolem.getUUID(), dropTick + 1).isEmpty()
                        && fullJobs.diagnostics(level.getGameTime()).committedTargets() == 0,
                "Full storage caused repeated planning, partial drops, or an unauthorized target submission");

        // An enabled but unconfigured LLM supplies no usable target rule. Cache
        // misses are denied locally, never queued as remote decisions.
        BlockPos llmTarget = helper.absolutePos(new BlockPos(5, 2, 2));
        helper.setBlock(new BlockPos(5, 2, 2), Blocks.OAK_PLANKS);
        CopperGolem llmGolem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, llmGolem != null, "Could not spawn a Golem for unavailable-LLM coverage");
        llmGolem.setNoAi(true);
        configureTriggerGolem(helper, llmGolem, null, GatheringStrategy.HAMMER_AREA,
                areaHammer(level, llmTarget, llmTarget));
        CompoundTag llmTag = CopperGolemData.readEntityTag(llmGolem);
        GatheringLlmState.configure(llmTag, true, "allow only requested blocks");
        GolemLlmState.write(llmTag, new GolemLlmState.Config("", "", ""));
        CopperGolemData.writeEntityTag(llmGolem, llmTag);
        GolemAreaJobManager llmJobs = new GolemAreaJobManager();
        require(helper, llmJobs.observeTriggerResult(llmGolem, level, llmTarget,
                        GatheringBlockBreaker.Result.BROKEN)
                        && !llmJobs.targetRuleAllows(llmGolem.getUUID(), "minecraft:oak_planks", List.of()),
                "Unavailable LLM did not fail closed at area-job creation");
        GatheringScanCursor.Bounds llmBounds = bounds(llmTarget, llmTarget);
        require(helper, llmJobs.scan(llmGolem.getUUID(), level, CopperGolemScanBudget.PER_GOLEM_LIMIT,
                        llmBounds, pos -> pos.equals(llmTarget)) == 1,
                "Unavailable-LLM scan exceeded its one-position fixture");
        long llmValidationTick = level.getGameTime() + 5;
        var deniedByLlm = llmJobs.validateOne(llmGolem.getUUID(), llmValidationTick,
                pos -> llmJobs.targetRuleAllows(llmGolem.getUUID(), "minecraft:oak_planks", List.of()));
        require(helper, deniedByLlm.attempted() && deniedByLlm.acceptedCandidate().isEmpty()
                        && !llmJobs.validateOne(llmGolem.getUUID(), llmValidationTick,
                        pos -> llmJobs.targetRuleAllows(llmGolem.getUUID(), "minecraft:oak_planks", List.of())).attempted()
                        && llmJobs.progress(llmGolem.getUUID()).orElseThrow().candidateCount() == 1
                        && llmJobs.progress(llmGolem.getUUID()).orElseThrow().validatedCandidateCount() == 1
                        && llmJobs.diagnostics(level.getGameTime()).committedTargets() == 0,
                "Unavailable-LLM candidate was retried in one tick or submitted without a cached decision");

        unloadedJobs.clear();
        vanishedJobs.clear();
        fullJobs.clear();
        llmJobs.clear();
        unloadedGolem.discard();
        vanishedGolem.discard();
        fullGolem.discard();
        llmGolem.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void sharedControllerPressureKeepsBothWorkClassesBoundedAndFair(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int areaCount = GolemAreaJobManager.MAX_ACTIVE_JOBS;
        int ordinaryCount = areaCount;
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        CopperGolemController controller = new CopperGolemController(areaJobs);
        Set<UUID> areaIds = new HashSet<>();
        Set<UUID> ordinaryIds = new HashSet<>();
        Set<UUID> allIds = new HashSet<>();
        List<CopperGolem> golems = new ArrayList<>(areaCount + ordinaryCount);
        BlockPos trigger = helper.absolutePos(new BlockPos(5, 2, 5));
        ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        hammer.set(ExcavationDataComponents.AREA_SELECTION,
                AreaSelection.firstCorner(level.dimension(), trigger).withSecondCorner(trigger));

        for (int index = 0; index < areaCount + ordinaryCount; index++) {
            CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
            require(helper, golem != null, "Could not spawn a Golem for scheduler pressure coverage");
            BlockPos position = helper.absolutePos(new BlockPos(1 + index % 8, 2, 1 + index / 8));
            golem.setPos(position.getX() + .5D, position.getY(), position.getZ() + .5D);
            golems.add(golem);
            allIds.add(golem.getUUID());
            controller.track(golem);

            if (index < areaCount) {
                areaIds.add(golem.getUUID());
                CompoundTag tag = CopperGolemData.readEntityTag(golem);
                tag.putString(CopperGolemData.TAG_MODE, CopperGolemMode.GATHERING.id());
                tag.putBoolean(CopperGolemData.TAG_TRANSPORT_ENABLED, true);
                tag.putString(CopperGolemData.TAG_GATHERING_STRATEGY, GatheringStrategy.HAMMER_AREA.id());
                CopperGolemData.writeItemStack(tag, TOOL, hammer.copy(), level.registryAccess());
                CopperGolemData.writeEntityTag(golem, tag);
                require(helper, areaJobs.observeTriggerResult(golem, level, trigger,
                                GatheringBlockBreaker.Result.BROKEN),
                        "Area-work pressure fixture did not create all active jobs");
            } else {
                ordinaryIds.add(golem.getUUID());
            }
        }
        require(helper, areaJobs.diagnostics(level.getGameTime()).activeJobs() == areaCount,
                "Pressure fixture did not fill the bounded active area-job queue");

        Map<UUID, int[]> currentGrants = new HashMap<>();
        Set<UUID> validatedIds = new HashSet<>();
        Set<UUID> committedIds = new HashSet<>();
        AtomicBoolean workReady = new AtomicBoolean(true);
        CopperGolemBehavior behavior = new CopperGolemBehavior() {
            @Override public boolean shouldTrack(CopperGolem golem) { return allIds.contains(golem.getUUID()); }
            @Override public void tick(MinecraftServer server, ServerLevel currentLevel,
                                       CopperGolem golem, boolean shouldPruneBindings) { }
            @Override public Scheduling scheduling(ServerLevel currentLevel, CopperGolem golem) {
                UUID id = golem.getUUID();
                boolean ready = workReady.get();
                boolean ordinaryReady = ready && ordinaryIds.contains(id);
                boolean areaReady = ready && areaIds.contains(id);
                return new Scheduling(true, ordinaryReady || areaReady, ordinaryReady, areaReady);
            }
            @Override public TickResult tickScheduled(MinecraftServer server, ServerLevel currentLevel,
                    CopperGolem golem, boolean shouldPruneBindings, int ordinaryBudget, int areaBudget,
                    boolean validationCredit, boolean commitCredit) {
                UUID id = golem.getUUID();
                currentGrants.put(id, new int[]{ordinaryBudget, areaBudget});
                if (validationCredit) validatedIds.add(id);
                if (commitCredit) committedIds.add(id);
                return new TickResult(ordinaryBudget + areaBudget);
            }
        };

        for (int tick = 0; tick < 4; tick++) {
            currentGrants.clear();
            controller.tick(level.getServer(), behavior);
            CopperGolemController.Diagnostics diagnostics = controller.diagnostics();
            require(helper, diagnostics.tracked() == areaCount + ordinaryCount
                            && diagnostics.ticked() == areaCount + ordinaryCount
                            && diagnostics.activeAreaJobs() == areaCount,
                    "Controller pressure tick lost a Golem or active area job");
            require(helper, diagnostics.ordinaryScanCreditsGranted() >= CopperGolemScanBudget.CLASS_RESERVATION
                            && diagnostics.areaScanCreditsGranted() >= CopperGolemScanBudget.CLASS_RESERVATION
                            && diagnostics.ordinaryScanCreditsGranted() + diagnostics.areaScanCreditsGranted()
                                    <= CopperGolemScanBudget.SERVER_LIMIT,
                    "Shared pressure exceeded global scan limits or failed a class reservation");
            require(helper, diagnostics.scanPositionsInspected()
                            == diagnostics.ordinaryScanCreditsGranted() + diagnostics.areaScanCreditsGranted()
                            && diagnostics.scanPositionsInspected() <= CopperGolemScanBudget.SERVER_LIMIT,
                    "Per-tick work exceeded the grants recorded by the controller");
            require(helper, diagnostics.costlyValidationCreditsGranted()
                            == GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK
                            && diagnostics.extraCommitCreditsGranted()
                                    == GolemAreaJobManager.MAX_EXTRA_TARGET_COMMITS_PER_SERVER_TICK,
                    "Validation or commit allocation exceeded its global credit pool");
            for (Map.Entry<UUID, int[]> entry : currentGrants.entrySet()) {
                int[] grants = entry.getValue();
                require(helper, grants[0] + grants[1] <= CopperGolemScanBudget.PER_GOLEM_LIMIT,
                        "One Golem received more than its combined per-tick scan allowance");
                if (tick < 2) {
                    int classIndex = areaIds.contains(entry.getKey()) ? 1 : 0;
                    require(helper, grants[classIndex] > 0,
                            "Round-robin scan scheduling starved a ready work class");
                }
            }
        }
        require(helper, validatedIds.size() == allIds.size(),
                "Costly validation scheduling did not service all Golems within four ticks");
        require(helper, committedIds.size() == areaIds.size(),
                "Area commit scheduling did not service all active jobs within four ticks");

        workReady.set(false);
        currentGrants.clear();
        controller.tick(level.getServer(), behavior);
        CopperGolemController.Diagnostics idleDiagnostics = controller.diagnostics();
        require(helper, idleDiagnostics.ordinaryScanCreditsGranted() == 0
                        && idleDiagnostics.areaScanCreditsGranted() == 0
                        && idleDiagnostics.scanPositionsInspected() == 0,
                "Idle Golems consumed scan work without any ready gathering task");
        require(helper, idleDiagnostics.costlyValidationCreditsGranted() == 0
                        && idleDiagnostics.extraCommitCreditsGranted() == 0,
                "Idle Golems consumed costly validation or commit work without ready tasks");

        controller.clear();
        for (CopperGolem golem : golems) golem.discard();
        helper.succeed();
    }

    private static void configureTriggerGolem(
            GameTestHelper helper,
            CopperGolem golem,
            ServerPlayer operator,
            GatheringStrategy strategy,
            ItemStack tool
    ) {
        if (operator != null) {
            GatheringOperator.remember(golem, operator);
        }
        var level = helper.getLevel();
        var tag = CopperGolemData.readEntityTag(golem);
        CopperGolemData.migrate(tag);
        tag.putString(CopperGolemData.TAG_MODE, CopperGolemMode.GATHERING.id());
        tag.putBoolean(CopperGolemData.TAG_TRANSPORT_ENABLED, true);
        tag.putString(CopperGolemData.TAG_GATHERING_STRATEGY, strategy.id());
        CopperGolemData.writeItemStack(tag, TOOL, tool, level.registryAccess());
        CopperGolemData.writeItemStack(tag, STORAGE, ItemStack.EMPTY, level.registryAccess());
        CopperGolemFuelService.writeFuelStack(tag, new ItemStack(Items.COAL), level);
        CopperGolemData.writeEntityTag(golem, tag);
    }

    private static ItemStack areaHammer(ServerLevel level, BlockPos first, BlockPos second) {
        ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        hammer.set(ExcavationDataComponents.AREA_SELECTION, AreaSelection.firstCorner(level.dimension(), first)
                .withSecondCorner(second));
        return hammer;
    }

    private static GatheringScanCursor.Bounds bounds(BlockPos first, BlockPos second) {
        BlockPos min = BlockPos.min(first, second);
        BlockPos max = BlockPos.max(first, second);
        return new GatheringScanCursor.Bounds(min.getX(), min.getY(), min.getZ(),
                max.getX(), max.getY(), max.getZ());
    }

    private static boolean breakTrigger(
            GameTestHelper helper,
            DefaultGatheringWorldOperations operations,
            CopperGolem golem,
            BlockPos target
    ) {
        ServerLevel level = helper.getLevel();
        for (int tick = 0; tick < 200 && !level.getBlockState(target).isAir(); tick++) {
            operations.tickTarget(golem, level, CopperGolemData.readEntityTag(golem), target);
        }
        return level.getBlockState(target).isAir();
    }

    @GameTest(maxTicks = 40)
    public void hammerHarvestUsesOneTargetTransactionAndHonoursHammerTags(GameTestHelper helper) {
        CopperGolem golem = CopperGolemDirectInteractionGameTest.spawnCopperGolem(helper);
        require(helper, golem != null, "Could not spawn a Copper Golem for hammer harvesting");
        ServerLevel level = helper.getLevel();
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        BlockPos targetRelative = new BlockPos(3, 2, 3);
        BlockPos neighbourRelative = targetRelative.offset(1, 0, 0);
        BlockPos target = helper.absolutePos(targetRelative);
        helper.setBlock(targetRelative, Blocks.OAK_PLANKS);
        helper.setBlock(neighbourRelative, Blocks.OAK_PLANKS);

        ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
        AreaSelection selection = AreaSelection.firstCorner(Level.OVERWORLD, new BlockPos(8, 65, 8));
        hammer.set(ExcavationDataComponents.AREA_SELECTION, selection);
        var efficiency = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.EFFICIENCY);
        EnchantmentHelper.updateEnchantments(hammer, enchantments -> enchantments.set(efficiency, 3));
        require(helper, GatheringDrops.resolve(golem, level, target, Blocks.OAK_PLANKS.defaultBlockState(), hammer).isPresent(),
                "A hammer rejected an eligible planks target");
        require(helper, GatheringDrops.resolve(golem, level, target, Blocks.GLASS.defaultBlockState(), hammer).isEmpty(),
                "A hammer accepted a block outside Totem Excavation's mining tag");

        var tag = CopperGolemData.readEntityTag(golem);
        CopperGolemData.writeItemStack(tag, TOOL, hammer, level.registryAccess());
        CopperGolemData.writeItemStack(tag, STORAGE, ItemStack.EMPTY, level.registryAccess());
        CopperGolemFuelService.writeFuelStack(tag, new ItemStack(Items.COAL), level);
        CopperGolemData.writeEntityTag(golem, tag);

        try {
            require(helper, !ExcavationSessions.isHarvesting(operator),
                    "Copper Golem started a player hammer session before its own transaction");
            GatheringBlockBreaker.Result result = GatheringBlockBreaker.breakTarget(golem, level, operator, target);
            require(helper, result == GatheringBlockBreaker.Result.BROKEN,
                    "Authorised Copper Golem hammer harvest was rejected: " + result);
            require(helper, level.getBlockState(target).isAir(), "Hammer harvest did not remove exactly its target block");
            require(helper, level.getBlockState(helper.absolutePos(neighbourRelative)).is(Blocks.OAK_PLANKS),
                    "Hammer harvest escaped the Copper Golem's one-target transaction");
            var after = CopperGolemData.readEntityTag(golem);
            ItemStack storedHammer = CopperGolemData.readItemStack(after, TOOL, level.registryAccess());
            ItemStack storage = CopperGolemData.readItemStack(after, STORAGE, level.registryAccess());
            require(helper, storedHammer.getDamageValue() > hammer.getDamageValue(),
                    "Successful hammer harvest did not apply durability");
            require(helper, selection.equals(storedHammer.get(ExcavationDataComponents.AREA_SELECTION)),
                    "Hammer harvest changed the stored player-owned selection Component");
            require(helper, EnchantmentHelper.getItemEnchantmentLevel(efficiency, storedHammer) == 3,
                    "Hammer harvest lost the stored efficiency enchantment");
            require(helper, !ExcavationSessions.isHarvesting(operator),
                    "Copper Golem hammer harvesting entered a player excavation session");
            require(helper, storage.is(Blocks.OAK_PLANKS.asItem()) && storage.getCount() == 1,
                    "Hammer drops were not committed to Copper Golem storage exactly once");
            require(helper, CopperGolemFuelService.readFuelStack(after, level).isEmpty()
                            || after.getIntOr(CopperGolemData.TAG_FUEL_TICKS, 0) > 0,
                    "Successful hammer harvest did not consume or convert its fuel");
            helper.succeed();
        } finally {
            operator.discard();
        }
    }

    private static Item item(String id) {
        Item value = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
        if (value == null) {
            throw new IllegalStateException("Missing registered item " + id);
        }
        return value;
    }

    private static void require(GameTestHelper helper, boolean condition, String message) {
        if (!condition) {
            throw helper.assertionException(message);
        }
    }
}
