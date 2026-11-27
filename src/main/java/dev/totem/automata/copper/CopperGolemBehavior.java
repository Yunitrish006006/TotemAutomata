package dev.totem.automata.copper;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.golem.CopperGolem;

/** Module-owned behavior supplied to the generic Copper Golem controller. */
public interface CopperGolemBehavior {
    boolean shouldTrack(CopperGolem golem);

    void tick(MinecraftServer server, ServerLevel level, CopperGolem golem, boolean shouldPruneBindings);

    /** True only when this tick can consume lightweight gathering scan work. */
    default boolean needsScanBudget(CopperGolem golem) {
        return false;
    }

    /** Computes scheduler eligibility once for a loaded Golem. */
    default Scheduling scheduling(ServerLevel level, CopperGolem golem) {
        boolean shouldTick = shouldTrack(golem);
        boolean needsScan = shouldTick && needsScanBudget(golem);
        return new Scheduling(shouldTick, needsScan, needsScan, false);
    }

    /** Budget-aware controller seam; legacy test behaviors keep the original callback. */
    default void tick(
            MinecraftServer server,
            ServerLevel level,
            CopperGolem golem,
            boolean shouldPruneBindings,
            int scanBudget
    ) {
        tick(server, level, golem, shouldPruneBindings);
    }

    /** Budget-aware tick result used for deterministic controller diagnostics. */
    default TickResult tickScheduled(
            MinecraftServer server,
            ServerLevel level,
            CopperGolem golem,
            boolean shouldPruneBindings,
            int scanBudget
    ) {
        tick(server, level, golem, shouldPruneBindings, scanBudget);
        return TickResult.NONE;
    }

    /** Separate bounded credit for expensive gathering validation shared by all work classes. */
    default TickResult tickScheduled(
            MinecraftServer server,
            ServerLevel level,
            CopperGolem golem,
            boolean shouldPruneBindings,
            int scanBudget,
            boolean costlyValidationCredit
    ) {
        return tickScheduled(server, level, golem, shouldPruneBindings, scanBudget);
    }

    /** Separate round-robin credit for one extra area target commit. */
    default TickResult tickScheduled(
            MinecraftServer server,
            ServerLevel level,
            CopperGolem golem,
            boolean shouldPruneBindings,
            int scanBudget,
            boolean costlyValidationCredit,
            boolean extraTargetCommitCredit
    ) {
        return tickScheduled(server, level, golem, shouldPruneBindings, scanBudget, costlyValidationCredit);
    }

    /** Separate scan grants retain ordinary-work and area-discovery reservations. */
    default TickResult tickScheduled(
            MinecraftServer server,
            ServerLevel level,
            CopperGolem golem,
            boolean shouldPruneBindings,
            int ordinaryScanBudget,
            int areaScanBudget,
            boolean costlyValidationCredit,
            boolean extraTargetCommitCredit
    ) {
        return tickScheduled(server, level, golem, shouldPruneBindings,
                ordinaryScanBudget + areaScanBudget, costlyValidationCredit, extraTargetCommitCredit);
    }

    record Scheduling(boolean shouldTick, boolean needsScanBudget,
                      boolean needsOrdinaryScanBudget, boolean needsAreaScanBudget) {
        public Scheduling(boolean shouldTick, boolean needsScanBudget) {
            this(shouldTick, needsScanBudget, needsScanBudget, false);
        }
    }
    record TickResult(int scanPositionsInspected) {
        public static final TickResult NONE = new TickResult(0);

        public TickResult {
            if (scanPositionsInspected < 0) {
                throw new IllegalArgumentException("negative scan inspection count");
            }
        }
    }
}
