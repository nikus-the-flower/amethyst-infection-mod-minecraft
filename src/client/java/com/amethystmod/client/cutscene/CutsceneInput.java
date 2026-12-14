package com.amethystmod.client.cutscene;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * The controls during a scene: the skip key (hold), and what the game's own keys may still do. Walking,
 * looking, attacking, using, the hotbar and the inventory are taken; the pause menu, chat, screenshots and the
 * debug keys stay.
 */
public final class CutsceneInput {
	private static KeyBinding skip;
	private static boolean anyTapped;

	private CutsceneInput() {
	}

	static void register() {
		skip = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.amethystmod.skip_cutscene", InputUtil.Type.KEYSYM,
				GLFW.GLFW_KEY_ENTER, "key.categories.amethystmod"));
	}

	static boolean skipHeld() {
		return skip != null && skip.isPressed();
	}

	static Text skipKeyName() {
		return skip == null ? Text.literal("?") : skip.getBoundKeyLocalizedText();
	}

	/** Whether any game key was pressed since the last call (shows the skip hint again). */
	static boolean anyKeyTapped() {
		boolean was = anyTapped;
		anyTapped = false;
		return was;
	}

	/**
	 * Instead of the game's handling of key presses while a scene runs (from MinecraftClient#handleInputEvents):
	 * the presses are used up, so nothing fires once the scene ends; chat and commands still open.
	 */
	public static void swallowKeys(MinecraftClient client) {
		GameOptions options = client.options;
		if (options.chatKey.wasPressed()) {
			client.setScreen(new ChatScreen(""));
		} else if (options.commandKey.wasPressed()) {
			client.setScreen(new ChatScreen("/"));
		}
		for (KeyBinding key : options.allKeys) {
			while (key.wasPressed()) {
				anyTapped = true;
			}
		}
	}
}
