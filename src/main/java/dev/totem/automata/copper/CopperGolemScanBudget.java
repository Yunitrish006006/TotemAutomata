package dev.totem.automata.copper;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Pure, deterministic allocator for the shared gathering scan budget. */
public final class CopperGolemScanBudget {
    public static final int SERVER_LIMIT = 256;
    public static final int PER_GOLEM_LIMIT = 32;
    public static final int CLASS_RESERVATION = 64;

    private CopperGolemScanBudget() {
    }

    public static Allocation allocate(List<UUID> searchers, int startIndex) {
        return allocate(searchers, startIndex, PER_GOLEM_LIMIT, SERVER_LIMIT);
    }

    /** Rotating allocator for other deterministic per-Golem/per-server work budgets. */
    public static Allocation allocate(List<UUID> searchers, int startIndex,
                                      int perGolemLimit, int serverLimit) {
        if (searchers.isEmpty()) {
            return new Allocation(Map.of(), 0, 0);
        }
        int start = Math.floorMod(startIndex, searchers.size());
        if (perGolemLimit <= 0 || serverLimit <= 0) {
            return new Allocation(Map.of(), start, 0);
        }
        int remaining = serverLimit;
        int served = 0;
        Map<UUID, Integer> grants = new LinkedHashMap<>();
        for (int offset = 0; offset < searchers.size() && remaining > 0; offset++) {
            UUID searcher = searchers.get((start + offset) % searchers.size());
            int grant = Math.min(perGolemLimit, remaining);
            grants.put(searcher, grant);
            remaining -= grant;
            served++;
        }
        return new Allocation(Map.copyOf(grants), (start + served) % searchers.size(), serverLimit - remaining);
    }

    /**
     * Reserves at least 64 inspections for each ready class when capacity permits,
     * then lends all unused server and per-Golem capacity across both classes.
     */
    public static SharedAllocation allocateShared(List<UUID> ordinarySearchers,
                                                   List<UUID> areaSearchers,
                                                   int ordinaryStart, int areaStart, int sharedStart) {
        if (ordinarySearchers.isEmpty() || areaSearchers.isEmpty()) {
            boolean ordinaryOnly = areaSearchers.isEmpty();
            List<UUID> active = ordinaryOnly ? ordinarySearchers : areaSearchers;
            Allocation allocation = allocate(active, ordinaryOnly ? ordinaryStart : areaStart,
                    PER_GOLEM_LIMIT, SERVER_LIMIT);
            return ordinaryOnly
                    ? new SharedAllocation(allocation.grants(), Map.of(), allocation.nextStartIndex(), areaStart,
                    sharedStart, allocation.totalGranted())
                    : new SharedAllocation(Map.of(), allocation.grants(), ordinaryStart,
                    allocation.nextStartIndex(), sharedStart, allocation.totalGranted());
        }

        Allocation ordinary = allocate(ordinarySearchers, ordinaryStart, 16, CLASS_RESERVATION);
        Allocation area = allocate(areaSearchers, areaStart, 16, CLASS_RESERVATION);
        Map<UUID, Integer> ordinaryGrants = new LinkedHashMap<>(ordinary.grants());
        Map<UUID, Integer> areaGrants = new LinkedHashMap<>(area.grants());
        List<UUID> ordinaryOrder = rotated(ordinarySearchers, ordinaryStart);
        List<UUID> areaOrder = rotated(areaSearchers, areaStart);
        fillClassReservation(ordinaryOrder, ordinaryGrants, areaGrants);
        fillClassReservation(areaOrder, areaGrants, ordinaryGrants);

        LinkedHashSet<UUID> unionSet = new LinkedHashSet<>(ordinarySearchers);
        unionSet.addAll(areaSearchers);
        List<UUID> union = List.copyOf(unionSet);
        Set<UUID> ordinarySet = new HashSet<>(ordinarySearchers);
        Set<UUID> areaSet = new HashSet<>(areaSearchers);
        int start = Math.floorMod(sharedStart, union.size());
        int served = 0;
        int total = total(ordinaryGrants) + total(areaGrants);
        int idleRounds = 0;
        while (total < SERVER_LIMIT && idleRounds < union.size()) {
            UUID id = union.get((start + served) % union.size());
            boolean ordinaryReady = ordinarySet.contains(id);
            boolean areaReady = areaSet.contains(id);
            int ordinaryValue = ordinaryGrants.getOrDefault(id, 0);
            int areaValue = areaGrants.getOrDefault(id, 0);
            boolean assigned = false;
            if (ordinaryReady && areaReady) {
                if (ordinaryValue <= areaValue && ordinaryValue + areaValue < PER_GOLEM_LIMIT) {
                    ordinaryGrants.put(id, ordinaryValue + 1);
                    assigned = true;
                } else if (areaValue + ordinaryValue < PER_GOLEM_LIMIT) {
                    areaGrants.put(id, areaValue + 1);
                    assigned = true;
                }
            } else if (ordinaryReady && ordinaryValue + areaValue < PER_GOLEM_LIMIT) {
                ordinaryGrants.put(id, ordinaryValue + 1);
                assigned = true;
            } else if (areaReady && ordinaryValue + areaValue < PER_GOLEM_LIMIT) {
                areaGrants.put(id, areaValue + 1);
                assigned = true;
            }
            if (assigned) {
                total++;
                served++;
                idleRounds = 0;
            } else {
                served++;
                idleRounds++;
            }
        }
        int nextShared = Math.floorMod(start + served, union.size());
        return new SharedAllocation(Map.copyOf(ordinaryGrants), Map.copyOf(areaGrants),
                ordinary.nextStartIndex(), area.nextStartIndex(), nextShared, total);
    }

    private static void fillClassReservation(List<UUID> order, Map<UUID, Integer> grants,
                                             Map<UUID, Integer> otherGrants) {
        int total = total(grants);
        while (total < CLASS_RESERVATION) {
            boolean changed = false;
            for (UUID id : order) {
                int own = grants.getOrDefault(id, 0);
                int other = otherGrants.getOrDefault(id, 0);
                if (own + other >= PER_GOLEM_LIMIT) continue;
                grants.put(id, own + 1);
                total++;
                changed = true;
                if (total >= CLASS_RESERVATION) break;
            }
            if (!changed) break;
        }
    }

    private static List<UUID> rotated(List<UUID> values, int startIndex) {
        if (values.isEmpty()) return List.of();
        int start = Math.floorMod(startIndex, values.size());
        java.util.ArrayList<UUID> result = new java.util.ArrayList<>(values.size());
        for (int index = 0; index < values.size(); index++) result.add(values.get((start + index) % values.size()));
        return List.copyOf(result);
    }

    private static int total(Map<UUID, Integer> grants) {
        return grants.values().stream().mapToInt(Integer::intValue).sum();
    }

    public record SharedAllocation(Map<UUID, Integer> ordinaryGrants, Map<UUID, Integer> areaGrants,
                                   int nextOrdinaryStartIndex, int nextAreaStartIndex,
                                   int nextSharedStartIndex, int totalGranted) {
        public SharedAllocation {
            ordinaryGrants = Map.copyOf(ordinaryGrants);
            areaGrants = Map.copyOf(areaGrants);
        }

        public int ordinaryGrant(UUID id) { return ordinaryGrants.getOrDefault(id, 0); }
        public int areaGrant(UUID id) { return areaGrants.getOrDefault(id, 0); }
    }

    public record Allocation(Map<UUID, Integer> grants, int nextStartIndex, int totalGranted) {
        public Allocation {
            grants = Map.copyOf(grants);
        }

        public int grant(UUID golemId) {
            return grants.getOrDefault(golemId, 0);
        }
    }
}
