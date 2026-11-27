package dev.totem.automata.excavation;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Objects;

/** Validated, Excavation-independent snapshot of a hammer's selected area. */
public record HammerAreaSelection(
        int dataVersion,
        ResourceKey<Level> dimension,
        BlockPos minCorner,
        BlockPos maxCorner,
        String tierPath,
        int maxAxisRange,
        float completionFraction
) {
    public HammerAreaSelection {
        Objects.requireNonNull(dimension, "dimension");
        minCorner = Objects.requireNonNull(minCorner, "minCorner").immutable();
        maxCorner = Objects.requireNonNull(maxCorner, "maxCorner").immutable();
        Objects.requireNonNull(tierPath, "tierPath");
        if (dataVersion <= 0 || maxAxisRange <= 0
                || !Float.isFinite(completionFraction)
                || completionFraction <= 0.0F || completionFraction > 1.0F) {
            throw new IllegalArgumentException("Invalid validated hammer area profile");
        }
    }
}
