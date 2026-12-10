package me.TreeOfSelf.PandaArcheology;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class PandaArcheology implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("pandaarcheology");
	public static DespawnedItemManager despawnedItemManager;
	private static final File CONFIG_FILE = new File("./config/PandaArchaeology.json");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public static boolean activeForFishing;
	public static boolean activeForBrushing;
	public static boolean onlyPlayerOwned;
	public static int itemLimit;
	public static int fishingChance;
	public static int brushChance;
	public static int luckMultiplier;
	public static boolean keepAllNamed;
	public static boolean keepAllLore;
	// Item ids (or #tags) that ignore itemLimit
	public static List<String> uncappedItems;
	public static final List<String> DEFAULT_UNCAPPED = List.of(
			"#minecraft:shulker_boxes", "minecraft:player_head", "minecraft:written_book", "minecraft:writable_book",
			"minecraft:filled_map", "minecraft:totem_of_undying", "minecraft:enchanted_golden_apple", "minecraft:golden_apple",
			"minecraft:elytra", "minecraft:mace", "minecraft:heavy_core", "minecraft:trident", "minecraft:nether_star",
			"minecraft:beacon", "minecraft:dragon_egg", "minecraft:dragon_head", "minecraft:ancient_debris",
			"minecraft:netherite_scrap", "minecraft:netherite_ingot", "minecraft:netherite_block",
			"minecraft:netherite_upgrade_smithing_template", "minecraft:netherite_sword", "minecraft:netherite_axe",
			"minecraft:netherite_pickaxe", "minecraft:netherite_shovel", "minecraft:netherite_hoe", "minecraft:netherite_spear",
			"minecraft:netherite_helmet", "minecraft:netherite_chestplate", "minecraft:netherite_leggings", "minecraft:netherite_boots");

	@Override
	public void onInitialize() {
		ServerLifecycleEvents.SERVER_STARTING.register(this::onServerStart);
		ServerLifecycleEvents.SERVER_STOPPING.register(this::onServerStop);
		ServerLifecycleEvents.AFTER_SAVE.register(this::onServerSave);
		loadOrCreateConfig();
		LOGGER.info("PandaArcheology Started!");
	}

	private void onServerSave(MinecraftServer server, boolean b, boolean b1) {
		despawnedItemManager.save();
	}

	private void onServerStop(MinecraftServer server) {
		despawnedItemManager.save();
	}

	private void onServerStart(MinecraftServer server) {
		Path worldSavePath = server.getWorldPath(LevelResource.ROOT);
		despawnedItemManager = new DespawnedItemManager(worldSavePath, server.registryAccess());
	}

	private void loadOrCreateConfig() {
		boolean needsUpdate = false;

		if (CONFIG_FILE.exists()) {
			try (FileReader reader = new FileReader(CONFIG_FILE)) {
				JsonObject json = GSON.fromJson(reader, JsonObject.class);

				if (json.has("activeForFishing")) {
					activeForFishing = json.get("activeForFishing").getAsBoolean();
				} else {
					activeForFishing = true;
					needsUpdate = true;
				}

				if (json.has("activeForBrushing")) {
					activeForBrushing = json.get("activeForBrushing").getAsBoolean();
				} else {
					activeForBrushing = true;
					needsUpdate = true;
				}

				if (json.has("onlyPlayerOwned")) {
					onlyPlayerOwned = json.get("onlyPlayerOwned").getAsBoolean();
				} else {
					onlyPlayerOwned = false;
					needsUpdate = true;
				}

				if (json.has("itemLimit")) {
					itemLimit = json.get("itemLimit").getAsInt();
				} else {
					itemLimit = 10;
					needsUpdate = true;
				}

				if (json.has("fishingChance")) {
					fishingChance = Math.max(1, json.get("fishingChance").getAsInt());
				} else {
					fishingChance = 100;
					needsUpdate = true;
				}

				if (json.has("brushChance")) {
					brushChance = Math.max(1, json.get("brushChance").getAsInt());
				} else {
					brushChance = 10;
					needsUpdate = true;
				}

				if (json.has("luckMultiplier")) {
					luckMultiplier = json.get("luckMultiplier").getAsInt();
				} else {
					luckMultiplier = 3;
					needsUpdate = true;
				}

				if (json.has("keepAllNamed")) {
					keepAllNamed = json.get("keepAllNamed").getAsBoolean();
				} else {
					keepAllNamed = true;
					needsUpdate = true;
				}

				if (json.has("keepAllLore")) {
					keepAllLore = json.get("keepAllLore").getAsBoolean();
				} else {
					keepAllLore = false;
					needsUpdate = true;
				}

				if (json.has("uncappedItems") && json.get("uncappedItems").isJsonArray()) {
					uncappedItems = new ArrayList<>();
					for (JsonElement e : json.getAsJsonArray("uncappedItems")) uncappedItems.add(e.getAsString());
				} else {
					uncappedItems = new ArrayList<>(DEFAULT_UNCAPPED);
					needsUpdate = true;
				}

				if (needsUpdate) {
					saveConfig();
					LOGGER.info("Updated configuration file with missing values.");
				} else {
					LOGGER.info("Loaded configuration from file.");
				}
			} catch (IOException e) {
				LOGGER.error("Failed to read the configuration file.", e);
				createDefaultConfig();
			}
		} else {
			createDefaultConfig();
		}
	}

	private void saveConfig() {
		JsonObject json = new JsonObject();
		json.addProperty("activeForFishing", activeForFishing);
		json.addProperty("activeForBrushing", activeForBrushing);
		json.addProperty("onlyPlayerOwned", onlyPlayerOwned);
		json.addProperty("itemLimit", itemLimit);
		json.addProperty("fishingChance", fishingChance);
		json.addProperty("brushChance", brushChance);
		json.addProperty("luckMultiplier", luckMultiplier);
		json.addProperty("keepAllNamed", keepAllNamed);
		json.addProperty("keepAllLore", keepAllLore);
		JsonArray uncapped = new JsonArray();
		for (String id : uncappedItems) uncapped.add(id);
		json.add("uncappedItems", uncapped);

		CONFIG_FILE.getParentFile().mkdirs();

		try (FileWriter writer = new FileWriter(CONFIG_FILE)) {
			GSON.toJson(json, writer);
		} catch (IOException e) {
			LOGGER.error("Failed to write the configuration file.", e);
		}
	}

	private void createDefaultConfig() {
		activeForFishing = true;
		activeForBrushing = true;
		onlyPlayerOwned = false;
		itemLimit = 10;
		fishingChance = 100;
		brushChance = 10;
		luckMultiplier = 3;
		keepAllNamed = true;
		keepAllLore = false;
		uncappedItems = new ArrayList<>(DEFAULT_UNCAPPED);

		saveConfig();
		LOGGER.info("Created default configuration file.");
	}
}
