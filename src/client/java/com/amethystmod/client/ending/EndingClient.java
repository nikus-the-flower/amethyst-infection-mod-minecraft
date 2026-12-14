package com.amethystmod.client.ending;

import com.amethystmod.ending.EndingPackets;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.gui.screen.DownloadingTerrainScreen;

/** The client side of the ending: the final screen and the debris. */
public final class EndingClient {
	/** A screen the server asked for, opened as soon as the world is on screen (not over the loading screen). */
	private static EndingPackets.Screen pending;

	private EndingClient() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(EndingPackets.Screen.ID, (payload, context) -> pending = payload);
		ClientPlayNetworking.registerGlobalReceiver(EndingPackets.Debris.ID, (payload, context) -> EndingDebris.add(payload));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			EndingDebris.tick(client);
			if (pending != null && client.player != null && client.world != null
					&& !(client.currentScreen instanceof DownloadingTerrainScreen) && !(client.currentScreen instanceof EndingScreen)
					&& com.amethystmod.client.cutscene.CutscenePlayer.current() == null) {
				client.setScreen(new EndingScreen(pending.demo()));
				pending = null;
			}
		});
		WorldRenderEvents.AFTER_TRANSLUCENT.register(EndingDebris::render);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			pending = null;
			EndingDebris.clear();
		});
	}
}
