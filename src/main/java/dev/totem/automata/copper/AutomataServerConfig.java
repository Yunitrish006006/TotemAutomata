package dev.totem.automata.copper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Server-authoritative settings shared by the Copper Golem runtime. */
public final class AutomataServerConfig {
    public static final int DEFAULT_MAX_CARRIED_ITEM_COUNT = 16;
    public static final int MAX_CARRIED_ITEM_COUNT = 64;
    private static final Logger LOGGER = LoggerFactory.getLogger("TotemAutomata/Config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile int maxCarriedItemCount = DEFAULT_MAX_CARRIED_ITEM_COUNT;

    private AutomataServerConfig() { }

    public static int maxCarriedItemCount() {
        return maxCarriedItemCount;
    }

    /** Loads the server config once during mod initialization; invalid values are clamped. */
    public static void load() {
        Path directory = FabricLoader.getInstance().getConfigDir();
        Path file = directory.resolve("totem-automata.json");
        try {
            Files.createDirectories(directory);
            if (!Files.exists(file)) {
                maxCarriedItemCount = DEFAULT_MAX_CARRIED_ITEM_COUNT;
                write(file);
                return;
            }
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            int configured = root.has("maxCarriedItemCount")
                    ? root.get("maxCarriedItemCount").getAsInt()
                    : DEFAULT_MAX_CARRIED_ITEM_COUNT;
            maxCarriedItemCount = clampMaxCarriedItemCount(configured);
            if (configured != maxCarriedItemCount) {
                LOGGER.warn("maxCarriedItemCount {} is outside 1..{}; using {}", configured,
                        MAX_CARRIED_ITEM_COUNT, maxCarriedItemCount);
                write(file);
            }
        } catch (IOException | RuntimeException exception) {
            maxCarriedItemCount = DEFAULT_MAX_CARRIED_ITEM_COUNT;
            LOGGER.error("Could not load {}; using default maxCarriedItemCount={}", file,
                    DEFAULT_MAX_CARRIED_ITEM_COUNT, exception);
        }
    }

    static int clampMaxCarriedItemCount(int configured) {
        return Math.max(1, Math.min(MAX_CARRIED_ITEM_COUNT, configured));
    }

    private static void write(Path file) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("maxCarriedItemCount", maxCarriedItemCount);
        Files.writeString(file, GSON.toJson(root) + System.lineSeparator(), StandardCharsets.UTF_8);
    }
}
