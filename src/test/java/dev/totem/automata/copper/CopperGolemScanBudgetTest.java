package dev.totem.automata.copper;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CopperGolemScanBudgetTest {
    @Test void enforcesPerGolemAndServerCaps() {
        List<UUID> searchers = ids(12);
        CopperGolemScanBudget.Allocation allocation = CopperGolemScanBudget.allocate(searchers, 0);

        assertEquals(CopperGolemScanBudget.SERVER_LIMIT, allocation.totalGranted());
        assertEquals(8, allocation.grants().size());
        assertTrue(allocation.grants().values().stream()
                .allMatch(value -> value == CopperGolemScanBudget.PER_GOLEM_LIMIT));
    }

    @Test void rotatesAllocationSoLaterSearchersAreNotStarved() {
        List<UUID> searchers = ids(12);
        CopperGolemScanBudget.Allocation first = CopperGolemScanBudget.allocate(searchers, 0);
        CopperGolemScanBudget.Allocation second = CopperGolemScanBudget.allocate(
                searchers, first.nextStartIndex());

        assertEquals(0, first.grant(searchers.get(8)));
        assertEquals(CopperGolemScanBudget.PER_GOLEM_LIMIT, second.grant(searchers.get(8)));
        assertEquals(CopperGolemScanBudget.PER_GOLEM_LIMIT, second.grant(searchers.get(11)));
    }

    @Test void capsCostlyCandidateValidationAtSixteenAndRotatesAcrossAllThirtyTwoJobs() {
        List<UUID> searchers = ids(32);
        CopperGolemScanBudget.Allocation first = CopperGolemScanBudget.allocate(
                searchers, 0, 1, GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK);
        CopperGolemScanBudget.Allocation second = CopperGolemScanBudget.allocate(
                searchers, first.nextStartIndex(), 1,
                GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK);

        assertEquals(16, first.totalGranted());
        assertEquals(16, second.totalGranted());
        assertEquals(0, first.grant(searchers.get(31)));
        assertEquals(1, second.grant(searchers.get(31)));
        assertEquals(2_048, GolemAreaJobManager.MAX_ACTIVE_JOBS
                * GolemAreaJobManager.SORT_COMPARISONS_PER_JOB_PER_TICK);
    }

    @Test void capsAreaCommitsAtEightAndServicesThirtyTwoReadyJobsWithinFourTicks() {
        List<UUID> jobs = ids(GolemAreaJobManager.MAX_ACTIVE_JOBS);
        int rotation = 0;
        for (int tick = 0; tick < 4; tick++) {
            CopperGolemScanBudget.Allocation allocation = CopperGolemScanBudget.allocate(
                    jobs, rotation, 1, GolemAreaJobManager.MAX_EXTRA_TARGET_COMMITS_PER_SERVER_TICK);
            assertEquals(8, allocation.totalGranted());
            rotation = allocation.nextStartIndex();
            for (int id = 0; id < jobs.size(); id++) {
                assertEquals(tick * 8 <= id && id < (tick + 1) * 8,
                        allocation.grant(jobs.get(id)) == 1);
            }
        }
    }

    @Test void sharedAllocatorReservesBothWorkClassesAndBorrowsUnusedCredits() {
        List<UUID> ordinary = ids(32);
        List<UUID> area = ids(32).stream().map(id -> new UUID(1, id.getLeastSignificantBits())).toList();

        CopperGolemScanBudget.SharedAllocation allocation =
                CopperGolemScanBudget.allocateShared(ordinary, area, 0, 0, 0);

        assertTrue(allocation.totalGranted() <= CopperGolemScanBudget.SERVER_LIMIT);
        assertTrue(allocation.ordinaryGrants().values().stream().mapToInt(Integer::intValue).sum()
                >= CopperGolemScanBudget.CLASS_RESERVATION);
        assertTrue(allocation.areaGrants().values().stream().mapToInt(Integer::intValue).sum()
                >= CopperGolemScanBudget.CLASS_RESERVATION);
        for (UUID id : ordinary) {
            assertTrue(allocation.ordinaryGrant(id) + allocation.areaGrant(id)
                    <= CopperGolemScanBudget.PER_GOLEM_LIMIT);
        }
        for (UUID id : area) {
            assertTrue(allocation.ordinaryGrant(id) + allocation.areaGrant(id)
                    <= CopperGolemScanBudget.PER_GOLEM_LIMIT);
        }
        assertEquals(CopperGolemScanBudget.SERVER_LIMIT, allocation.totalGranted(),
                "spare scan capacity should be borrowed by ready work");
    }

    @Test void sharedAllocatorServicesAllOverlappingAreaAndOrdinarySearchers() {
        List<UUID> both = ids(32);
        CopperGolemScanBudget.SharedAllocation allocation =
                CopperGolemScanBudget.allocateShared(both, both, 0, 0, 0);

        assertEquals(CopperGolemScanBudget.SERVER_LIMIT, allocation.totalGranted());
        assertTrue(both.stream().allMatch(id -> allocation.ordinaryGrant(id) > 0
                && allocation.areaGrant(id) > 0),
                "round-robin borrowing must prevent dual-role Golems from waiting indefinitely");
        assertTrue(both.stream().allMatch(id -> allocation.ordinaryGrant(id) + allocation.areaGrant(id)
                <= CopperGolemScanBudget.PER_GOLEM_LIMIT));
    }

    @Test void mixedLoadServicesBothScanClassesAndValidationsWithoutStarvation() {
        List<UUID> ordinary = ids(32);
        List<UUID> area = ids(32).stream().map(id -> new UUID(2, id.getLeastSignificantBits())).toList();
        List<UUID> validationSearchers = new ArrayList<>(ordinary);
        validationSearchers.addAll(area);
        int ordinaryRotation = 0;
        int areaRotation = 0;
        int sharedRotation = 0;
        int validationRotation = 0;
        boolean[] validated = new boolean[validationSearchers.size()];

        for (int tick = 0; tick < 4; tick++) {
            var scans = CopperGolemScanBudget.allocateShared(ordinary, area,
                    ordinaryRotation, areaRotation, sharedRotation);
            ordinaryRotation = scans.nextOrdinaryStartIndex();
            areaRotation = scans.nextAreaStartIndex();
            sharedRotation = scans.nextSharedStartIndex();
            assertTrue(scans.totalGranted() <= CopperGolemScanBudget.SERVER_LIMIT);
            assertTrue(area.stream().allMatch(id -> scans.areaGrant(id) > 0));
            assertTrue(ordinary.stream().allMatch(id -> scans.ordinaryGrant(id) > 0));
            assertTrue(validationSearchers.stream().allMatch(id -> scans.ordinaryGrant(id)
                    + scans.areaGrant(id) <= CopperGolemScanBudget.PER_GOLEM_LIMIT));

            var validations = CopperGolemScanBudget.allocate(validationSearchers, validationRotation, 1,
                    GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK);
            validationRotation = validations.nextStartIndex();
            assertEquals(GolemAreaJobManager.MAX_COSTLY_VALIDATIONS_PER_SERVER_TICK,
                    validations.totalGranted());
            for (int index = 0; index < validationSearchers.size(); index++) {
                if (validations.grant(validationSearchers.get(index)) > 0) validated[index] = true;
            }
        }

        assertTrue(java.util.Arrays.stream(toObjects(validated)).allMatch(Boolean::booleanValue),
                "round-robin costly validation must reach both work classes within four ticks");
    }

    private static Boolean[] toObjects(boolean[] values) {
        Boolean[] result = new Boolean[values.length];
        for (int index = 0; index < values.length; index++) result[index] = values[index];
        return result;
    }

    private static List<UUID> ids(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            ids.add(new UUID(0, index + 1));
        }
        return List.copyOf(ids);
    }
}
