package dev.totem.automata.copper;

import java.util.Locale;

/** Persisted choice between legacy single-target gathering and hammer-area jobs. */
public enum GatheringStrategy {
    SINGLE_TARGET("single-target"),
    HAMMER_AREA("hammer-area");

    private final String id;

    GatheringStrategy(String id) { this.id = id; }

    public String id() { return id; }

    public GatheringStrategy next() { return this == SINGLE_TARGET ? HAMMER_AREA : SINGLE_TARGET; }

    public static GatheringStrategy fromId(String id) {
        if (id == null || id.isBlank()) return SINGLE_TARGET;
        String normalized = id.toLowerCase(Locale.ROOT);
        for (GatheringStrategy strategy : values()) if (strategy.id.equals(normalized)) return strategy;
        return SINGLE_TARGET;
    }
}
