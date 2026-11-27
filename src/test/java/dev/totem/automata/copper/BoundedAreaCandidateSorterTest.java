package dev.totem.automata.copper;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BoundedAreaCandidateSorterTest {
    @Test void ordersEfficiencyThenDistanceThenStableCoordinates() {
        var sorter = new BoundedAreaCandidateSorter();
        BlockPos origin = BlockPos.ZERO;
        BlockPos efficiency = new BlockPos(9, 0, 0);
        BlockPos negativeX = new BlockPos(-1, 0, 0);
        BlockPos positiveZ = new BlockPos(0, 0, 1);
        BlockPos positiveX = new BlockPos(1, 0, 0);

        sorter.add(positiveX, false, origin);
        sorter.add(efficiency, true, origin);
        sorter.add(positiveZ, false, origin);
        sorter.add(negativeX, false, origin);
        assertTrue(sorter.positions().isEmpty(), "unfinished sort must not publish partial order");

        while (!sorter.complete()) {
            assertTrue(sorter.advance(64) <= 64, "sort step exceeded its comparison grant");
        }
        assertEquals(List.of(efficiency, negativeX, positiveZ, positiveX), sorter.positions());
    }

    @Test void sortsTheFullRetainedCandidateBoundWithinPerStepComparisonLimit() {
        var sorter = new BoundedAreaCandidateSorter();
        for (int x = GolemAreaJobManager.MAX_RETAINED_CANDIDATES - 1; x >= 0; x--) {
            sorter.add(new BlockPos(x, 64, 0), false, BlockPos.ZERO);
        }

        int steps = 0;
        while (!sorter.complete()) {
            int comparisons = sorter.advance(GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
            assertTrue(comparisons <= GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
            assertTrue(comparisons > 0, "non-empty sort must make bounded forward progress");
            assertTrue(++steps < 10_000, "sorter failed to converge");
        }

        List<BlockPos> sorted = sorter.positions();
        assertEquals(GolemAreaJobManager.MAX_RETAINED_CANDIDATES, sorted.size());
        for (int x = 0; x < sorted.size(); x++) assertEquals(x, sorted.get(x).getX());
    }
}
