package dev.totem.automata.excavation;

import dev.totem.excavation.ExcavationTags;
import dev.totem.excavation.component.AreaSelection;
import dev.totem.excavation.component.ExcavationDataComponents;
import dev.totem.excavation.item.HammerItem;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Optional;

/** Loaded reflectively only when the optional Totem Excavation module is present. */
public final class OptionalTotemExcavationAreaBridge {
    private OptionalTotemExcavationAreaBridge() {
    }

    public static Optional<HammerAreaSelection> inspect(ItemStack stack, ServerLevel level) {
        if (stack.isEmpty() || !(stack.getItem() instanceof HammerItem hammer)) {
            return Optional.empty();
        }

        AreaSelection selection = stack.get(ExcavationDataComponents.AREA_SELECTION);
        if (selection == null
                || selection.dataVersion() != AreaSelection.CURRENT_DATA_VERSION
                || !selection.isComplete()
                || !selection.dimension().equals(level.dimension())) {
            return Optional.empty();
        }

        BlockPos first = selection.firstCorner();
        BlockPos second = selection.secondCorner().orElse(null);
        if (second == null) {
            return Optional.empty();
        }

        int maxAxisRange = hammer.tier().maxRange(level, stack);
        if (!withinTierRange(first, second, maxAxisRange)) {
            return Optional.empty();
        }
        float completionFraction = hammer.tier().completionFraction(level, stack);
        if (!Float.isFinite(completionFraction) || completionFraction <= 0.0F || completionFraction > 1.0F) {
            return Optional.empty();
        }

        return Optional.of(new HammerAreaSelection(
                selection.dataVersion(),
                selection.dimension(),
                BlockPos.min(first, second),
                BlockPos.max(first, second),
                hammer.tier().path(),
                maxAxisRange,
                completionFraction
        ));
    }

    public static boolean isEfficiencyPriority(BlockState state) {
        return state.is(ExcavationTags.HAMMER_EFFICIENCY);
    }

    private static boolean withinTierRange(BlockPos first, BlockPos second, int maxAxisRange) {
        return axisSpan(first.getX(), second.getX()) <= maxAxisRange
                && axisSpan(first.getY(), second.getY()) <= maxAxisRange
                && axisSpan(first.getZ(), second.getZ()) <= maxAxisRange;
    }

    private static long axisSpan(int first, int second) {
        return Math.abs((long) first - second) + 1L;
    }
}
