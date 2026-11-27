package dev.totem.automata.excavation;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.item.ItemStack;
import net.minecraft.resources.Identifier;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.Set;

/**
 * Isolated optional-module boundary for Totem Excavation hammers.
 *
 * <p>The adapter deliberately has no direct Java reference to Excavation. Its
 * fixed item-ID contract is evaluated only after Fabric reports the optional
 * module is present, so a standalone Automata runtime cannot resolve an
 * Excavation class. Copper Golem gathering intentionally owns its own target
 * and break transaction, never a player's hammer session.</p>
 */
public final class TotemExcavationHammerAdapter {
    public static final String MOD_ID = "totem-excavation";
    private static final Set<String> HAMMER_IDS = Set.of(
            "totem:excavation/wooden_hammer",
            "totem:excavation/stone_hammer",
            "totem:excavation/copper_hammer",
            "totem:excavation/iron_hammer",
            "totem:excavation/golden_hammer",
            "totem:excavation/diamond_hammer",
            "totem:excavation/netherite_hammer"
    );
    private static final String AREA_BRIDGE_CLASS =
            "dev.totem.automata.excavation.OptionalTotemExcavationAreaBridge";
    private static final String EXCAVATION_TAGS_CLASS = "dev.totem.excavation.ExcavationTags";
    private static final String EFFICIENCY_TAG_FIELD = "HAMMER_EFFICIENCY";
    private static volatile AreaBridgeAccess areaBridgeAccess;
    private static volatile boolean areaBridgeUnavailable;

    private TotemExcavationHammerAdapter() {
    }

    public static boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded(MOD_ID);
    }

    public static boolean isSupported(ItemStack stack) {
        return !stack.isEmpty()
                && isAvailable()
                && HAMMER_IDS.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    }

    public static Optional<HammerAreaSelection> areaSelection(ItemStack stack, ServerLevel level) {
        if (!isSupported(stack)) {
            return Optional.empty();
        }
        AreaBridgeAccess bridge = areaBridgeAccess();
        if (bridge == null) {
            return Optional.empty();
        }
        try {
            Object result = bridge.inspect.invoke(null, stack, level);
            if (result instanceof Optional<?> optional
                    && optional.orElse(null) instanceof HammerAreaSelection selection) {
                return Optional.of(selection);
            }
            return Optional.empty();
        } catch (IllegalAccessException | InvocationTargetException | LinkageError ignored) {
            return Optional.empty();
        }
    }

    public static boolean isEfficiencyPriority(BlockState state) {
        AreaBridgeAccess bridge = areaBridgeAccess();
        return bridge != null && state.is(bridge.efficiencyTag);
    }

    private static AreaBridgeAccess areaBridgeAccess() {
        if (!isAvailable() || areaBridgeUnavailable) {
            return null;
        }
        AreaBridgeAccess current = areaBridgeAccess;
        if (current != null) {
            return current;
        }
        synchronized (TotemExcavationHammerAdapter.class) {
            if (areaBridgeAccess != null) {
                return areaBridgeAccess;
            }
            if (areaBridgeUnavailable || !isAvailable()) {
                return null;
            }
            try {
                ClassLoader loader = TotemExcavationHammerAdapter.class.getClassLoader();
                Class<?> bridgeClass = Class.forName(AREA_BRIDGE_CLASS, false, loader);
                Method inspect = bridgeClass.getMethod("inspect", ItemStack.class, ServerLevel.class);
                Class<?> tagsClass = Class.forName(EXCAVATION_TAGS_CLASS, false, loader);
                Field efficiencyTagField = tagsClass.getField(EFFICIENCY_TAG_FIELD);
                Object efficiencyTag = efficiencyTagField.get(null);
                if (!(efficiencyTag instanceof TagKey<?> rawTag)) {
                    areaBridgeUnavailable = true;
                    return null;
                }
                TagKey<Block> efficiencyTagKey = blockTag(rawTag);
                areaBridgeAccess = new AreaBridgeAccess(inspect, efficiencyTagKey);
                return areaBridgeAccess;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                areaBridgeUnavailable = true;
                return null;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static TagKey<Block> blockTag(TagKey<?> tag) {
        return (TagKey<Block>) tag;
    }

    private record AreaBridgeAccess(Method inspect, TagKey<Block> efficiencyTag) {
    }
}
