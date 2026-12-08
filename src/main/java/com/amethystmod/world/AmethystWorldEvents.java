package com.amethystmod.world;

import com.amethystmod.VisualFx;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Weather of the Amethyst world: when it would rain, crystal shards drift down instead. The server only
 * tells each player there whether it rains; the client lets the shards fall around them itself, and
 * only where the sky is open (not under the temple's dome or in a cave).
 */
public final class AmethystWorldEvents {
	/** What each player was last told (true: crystal rain). */
	private static final Map<UUID, Boolean> TOLD = new HashMap<>();

	private AmethystWorldEvents() {
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (server.getTicks() % 20 == 0) {
				update(server);
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> TOLD.remove(handler.getPlayer().getUuid()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> TOLD.clear());
	}

	private static void update(MinecraftServer server) {
		boolean raining = server.getOverworld().isRaining();
		for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
			boolean rain = raining && player.getServerWorld().getRegistryKey() == AmethystWorld.WORLD;
			Boolean told = TOLD.get(player.getUuid());
			if (told == null || told != rain) {
				TOLD.put(player.getUuid(), rain);
				VisualFx.sendTo(player, VisualFx.RAIN_STATE, rain ? 1 : 0);
			}
		}
	}
}
