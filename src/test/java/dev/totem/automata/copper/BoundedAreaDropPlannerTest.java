package dev.totem.automata.copper;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import dev.totem.automata.network.CopperGolemAreaJobStatusPayload;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoundedAreaDropPlannerTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistryAccess.Frozen builtInLookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        Set<?> builtInRegistryKeys = builtInLookup.listRegistryKeys().collect(Collectors.toSet());
        HolderLookup.Provider lookup = HolderLookup.Provider.create(Stream.concat(
                builtInLookup.listRegistries(),
                VanillaRegistries.createWorldLookup().listRegistries()
                        .filter(registry -> !builtInRegistryKeys.contains(registry.key()))));
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(initializer -> initializer.apply());
        Bootstrap.validate();
    }

    @Test void admitsWholeMixedDropsAgainstAggregateRemainingCapacity() {
        var planner = new BoundedAreaDropPlanner(
                List.of(new BlockPos(1, 0, 0), new BlockPos(2, 0, 0), new BlockPos(3, 0, 0)), 5, 16);
        planner.advance(pos -> Optional.of(switch (pos.getX()) {
            case 1 -> List.of(new ItemStack(Items.STONE, 4), new ItemStack(Items.COAL, 2));
            case 2 -> List.of(new ItemStack(Items.RAW_IRON, 6));
            default -> List.of(new ItemStack(Items.COBBLESTONE, 3));
        }));
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.RAW_IRON, 6))));
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.COBBLESTONE, 3))));

        assertTrue(planner.complete());
        assertEquals(9, planner.admittedItemCount());
        assertEquals(List.of(1, 3), planner.targets().stream()
                .map(target -> target.position().getX()).toList());
        assertTrue(planner.initialCarriedCount() + planner.admittedItemCount() <= planner.capacity());
        assertEquals(2, planner.targets().getFirst().drops().size(), "mixed item kinds remain whole");
    }

    @Test void resolvesOnlyOneCandidatePerAdvanceAndKeepsNoDropsForRejectedResults() {
        var planner = new BoundedAreaDropPlanner(
                List.of(BlockPos.ZERO, new BlockPos(1, 0, 0)), 15, 16);
        assertTrue(planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.STONE, 2)))));
        assertEquals(1, planner.remainingCandidates());
        assertTrue(planner.targets().isEmpty(), "overflowing target must not be truncated or retained");
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.COAL, 1))));
        assertEquals(1, planner.targets().size());
        assertEquals(1, GatheringStorage.totalCount(planner.targets().getFirst().drops()));
    }

    @Test void rebasesOnlyUncommittedWholeDropsWhenCapacityChanges() {
        var planner = new BoundedAreaDropPlanner(
                List.of(new BlockPos(1, 0, 0), new BlockPos(2, 0, 0)), 5, 16);
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.STONE, 6))));
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.COAL, 5))));
        assertEquals(2, planner.targets().size());

        var rebased = BoundedAreaDropPlanner.rebase(planner.targets().subList(1, 2), 11, 14);
        assertTrue(rebased.complete());
        assertTrue(rebased.targets().isEmpty(), "capacity reduction must reject the whole remaining result");
        assertEquals(0, rebased.admittedItemCount());
    }

    @Test void progressCountsCompletedTargetsAlongsideRebasedRemainingTargets() {
        var planner = new BoundedAreaDropPlanner(
                List.of(new BlockPos(1, 0, 0), new BlockPos(2, 0, 0)), 0, 16);
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.STONE, 1))));
        planner.advance(pos -> Optional.of(List.of(new ItemStack(Items.COAL, 1))));
        var rebased = BoundedAreaDropPlanner.rebase(planner.targets().subList(1, 2), 1, 16);

        var payload = new CopperGolemAreaJobStatusPayload(UUID.randomUUID(), 1, true, "executing",
                2, 2, 2, 2, 2, 1 + rebased.admittedTargetCount(), 1, "minecraft:overworld", 2, 0, 0);
        assertEquals(2, payload.admittedTargetCount());
        assertEquals(1, payload.completedTargetCount());
    }
}
