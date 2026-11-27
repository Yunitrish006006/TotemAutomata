package dev.totem.automata.copper;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** Incremental heapsort; every key comparison is charged to the caller's hard budget. */
final class BoundedAreaCandidateSorter {
    private final List<Candidate> accepted = new ArrayList<>();
    private List<Candidate> working;
    private Phase phase = Phase.COLLECTING;
    private int buildParent;
    private int heapSize;
    private int siftIndex;
    private boolean sifting;

    void add(BlockPos position, boolean efficiencyPriority, BlockPos origin) {
        if (phase != Phase.COLLECTING) throw new IllegalStateException("cannot add candidates after sorting starts");
        accepted.add(new Candidate(position.immutable(), efficiencyPriority, position.distSqr(origin)));
    }

    int advance(int comparisonBudget) {
        if (comparisonBudget <= 0 || phase == Phase.COMPLETE) return 0;
        if (phase == Phase.COLLECTING) {
            // Sort the bounded candidate buffer in place; avoid a second 4,096-entry copy.
            working = accepted;
            heapSize = working.size();
            buildParent = heapSize / 2 - 1;
            phase = Phase.BUILD_HEAP;
        }

        int comparisons = 0;
        while (comparisons < comparisonBudget) {
            if (phase == Phase.BUILD_HEAP) {
                if (!sifting) {
                    if (buildParent < 0) {
                        phase = Phase.EXTRACT;
                        continue;
                    }
                    siftIndex = buildParent--;
                    sifting = true;
                }
            } else if (phase == Phase.EXTRACT) {
                if (!sifting) {
                    if (heapSize <= 1) {
                        phase = Phase.COMPLETE;
                        break;
                    }
                    swap(0, --heapSize);
                    siftIndex = 0;
                    sifting = true;
                }
            } else {
                break;
            }

            int left = siftIndex * 2 + 1;
            if (left >= heapSize) {
                sifting = false;
                continue;
            }
            int right = left + 1;
            int requiredComparisons = right < heapSize ? 2 : 1;
            if (comparisons + requiredComparisons > comparisonBudget) break;
            int later = left;
            if (right < heapSize) {
                comparisons++;
                if (compare(working.get(right), working.get(left)) > 0) later = right;
            }
            comparisons++;
            if (compare(working.get(later), working.get(siftIndex)) > 0) {
                swap(later, siftIndex);
                siftIndex = later;
            } else {
                sifting = false;
            }
        }
        if (phase == Phase.EXTRACT && !sifting && heapSize <= 1) phase = Phase.COMPLETE;
        return comparisons;
    }

    boolean complete() { return phase == Phase.COMPLETE; }

    int size() { return accepted.size(); }

    List<BlockPos> positions() {
        if (!complete()) return List.of();
        return working.stream().map(Candidate::position).toList();
    }

    private void swap(int left, int right) {
        Candidate value = working.get(left);
        working.set(left, working.get(right));
        working.set(right, value);
    }

    private static int compare(Candidate left, Candidate right) {
        int priority = Boolean.compare(right.efficiencyPriority(), left.efficiencyPriority());
        if (priority != 0) return priority;
        int distance = Double.compare(left.distanceSquared(), right.distanceSquared());
        if (distance != 0) return distance;
        int x = Integer.compare(left.position().getX(), right.position().getX());
        if (x != 0) return x;
        int y = Integer.compare(left.position().getY(), right.position().getY());
        return y != 0 ? y : Integer.compare(left.position().getZ(), right.position().getZ());
    }

    private enum Phase { COLLECTING, BUILD_HEAP, EXTRACT, COMPLETE }
    private record Candidate(BlockPos position, boolean efficiencyPriority, double distanceSquared) { }
}
