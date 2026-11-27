package dev.totem.automata.copper;

import dev.totem.excavation.component.AreaSelection;
import dev.totem.excavation.component.ExcavationDataComponents;
import dev.totem.excavation.registry.ExcavationItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.golem.CopperGolem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Dedicated-server benchmark for the actual bounded area-job planner and controller. */
public final class CopperGolemHammerAreaBenchmark implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("TotemAutomataAreaBenchmark");
    private static final String ENABLED_ENV = "TOTEM_AUTOMATA_AREA_BENCHMARK_ENABLED";
    private static final String MAX_VOLUME_ENV = "TOTEM_AUTOMATA_AREA_BENCHMARK_MAX_VOLUME";
    private static final int STANDARD_GOLEM_COUNT = 32;
    private static final int STANDARD_SELECTION_VOLUME = 4_096;
    private static final int STANDARD_CHEAP_CANDIDATES = 128;
    private static final int MAX_VOLUME_GOLEM_COUNT = 1;
    private static final int MAX_SELECTION_VOLUME = 262_144;
    private static final int MAX_VOLUME_CANDIDATES = GolemAreaJobManager.MAX_RETAINED_CANDIDATES;
    private static final int MAX_VOLUME_EFFICIENCY_LEVEL = 20;
    private static final int WARMUP_TICKS = 1_200;
    private static final int MEASUREMENT_TICKS = 1_200;
    private static final int MEASUREMENTS = 5;
    private static final String BENCHMARK_MARKER = "totem_automata_hammer_area_benchmark_fixture";

    private BenchmarkRun run;
    private long tickStartNanos;
    private boolean setupPending;
    private boolean maxVolumeProbe;

    @Override
    public void onInitialize() {
        if (!"true".equalsIgnoreCase(System.getenv(ENABLED_ENV))) return;
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerTickEvents.START_SERVER_TICK.register(server -> tickStartNanos = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    private void start(MinecraftServer server) {
        maxVolumeProbe = "true".equalsIgnoreCase(System.getenv(MAX_VOLUME_ENV));
        run = new BenchmarkRun(server, server.overworld());
        setupPending = true;
    }

    private void tick(MinecraftServer server) {
        if (setupPending) {
            setupPending = false;
            try {
                if (!run.setup()) {
                    setupPending = true;
                    return;
                }
                LOGGER.info("Hammer-area dedicated-server benchmark started: {} golems, {} positions, {} candidates; "
                                + "planner scans do not load chunks; {} benchmark fixture chunk tickets are held.",
                        run.golemCount(), run.selectionVolume(), run.cheapCandidateCount(), run.fixtureTicketCount());
            } catch (RuntimeException exception) {
                LOGGER.error("Hammer-area benchmark setup failed", exception);
                run.cleanup();
                server.halt(false);
                return;
            }
        }
        if (run == null || run.phase == Phase.DONE) return;
        run.tick(server, Math.max(0, System.nanoTime() - tickStartNanos));
    }

    private final class BenchmarkRun {
        private final MinecraftServer server;
        private final ServerLevel level;
        private final GolemAreaJobManager jobs = new GolemAreaJobManager();
        private final CopperGolemController controller = new CopperGolemController(jobs);
        private final List<CopperGolem> golems = new ArrayList<>(golemCount());
        private final Map<UUID, Long> cycleStartTicks = new HashMap<>();
        private final List<Long> queueDelays = new ArrayList<>();
        private final List<Long> idleSamples = new ArrayList<>(measurementCount() * MEASUREMENT_TICKS);
        private final List<Long> loadedSamples = new ArrayList<>(measurementCount() * MEASUREMENT_TICKS);
        private final List<ChunkPos> fixtureTickets = new ArrayList<>();
        private GatheringScanCursor.Bounds bounds;
        private BlockPos trigger;
        private BenchmarkBehavior behavior;
        private Phase phase = Phase.NOT_STARTED;
        private int phaseTicks;
        private long maxUsedMemoryBytes;
        private long initialJobStartTick;
        private long initialJobStartNanos;
        private long firstJobCompletionTicks;
        private long firstJobCompletionNanos;

        private int golemCount() { return maxVolumeProbe ? MAX_VOLUME_GOLEM_COUNT : STANDARD_GOLEM_COUNT; }
        private int selectionVolume() { return maxVolumeProbe ? MAX_SELECTION_VOLUME : STANDARD_SELECTION_VOLUME; }
        private int cheapCandidateCount() { return maxVolumeProbe ? MAX_VOLUME_CANDIDATES : STANDARD_CHEAP_CANDIDATES; }
        private int measurementCount() { return maxVolumeProbe ? 1 : MEASUREMENTS; }
        private int fixtureTicketCount() { return maxVolumeProbe ? 16 : 1; }
        private boolean isMaxVolumeProbe() { return CopperGolemHammerAreaBenchmark.this.maxVolumeProbe; }

        private BenchmarkRun(MinecraftServer server, ServerLevel level) {
            this.server = server;
            this.level = level;
        }

        private boolean setup() {
            if (fixtureTickets.isEmpty()) {
                int chunksPerAxis = maxVolumeProbe ? 4 : 1;
                for (int chunkX = 0; chunkX < chunksPerAxis; chunkX++) {
                    for (int chunkZ = 0; chunkZ < chunksPerAxis; chunkZ++) {
                        ChunkPos chunk = new ChunkPos(chunkX, chunkZ);
                        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING, chunk, 0);
                        fixtureTickets.add(chunk);
                    }
                }
            }
            for (ChunkPos chunk : fixtureTickets) {
                if (level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) == null) return false;
            }
            int minX = 0;
            int minZ = 0;
            int minY = Math.max(level.getMinY(), Math.min(64, level.getMaxY() - (maxVolumeProbe ? 64 : 16)));
            int side = maxVolumeProbe ? 64 : 16;
            bounds = new GatheringScanCursor.Bounds(minX, minY, minZ,
                    minX + side - 1, minY + side - 1, minZ + side - 1);
            trigger = bounds.topDownPositionAt(0);
            level.getEntitiesOfClass(CopperGolem.class,
                    new AABB(minX, minY, minZ, minX + 16, minY + 16, minZ + 16),
                    golem -> CopperGolemData.readEntityTag(golem).getBooleanOr(BENCHMARK_MARKER, false))
                    .forEach(CopperGolem::discard);

            for (int index = 0; index < selectionVolume(); index++) {
                if (!level.hasChunkAt(bounds.topDownPositionAt(index))) {
                    throw new IllegalStateException("Benchmark area is not fully loaded; refusing force-load at index " + index);
                }
            }
            for (int index = 0; index < selectionVolume(); index += selectionVolume() / cheapCandidateCount()) {
                level.setBlock(bounds.topDownPositionAt(index), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            }

            AreaSelection selection = AreaSelection.firstCorner(level.dimension(),
                    new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()))
                    .withSecondCorner(new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
            ItemStack hammer = new ItemStack(ExcavationItems.NETHERITE_HAMMER);
            if (maxVolumeProbe) {
                hammer.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                        .getOrThrow(Enchantments.EFFICIENCY), MAX_VOLUME_EFFICIENCY_LEVEL);
            }
            hammer.set(ExcavationDataComponents.AREA_SELECTION, selection);
            behavior = new BenchmarkBehavior(this);

            EntityType<?> golemType = BuiltInRegistries.ENTITY_TYPE.getValue(
                    Identifier.fromNamespaceAndPath("minecraft", "copper_golem"));
            if (golemType == null) throw new IllegalStateException("Vanilla Copper Golem type is missing");
            for (int index = 0; index < golemCount(); index++) {
                Entity entity = golemType.create(level, EntitySpawnReason.COMMAND);
                if (!(entity instanceof CopperGolem golem)) {
                    throw new IllegalStateException("Could not create Copper Golem " + index);
                }
                golem.setNoAi(true);
                golem.setPos(minX + 1 + (index % 8) * 2 + .5D,
                        minY + 1, minZ + 1 + (index / 8) * 3 + .5D);
                configure(golem, hammer);
                if (!startJob(golem)) throw new IllegalStateException("Could not create area job " + index);
                setInactiveMode(golem);
                if (!level.addFreshEntity(golem)) throw new IllegalStateException("Could not add Copper Golem " + index);
                golems.add(golem);
                controller.track(golem);
                cycleStartTicks.put(golem.getUUID(), (long) server.getTickCount());
            }
            if (jobs.diagnostics(level.getGameTime()).activeJobs() != golemCount()) {
                throw new IllegalStateException("The benchmark did not seed the expected active area jobs");
            }
            phase = Phase.IDLE_WARMUP;
            return true;
        }

        private void configure(CopperGolem golem, ItemStack hammer) {
            CompoundTag tag = CopperGolemData.readEntityTag(golem);
            CopperGolemData.migrate(tag);
            tag.putBoolean(BENCHMARK_MARKER, true);
            tag.putString(CopperGolemData.TAG_MODE, CopperGolemMode.GATHERING.id());
            tag.putBoolean(CopperGolemData.TAG_TRANSPORT_ENABLED, true);
            tag.putString(CopperGolemData.TAG_GATHERING_STRATEGY, GatheringStrategy.HAMMER_AREA.id());
            GatheringConfiguration.setCorner(tag, level.dimension(),
                    new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()), false);
            GatheringConfiguration.setCorner(tag, level.dimension(),
                    new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()), true);
            GatheringConfiguration.toggleManualTarget(tag, "minecraft:oak_planks");
            CopperGolemData.writeItemStack(tag, "totem_automata_gathering_tool_stack", hammer.copy(), level.registryAccess());
            CopperGolemData.writeItemStack(tag, "totem_automata_gathering_storage_stack", ItemStack.EMPTY, level.registryAccess());
            CopperGolemFuelService.writeFuelStack(tag, new ItemStack(Items.COAL), level);
            CopperGolemData.writeEntityTag(golem, tag);
        }

        private boolean startJob(CopperGolem golem) {
            CompoundTag tag = CopperGolemData.readEntityTag(golem);
            tag.putString(CopperGolemData.TAG_MODE, CopperGolemMode.GATHERING.id());
            CopperGolemData.writeEntityTag(golem, tag);
            return jobs.observeTriggerResult(golem, level, trigger, GatheringBlockBreaker.Result.BROKEN);
        }

        private void setInactiveMode(CopperGolem golem) {
            CompoundTag tag = CopperGolemData.readEntityTag(golem);
            tag.putString(CopperGolemData.TAG_MODE, CopperGolemMode.SORTING.id());
            CopperGolemData.writeEntityTag(golem, tag);
        }

        private void tick(MinecraftServer server, long elapsedNanos) {
            controller.tick(server, behavior);
            if (phase == Phase.NOT_STARTED || phase == Phase.DONE) return;

            phaseTicks++;
            long usedMemory = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            if (phase == Phase.IDLE_MEASURE) idleSamples.add(elapsedNanos);
            if (phase == Phase.LOADED_MEASURE) {
                loadedSamples.add(elapsedNanos);
                maxUsedMemoryBytes = Math.max(maxUsedMemoryBytes, usedMemory);
            }
            if (phase == Phase.MAX_VOLUME_DRAIN) {
                maxUsedMemoryBytes = Math.max(maxUsedMemoryBytes, usedMemory);
            }
            if (phase == Phase.LOADED_WARMUP || phase == Phase.LOADED_MEASURE
                    || phase == Phase.MAX_VOLUME_DRAIN) {
                verifyWorkloadAndBudgets();
                if (phase == Phase.DONE) return;
            }
            if (phase == Phase.MAX_VOLUME_DRAIN && firstJobCompletionTicks > 0) {
                finish();
                return;
            }
            if (phaseTicks >= ticksForPhase(phase)) advancePhase();
        }

        private void verifyWorkloadAndBudgets() {
            CopperGolemController.Diagnostics diagnostics = controller.diagnostics();
            if (diagnostics.activeAreaJobs() != golemCount()
                    || diagnostics.scanPositionsInspected() > CopperGolemScanBudget.SERVER_LIMIT
                    || diagnostics.ordinaryScanCreditsGranted() + diagnostics.areaScanCreditsGranted()
                            > CopperGolemScanBudget.SERVER_LIMIT) {
                abort("The live run exceeded its active-job or scan budget: " + diagnostics);
                return;
            }
            for (CopperGolem golem : golems) {
                GolemAreaJobManager.JobProgress progress = jobs.progress(golem.getUUID()).orElse(null);
                if (progress == null || progress.selectionPositions() != selectionVolume()
                        || (progress.scannedPositions() == selectionVolume()
                                && progress.candidateCount() != cheapCandidateCount())) {
                    abort("A live job did not retain the configured selection volume and candidate count");
                    return;
                }
            }
        }

        private void advancePhase() {
            phaseTicks = 0;
            switch (phase) {
                case IDLE_WARMUP -> enter(Phase.IDLE_MEASURE);
                case IDLE_MEASURE -> {
                    if (idleSamples.size() == measurementCount() * MEASUREMENT_TICKS) {
                        behavior.workReady = true;
                        // The max-volume scan cannot validate candidates before discovery completes,
                        // but count from the job's actual start for its end-to-end throughput scope.
                        behavior.collectMeasuredThroughput = maxVolumeProbe;
                        initialJobStartTick = server.getTickCount();
                        initialJobStartNanos = System.nanoTime();
                        cycleStartTicks.replaceAll((ignored, value) -> (long) server.getTickCount());
                        enter(Phase.LOADED_WARMUP);
                        LOGGER.info("Idle measurements complete; starting loaded area-planning warmup.");
                    }
                }
                case LOADED_WARMUP -> {
                    behavior.collectMeasuredThroughput = true;
                    enter(Phase.LOADED_MEASURE);
                }
                case LOADED_MEASURE -> {
                    if (loadedSamples.size() == measurementCount() * MEASUREMENT_TICKS) {
                        if (maxVolumeProbe) enter(Phase.MAX_VOLUME_DRAIN);
                        else finish();
                    }
                }
                case MAX_VOLUME_DRAIN -> {
                    if (firstJobCompletionTicks > 0) finish();
                }
                default -> { }
            }
        }

        private void enter(Phase next) {
            phase = next;
            phaseTicks = 0;
        }

        private int ticksForPhase(Phase phase) {
            return switch (phase) {
                case IDLE_WARMUP, LOADED_WARMUP -> WARMUP_TICKS;
                case IDLE_MEASURE, LOADED_MEASURE -> MEASUREMENT_TICKS;
                default -> Integer.MAX_VALUE;
            };
        }

        private void finish() {
            long idleP50 = percentile(idleSamples, .50);
            long idleP95 = percentile(idleSamples, .95);
            long idleP99 = percentile(idleSamples, .99);
            long loadedP50 = percentile(loadedSamples, .50);
            long loadedP95 = percentile(loadedSamples, .95);
            long loadedP99 = percentile(loadedSamples, .99);
            double overheadP95Millis = (loadedP95 - idleP95) / 1_000_000.0;
            double loadedMeasuredSeconds = loadedSamples.stream().mapToLong(Long::longValue).sum() / 1_000_000_000.0;
            double fullJobElapsedSeconds = firstJobCompletionNanos / 1_000_000_000.0;
            double throughputSeconds = maxVolumeProbe ? fullJobElapsedSeconds : loadedMeasuredSeconds;
            double validationThroughput = throughputSeconds == 0 ? 0
                    : behavior.validatedCandidates / throughputSeconds;
            double cycleThroughput = throughputSeconds == 0
                    ? 0 : behavior.completedCycles / throughputSeconds;
            boolean passes = overheadP95Millis <= 2.5 && loadedP99 <= 50_000_000L;
            String report = String.format(Locale.ROOT,
                    "{\n  \"timestamp\": \"%s\",\n  \"golems\": %d,\n  \"fixtureChunkTickets\": %d,\n  \"syntheticEfficiencyLevel\": %d,\n  \"selectionVolume\": %d,\n  \"cheapCandidates\": %d,\n  \"warmupTicksPerCondition\": %d,\n  \"measuredTicksPerCondition\": %d,\n  \"idleTickMillis\": {\"p50\": %.4f, \"p95\": %.4f, \"p99\": %.4f},\n  \"loadedTickMillis\": {\"p50\": %.4f, \"p95\": %.4f, \"p99\": %.4f},\n  \"areaPlanningP95OverheadMillis\": %.4f,\n  \"queueDelaySamples\": %d,\n  \"queueDelayTicks\": {\"p50\": %.1f, \"p95\": %.1f, \"p99\": %.1f},\n  \"queueDelayIncludesLoadedWarmup\": true,\n  \"maxUsedMemoryBytes\": %d,\n  \"throughputScope\": \"%s\",\n  \"validatedCandidatesPerSecond\": %.2f,\n  \"completedPlanningCycles\": %d,\n  \"planningCyclesPerSecond\": %.3f,\n  \"firstJobCompletionTicks\": %d,\n  \"firstJobCompletionSeconds\": %.3f,\n  \"passes\": %s\n}\n",
                    Instant.now(), golemCount(), fixtureTicketCount(),
                    maxVolumeProbe ? MAX_VOLUME_EFFICIENCY_LEVEL : 0, selectionVolume(), cheapCandidateCount(),
                    WARMUP_TICKS, measurementCount() * MEASUREMENT_TICKS,
                    idleP50 / 1_000_000.0, idleP95 / 1_000_000.0, idleP99 / 1_000_000.0,
                    loadedP50 / 1_000_000.0, loadedP95 / 1_000_000.0, loadedP99 / 1_000_000.0,
                    overheadP95Millis, queueDelays.size(), (double) percentile(queueDelays, .50),
                    (double) percentile(queueDelays, .95), (double) percentile(queueDelays, .99),
                    maxUsedMemoryBytes, maxVolumeProbe ? "first_job_elapsed" : "loaded_measurement",
                    validationThroughput, behavior.completedCycles, cycleThroughput,
                    firstJobCompletionTicks, fullJobElapsedSeconds, passes);
            String reportDirectory = System.getenv("TOTEM_AUTOMATA_AREA_BENCHMARK_REPORT_DIR");
            String reportName = maxVolumeProbe
                    ? "hammer-area-max-volume-report.json" : "hammer-area-benchmark.json";
            Path reportPath = Path.of(reportDirectory == null || reportDirectory.isBlank()
                    ? System.getProperty("user.dir") : reportDirectory, reportName);
            try {
                Files.writeString(reportPath, report);
            } catch (IOException exception) {
                abort("Could not write benchmark report at " + reportPath + ": " + exception);
                return;
            }
            LOGGER.info("Hammer-area benchmark report: {}\n{}", reportPath, report);
            cleanup();
            if (!passes) LOGGER.error("Hammer-area performance gates failed; inspect the report before tuning budgets.");
            else LOGGER.info("Hammer-area performance gates passed.");
            server.halt(false);
        }

        private void abort(String message) {
            if (phase == Phase.DONE) return;
            phase = Phase.DONE;
            LOGGER.error("Hammer-area benchmark aborted: {}", message);
            cleanup();
            server.halt(false);
        }

        private void cleanup() {
            controller.clear();
            for (CopperGolem golem : golems) golem.discard();
            for (ChunkPos chunk : fixtureTickets) {
                level.getChunkSource().removeTicketWithRadius(TicketType.PLAYER_LOADING, chunk, 0);
            }
            fixtureTickets.clear();
        }
    }

    private final class BenchmarkBehavior implements CopperGolemBehavior {
        private final BenchmarkRun owner;
        private boolean workReady;
        private boolean collectMeasuredThroughput;
        private long validatedCandidates;
        private long completedCycles;
        private final Map<UUID, Boolean> sawFirstCandidate = new HashMap<>();

        private BenchmarkBehavior(BenchmarkRun owner) {
            this.owner = owner;
        }

        @Override public boolean shouldTrack(CopperGolem golem) { return true; }
        @Override public void tick(MinecraftServer server, ServerLevel level, CopperGolem golem,
                                   boolean shouldPruneBindings) { }

        @Override
        public Scheduling scheduling(ServerLevel level, CopperGolem golem) {
            boolean ready = workReady && owner.jobs.hasJob(golem.getUUID());
            return new Scheduling(true, ready, false, ready);
        }

        @Override
        public TickResult tickScheduled(MinecraftServer server, ServerLevel level, CopperGolem golem,
                                        boolean shouldPruneBindings, int ordinaryBudget, int areaBudget,
                                        boolean validationCredit, boolean commitCredit) {
            UUID id = golem.getUUID();
            int inspected = owner.jobs.scan(id, level, areaBudget, owner.bounds,
                    pos -> level.getBlockState(pos).is(Blocks.OAK_PLANKS));
            if (validationCredit) {
                Optional<BlockPos> candidate = owner.jobs.nextValidationCandidate(id);
                if (candidate.isPresent()) {
                    var result = owner.jobs.validateOne(id, level.getGameTime(),
                            pos -> level.getBlockState(pos).is(Blocks.OAK_PLANKS), ignored -> false);
                    if (result.attempted()) {
                        if (collectMeasuredThroughput) validatedCandidates++;
                        if (!sawFirstCandidate.getOrDefault(id, false)) {
                            sawFirstCandidate.put(id, true);
                            owner.queueDelays.add(Math.max(0L, server.getTickCount()
                                    - owner.cycleStartTicks.getOrDefault(id, (long) server.getTickCount())));
                        }
                    }
                }
            }
            owner.jobs.sortOne(id, level.getGameTime(), GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
            if (owner.jobs.sortComplete(id) && !owner.jobs.dropPlanningComplete(id)) {
                owner.jobs.beginDropPlanning(id, 0, 16);
                if (validationCredit && owner.jobs.hasPendingDropPlanning(id)) {
                    owner.jobs.planOneDrops(id, level.getGameTime(), ignored ->
                            Optional.of(List.of(new ItemStack(Items.OAK_PLANKS))));
                }
            }
            if (owner.jobs.dropPlanningComplete(id) && commitCredit) {
                owner.jobs.grantExtraCommitCredit(id, level.getGameTime(), true);
                owner.jobs.submitNextTarget(id, level.getGameTime()).ifPresent(target -> {
                    if (owner.jobs.claimExtraCommit(id, target.position(), level.getGameTime())) {
                        owner.jobs.finishInFlightTarget(id, target.position(), true);
                    }
                });
            }
            if (workReady && !owner.jobs.hasJob(id)) {
                boolean completed = owner.jobs.progress(id)
                        .map(progress -> "completed".equals(progress.phase())).orElse(false);
                if (completed && owner.isMaxVolumeProbe() && owner.firstJobCompletionTicks == 0) {
                    owner.firstJobCompletionTicks = Math.max(1L,
                            server.getTickCount() - owner.initialJobStartTick);
                    owner.firstJobCompletionNanos = Math.max(1L,
                            System.nanoTime() - owner.initialJobStartNanos);
                }
                if (owner.startJob(golem)) {
                    owner.setInactiveMode(golem);
                    owner.cycleStartTicks.put(id, (long) server.getTickCount());
                    sawFirstCandidate.put(id, false);
                    if (completed && collectMeasuredThroughput) completedCycles++;
                }
            }
            return new TickResult(inspected);
        }
    }

    private static long percentile(List<Long> samples, double percentile) {
        if (samples.isEmpty()) return 0;
        List<Long> sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.naturalOrder());
        int index = Math.max(0, (int) Math.ceil(percentile * sorted.size()) - 1);
        return sorted.get(Math.min(index, sorted.size() - 1));
    }

    private enum Phase {
        NOT_STARTED, IDLE_WARMUP, IDLE_MEASURE, LOADED_WARMUP, LOADED_MEASURE, MAX_VOLUME_DRAIN, DONE
    }
}
