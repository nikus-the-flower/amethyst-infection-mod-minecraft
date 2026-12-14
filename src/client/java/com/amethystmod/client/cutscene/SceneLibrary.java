package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.ResourceType;
import net.minecraft.util.Identifier;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;

/**
 * The scene files of every resource pack, {@code assets/<namespace>/cutscenes/<name>.json} = scene
 * {@code <namespace>:<name>}. Read again on every resource reload (F3+T), so a scene can be changed while the
 * game runs; a broken file keeps its error (with file and field) for the player to report.
 */
public final class SceneLibrary {
	private static final String FOLDER = "cutscenes";
	private static Map<Identifier, SceneDef> scenes = Map.of();
	private static Map<Identifier, String> errors = Map.of();

	private SceneLibrary() {
	}

	public static void register() {
		ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
			@Override
			public Identifier getFabricId() {
				return Identifier.of(AmethystMod.MOD_ID, "cutscenes");
			}

			@Override
			public void reload(ResourceManager manager) {
				load(manager);
			}
		});
	}

	static void load(ResourceManager manager) {
		Map<Identifier, SceneDef> found = new HashMap<>();
		Map<Identifier, String> broken = new HashMap<>();
		for (Map.Entry<Identifier, Resource> e : manager.findResources(FOLDER, id -> id.getPath().endsWith(".json")).entrySet()) {
			Identifier file = e.getKey();
			String path = file.getPath();
			Identifier scene = Identifier.of(file.getNamespace(), path.substring(FOLDER.length() + 1, path.length() - ".json".length()));
			String name = file.toString();
			try (Reader reader = e.getValue().getReader()) {
				JsonElement json = JsonParser.parseReader(reader);
				found.put(scene, SceneParser.parse(scene, name, json));
			} catch (SceneParser.SceneException ex) {
				broken.put(scene, ex.getMessage());
				AmethystMod.LOGGER.error("Cutscene file broken: {}", ex.getMessage());
			} catch (IOException | JsonParseException ex) {
				String message = name + ": not valid JSON: " + ex.getMessage();
				broken.put(scene, message);
				AmethystMod.LOGGER.error("Cutscene file broken: {}", message);
			}
		}
		scenes = found;
		errors = broken;
		AmethystMod.LOGGER.info("Loaded {} cutscene(s){}", found.size(), broken.isEmpty() ? "" : ", " + broken.size() + " broken");
	}

	@Nullable
	static SceneDef get(Identifier id) {
		return scenes.get(id);
	}

	/** Why a scene cannot be played: its file's error, or that there is no file. */
	static String problem(Identifier id) {
		String error = errors.get(id);
		return error != null ? error : "no file assets/" + id.getNamespace() + "/" + FOLDER + "/" + id.getPath() + ".json";
	}
}
