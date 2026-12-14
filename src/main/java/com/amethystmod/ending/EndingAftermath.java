package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import com.amethystmod.entity.ModEntities;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What stays changed after the ending: the overworld loses Ricardo and the Amethyst's creatures for good
 * (the tower's too; other mobs, villagers, pets and other mods' creatures stay), and each player who took
 * part sees the final screen once and chooses: leave the game, or stay (back at their bed or the world spawn).
 */
public final class EndingAftermath {
	/** Ricardo and the creatures of the tower; the bosses (spawn eggs) and the infection cores (they fade on their own) stay. */
	private static final Set<EntityType<?>> LEAVING = new HashSet<>();
	private static final List<Entity> TO_REMOVE = new ArrayList<>();
	/** Players looking at the final screen right now: nothing hurts them until they choose. */
	private static final Set<UUID> ON_SCREEN = new HashSet<>();

	private EndingAftermath() {
	}

	/** Whether this entity leaves the overworld with the ending. */
	public static boolean leaves(Entity entity) {
		if (LEAVING.isEmpty()) {
			LEAVING.addAll(List.of(ModEntities.STALKER, ModEntities.WEAVER, ModEntities.WALKER, ModEntities.LURKER,
					ModEntities.COLOSSUS, ModEntities.DRIFTER, ModEntities.RICARDO));
		}
		return LEAVING.contains(entity.getType());
	}

	static void register() {
		ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
			if (EndingWorld.overworldCleared() && world.getRegistryKey() == World.OVERWORLD && leaves(entity)) {
				// not during loading itself: next tick
				TO_REMOVE.add(entity);
			}
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (!TO_REMOVE.isEmpty()) {
				for (Entity e : TO_REMOVE) {
					if (!e.isRemoved()) {
						e.discard();
					}
				}
				TO_REMOVE.clear();
			}
		});
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
				!(entity instanceof ServerPlayerEntity player && ON_SCREEN.contains(player.getUuid())));
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (EndingState.get(server).screenPending.contains(handler.player.getUuid())) {
				offer(handler.player);
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> ON_SCREEN.remove(handler.player.getUuid()));
		ServerPlayNetworking.registerGlobalReceiver(EndingPackets.Choice.ID, (payload, context) -> {
			// a rehearsal's preview of the screen: its buttons only bring the player back
			if (!EndingRehearsal.onChoice(context.player())) {
				choose(context.player(), payload.choice());
			}
		});
	}

	/** Removes the leaving creatures in the loaded part of the overworld; the rest go as their chunks load. */
	static void clearOverworld(MinecraftServer server) {
		ServerWorld overworld = server.getOverworld();
		int n = 0;
		List<Entity> gone = new ArrayList<>();
		for (Entity e : overworld.iterateEntities()) {
			if (leaves(e)) {
				gone.add(e);
			}
		}
		for (Entity e : gone) {
			e.discard();
			n++;
		}
		AmethystMod.LOGGER.info("Ending: {} creatures of the Amethyst left the overworld (the rest leave as their chunks load)", n);
	}

	/** Shows the final screen to every participant online who has not chosen yet. */
	static void offerScreens(MinecraftServer server) {
		EndingState state = EndingState.get(server);
		for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
			if (state.screenPending.contains(player.getUuid())) {
				offer(player);
			}
		}
	}

	static void offer(ServerPlayerEntity player) {
		if (ServerPlayNetworking.canSend(player, EndingPackets.Screen.ID)) {
			ON_SCREEN.add(player.getUuid());
			ServerPlayNetworking.send(player, new EndingPackets.Screen(false));
		}
	}

	private static void choose(ServerPlayerEntity player, int choice) {
		MinecraftServer server = player.getServer();
		if (server == null) {
			return;
		}
		EndingState state = EndingState.get(server);
		if (!state.screenPending.remove(player.getUuid())) {
			return;
		}
		state.markDirty();
		ON_SCREEN.remove(player.getUuid());
		// both ways the player is put somewhere safe: staying, they play on from there; leaving, they come back there
		TeleportTarget target = player.getRespawnTarget(true, TeleportTarget.NO_OP);
		if (target.missingRespawnBlock() || target.world().getRegistryKey() != World.OVERWORLD) {
			target = new TeleportTarget(server.getOverworld(), player, TeleportTarget.NO_OP);
		}
		player.stopRiding();
		player.setVelocity(net.minecraft.util.math.Vec3d.ZERO);
		player.fallDistance = 0;
		player.teleportTo(target);
		AmethystMod.LOGGER.info("Ending: {} chose to {}", player.getName().getString(), choice == EndingPackets.Choice.LEAVE ? "leave" : "stay");
	}

	/** For the developer: show the screen again to a player (it changes nothing else). */
	static void reoffer(ServerPlayerEntity player) {
		EndingState state = EndingState.get(player.getServer());
		state.screenPending.add(player.getUuid());
		state.markDirty();
		offer(player);
	}

	static boolean onScreen(ServerPlayerEntity player) {
		return ON_SCREEN.contains(player.getUuid());
	}

	static void reset() {
		TO_REMOVE.clear();
		ON_SCREEN.clear();
	}
}
