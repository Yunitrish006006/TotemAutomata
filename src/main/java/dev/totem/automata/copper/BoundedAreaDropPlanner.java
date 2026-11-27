package dev.totem.automata.copper;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Incrementally resolves ordered candidates and retains only whole drops that fit. */
final class BoundedAreaDropPlanner {
    private final List<BlockPos> candidates;
    private final int initialCarriedCount;
    private final int capacity;
    private final List<PlannedTarget> admitted = new ArrayList<>();
    private int cursor;
    private int admittedCount;

    BoundedAreaDropPlanner(List<BlockPos> candidates, int initialCarriedCount, int capacity) {
        this.candidates = List.copyOf(candidates);
        this.initialCarriedCount = Math.max(0, initialCarriedCount);
        this.capacity = Math.max(1, capacity);
    }

    /** Rechecks the uncommitted exact-drop suffix after carried storage changes. */
    static BoundedAreaDropPlanner rebase(List<PlannedTarget> remainingTargets,
                                         int initialCarriedCount, int capacity) {
        BoundedAreaDropPlanner rebased = new BoundedAreaDropPlanner(List.of(), initialCarriedCount, capacity);
        for (PlannedTarget target : remainingTargets) {
            List<ItemStack> drops = target.drops();
            int count = GatheringStorage.totalCount(drops);
            if (count > 0 && count <= rebased.capacity - rebased.initialCarriedCount - rebased.admittedCount) {
                rebased.admitted.add(new PlannedTarget(target.position(), drops));
                rebased.admittedCount += count;
            }
        }
        return rebased;
    }

    /** Resolves at most one candidate. A non-fitting result is skipped whole. */
    boolean advance(Function<BlockPos, Optional<List<ItemStack>>> resolver) {
        if (complete()) return false;
        BlockPos candidate = candidates.get(cursor++);
        Optional<List<ItemStack>> resolved = resolver.apply(candidate);
        if (resolved.isPresent()) {
            List<ItemStack> drops = resolved.orElseThrow().stream()
                    .filter(stack -> !stack.isEmpty()).map(ItemStack::copy).toList();
            int count = GatheringStorage.totalCount(drops);
            if (count > 0 && count <= capacity - initialCarriedCount - admittedCount) {
                admitted.add(new PlannedTarget(candidate, drops));
                admittedCount += count;
            }
        }
        return true;
    }

    boolean complete() { return cursor >= candidates.size(); }
    int remainingCandidates() { return candidates.size() - cursor; }
    int admittedItemCount() { return admittedCount; }
    int admittedTargetCount() { return admitted.size(); }
    int initialCarriedCount() { return initialCarriedCount; }
    int capacity() { return capacity; }
    List<PlannedTarget> targets() { return List.copyOf(admitted); }

    record PlannedTarget(BlockPos position, List<ItemStack> drops) {
        PlannedTarget {
            position = position.immutable();
            drops = drops.stream().map(ItemStack::copy).toList();
        }

        @Override public BlockPos position() { return position.immutable(); }
        @Override public List<ItemStack> drops() { return drops.stream().map(ItemStack::copy).toList(); }
    }
}
