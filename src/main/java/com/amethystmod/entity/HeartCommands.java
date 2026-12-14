package com.amethystmod.entity;

import com.amethystmod.AmethystMod;
import com.amethystmod.ending.EndingWorld;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.StoryState;
import com.amethystmod.world.TempleBuilder;
import com.amethystmod.world.TempleDesign;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.SpawnReason;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Developer shortcuts to the Heart of the Amethyst (operators):
 * <ul>
 * <li>{@code /amethyst heart skip}: Amitariel counts as defeated (his tower rift opens, a loaded Amitariel is
 * removed) and you are taken into the temple's arena, in front of the Heart. A temple whose Heart is gone
 * (a {@code /kill}) gets a new one, as long as the ending has not happened in this world.</li>
 * <li>{@code /amethyst heart kill}: the nearest Heart dies as by the lethal hit of its last phase, so its
 * death and (for the temple's Heart, before the ending) the full ending play. In the temple this is the real
 * ending: the arena breaks and the world changes. A plain {@code /kill} skips all of it.</li>
 * </ul>
 */
public final class HeartCommands {
	/** Where {@code skip} puts you: in the arena, 24 blocks in front of the Heart, within its awakening range. */
	private static final Vec3d ARRIVAL = new Vec3d(0.5, TempleDesign.FLOOR_Y + 1, 24.5);
	/** Ticks after arriving before checking that the temple still has its Heart (the entities load after the chunk). */
	private static final int CHECK_DELAY = 40;

	private record Check(UUID player, int due) {
	}

	private static final List<Check> CHECKS = new ArrayList<>();

	private HeartCommands() {
	}

	public static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> commands(dispatcher));
		ServerTickEvents.END_SERVER_TICK.register(HeartCommands::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> CHECKS.clear());
	}

	private static void commands(CommandDispatcher<ServerCommandSource> dispatcher) {
		dispatcher.register(CommandManager.literal("amethyst").requires(s -> s.hasPermissionLevel(2))
				.then(CommandManager.literal("heart")
						.then(CommandManager.literal("skip").executes(ctx -> skip(ctx.getSource())))
						.then(CommandManager.literal("kill").executes(ctx -> kill(ctx.getSource())))));
	}

	// ---- skip -----------------------------------------------------------------------------------------------

	private static int skip(ServerCommandSource source) throws CommandSyntaxException {
		ServerPlayerEntity player = source.getPlayerOrThrow();
		MinecraftServer server = source.getServer();
		ServerWorld amethyst = server.getWorld(AmethystWorld.WORLD);
		if (amethyst == null) {
			source.sendError(Text.literal("The Amethyst world is missing"));
			return 0;
		}
		if (TempleBuilder.busy() || !TempleBuilder.State.get(amethyst).built) {
			source.sendError(Text.literal("The Temple of the Amethyst is still being built; try again in a moment"));
			return 0;
		}
		int removed = 0;
		for (ServerWorld world : server.getWorlds()) {
			for (AmitarielEntity boss : world.getEntitiesByType(ModEntities.AMITARIEL, e -> true)) {
				boss.discard();
				removed++;
			}
		}
		boolean already = StoryState.get(server).amitarielDefeated;
		if (!already) {
			RiftManager.openTowerRift(server.getOverworld());
		}
		player.stopRiding();
		player.setVelocity(Vec3d.ZERO);
		player.fallDistance = 0;
		player.teleport(amethyst, ARRIVAL.x, ARRIVAL.y, ARRIVAL.z, 180.0f, -12.0f);
		int now = server.getTicks();
		CHECKS.removeIf(c -> c.player().equals(player.getUuid()));
		CHECKS.add(new Check(player.getUuid(), now + CHECK_DELAY));
		int gone = removed;
		source.sendFeedback(() -> Text.literal((already ? "Amitariel was already defeated" : "Amitariel counts as defeated")
				+ (gone > 0 ? " (removed " + gone + ")" : "") + "; you are in front of the Heart of the Amethyst"), true);
		if (EndingWorld.storyDone(server)) {
			source.sendFeedback(() -> Text.literal("The ending has already happened in this world: the Heart does not come back"), false);
		}
		AmethystMod.LOGGER.info("{} skipped to the Heart", player.getName().getString());
		return 1;
	}

	/** After arriving: a temple without its Heart (killed outside the story) gets a new one. */
	private static void tick(MinecraftServer server) {
		if (CHECKS.isEmpty()) {
			return;
		}
		int now = server.getTicks();
		List<Check> due = new ArrayList<>();
		CHECKS.removeIf(c -> {
			if (c.due() <= now) {
				due.add(c);
				return true;
			}
			return false;
		});
		for (Check c : due) {
			ServerPlayerEntity player = server.getPlayerManager().getPlayer(c.player());
			ServerWorld amethyst = server.getWorld(AmethystWorld.WORLD);
			if (player == null || amethyst == null || player.getServerWorld() != amethyst || EndingWorld.storyDone(server)) {
				continue;
			}
			BlockPos home = TempleDesign.heartHome();
			if (!amethyst.getEntitiesByType(ModEntities.HEART, new Box(home).expand(40), e -> true).isEmpty()) {
				continue;
			}
			HeartEntity heart = ModEntities.HEART.create(amethyst);
			if (heart == null) {
				continue;
			}
			heart.refreshPositionAndAngles(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 0.0f, 0.0f);
			heart.setHome(home);
			heart.initialize(amethyst, amethyst.getLocalDifficulty(home), SpawnReason.STRUCTURE, null);
			amethyst.spawnEntity(heart);
			// it was killed outside the story: the story has not moved on
			StoryState story = StoryState.get(server);
			if (story.heartDefeated) {
				story.heartDefeated = false;
				StoryState.infectionStopped = false;
				story.markDirty();
			}
			player.sendMessage(Text.literal("The temple had no Heart: a new one stands in the arena"), false);
		}
	}

	// ---- kill -----------------------------------------------------------------------------------------------

	private static int kill(ServerCommandSource source) throws CommandSyntaxException {
		ServerPlayerEntity player = source.getPlayerOrThrow();
		ServerWorld world = player.getServerWorld();
		HeartEntity heart = world.getEntitiesByType(ModEntities.HEART, new Box(player.getBlockPos()).expand(160), HeartEntity::isAlive)
				.stream().min(Comparator.comparingDouble(h -> h.squaredDistanceTo(player))).orElse(null);
		if (heart == null) {
			source.sendError(Text.literal("No Heart within 160 blocks (/amethyst heart skip takes you to the temple's)"));
			return 0;
		}
		// the death and the ending are shown to the players around the Heart: be one of them
		double reach = HeartEntity.deathAudience() - 4;
		Vec3d feet = heart.getPos();
		if (player.squaredDistanceTo(feet) > reach * reach) {
			player.stopRiding();
			player.setVelocity(Vec3d.ZERO);
			player.fallDistance = 0;
			player.teleport(world, feet.x, feet.y, feet.z + 24, 180.0f, -12.0f);
		}
		if (!heart.forceDeath(world)) {
			source.sendError(Text.literal("This Heart is already dying or in its ending"));
			return 0;
		}
		boolean story = world.getRegistryKey() == AmethystWorld.WORLD && !EndingWorld.storyDone(source.getServer());
		source.sendFeedback(() -> Text.literal(story
				? "The Heart falls: the ending plays (in the temple this is the real ending, the world changes)"
				: "The Heart falls"), true);
		return 1;
	}
}
