package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.MathHelper;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * How strong the camera shake and the screen flashes are, for players who are bothered by them. Set with
 * {@code /amethystcutscene shake|flash <0..1>}, kept in {@code config/amethystmod-cutscenes.properties}, and
 * multiplied by the game's own accessibility options (Distortion Effects; Hide Lightning Flashes).
 */
public final class CutsceneSettings {
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("amethystmod-cutscenes.properties");
	private static float shake = 1.0f;
	private static float flash = 1.0f;

	private CutsceneSettings() {
	}

	static void load() {
		if (!Files.exists(FILE)) {
			return;
		}
		Properties p = new Properties();
		try (Reader reader = Files.newBufferedReader(FILE)) {
			p.load(reader);
			shake = parse(p.getProperty("shake"), 1.0f);
			flash = parse(p.getProperty("flash"), 1.0f);
		} catch (IOException e) {
			AmethystMod.LOGGER.warn("Could not read {}", FILE, e);
		}
	}

	private static float parse(String s, float fallback) {
		try {
			return s == null ? fallback : MathHelper.clamp(Float.parseFloat(s), 0, 1);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	static void save() {
		Properties p = new Properties();
		p.setProperty("shake", Float.toString(shake));
		p.setProperty("flash", Float.toString(flash));
		try (Writer writer = Files.newBufferedWriter(FILE)) {
			p.store(writer, "Amethyst Infection cutscenes: shake and flash strength, 0 to 1");
		} catch (IOException e) {
			AmethystMod.LOGGER.warn("Could not write {}", FILE, e);
		}
	}

	static float shakeSetting() {
		return shake;
	}

	static float flashSetting() {
		return flash;
	}

	static void setShake(float value) {
		shake = MathHelper.clamp(value, 0, 1);
		save();
	}

	static void setFlash(float value) {
		flash = MathHelper.clamp(value, 0, 1);
		save();
	}

	/** The multiplier of every camera shake (cutscenes and boss blows alike). */
	public static float shakeScale() {
		MinecraftClient client = MinecraftClient.getInstance();
		double distortion = client.options == null ? 1.0 : client.options.getDistortionEffectScale().getValue();
		return (float) (shake * distortion);
	}

	/** The multiplier of the brightness of a cutscene's flashes. */
	public static float flashScale() {
		MinecraftClient client = MinecraftClient.getInstance();
		boolean hide = client.options != null && client.options.getHideLightningFlashes().getValue();
		return flash * (hide ? 0.25f : 1.0f);
	}
}
