package com.amethystmod.ending;

import com.amethystmod.cutscene.Cutscene;
import com.amethystmod.cutscene.CutsceneDirector;
import com.amethystmod.world.AmethystWorld;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /endingtest} (operators): look at the ending's points and preview its screen and debris without
 * changing the world. The {@code world} branch, which does change the world (builds the site, wrecks the
 * arena, plays the story ending), exists only when the server runs with {@code -Damethystmod.endingtest=...}:
 * use it in a throwaway test world, never in one you play.
 */
final class EndingTestCommand {
	static final boolean WORLD_TESTS = System.getProperty("amethystmod.endingtest") != null;
	private static final Map<UUID, Integer> SHOWING = new HashMap<>();
	private static final ParticleEffect GOLD = new DustParticleEffect(new Vector3f(1.0f, 0.8f, 0.3f), 1.6f);
	private static final ParticleEffect VIOLET = new DustParticleEffect(new Vector3f(0.75f, 0.35f, 1.0f), 2.0f);
	private static final ParticleEffect WHITE = new DustParticleEffect(new Vector3f(1.0f, 1.0f, 1.0f), 1.0f);

	private EndingTestCommand() {
	}

	static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> commands(dispatcher));
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (SHOWING.isEmpty() || server.getTicks() % 10 != 0) {
				return;
			}
			SHOWING.replaceAll((id, left) -> left - 10);
			SHOWING.entrySet().removeIf(e -> {
				ServerPlayerEntity p = server.getPlayerManager().getPlayer(e.getKey());
				if (p == null || e.getValue() <= 0) {
					return true;
				}
				draw(p);
				return false;
			});
		});
	}

	private static void commands(CommandDispatcher<ServerCommandSource> dispatcher) {
		LiteralArgumentBuilder<ServerCommandSource> root = CommandManager.literal("endingtest").requires(s -> s.hasPermissionLevel(2))
				.then(CommandManager.literal("points").executes(ctx -> points(ctx.getSource())))
				.then(CommandManager.literal("tp").executes(ctx -> tp(ctx.getSource().getPlayerOrThrow())))
				.then(CommandManager.literal("screen").executes(ctx -> {
					ServerPlayNetworking.send(ctx.getSource().getPlayerOrThrow(), new EndingPackets.Screen(true));
					return 1;
				}))
				.then(CommandManager.literal("debris")
						.executes(ctx -> debris(ctx.getSource(), 1))
						.then(CommandManager.argument("stage", IntegerArgumentType.integer(1, 3))
								.executes(ctx -> debris(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "stage")))))
				.then(CommandManager.literal("status").executes(ctx -> status(ctx.getSource())));
		if (WORLD_TESTS) {
			root.then(CommandManager.literal("world")
					.then(CommandManager.literal("site").executes(ctx -> {
						ServerWorld world = amethyst(ctx.getSource());
						EndingState state = EndingState.get(world.getServer());
						state.siteVersion = 0;
						EndingWorld.ensureSite(world);
						ctx.getSource().sendFeedback(() -> Text.literal("Site built (into air only)"), true);
						return 1;
					}))
					.then(CommandManager.literal("scene").executes(ctx -> scene(ctx.getSource())))
					.then(CommandManager.literal("stage").then(CommandManager.argument("stage", IntegerArgumentType.integer(1, 3))
							.executes(ctx -> stage(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "stage"), false))
							.then(CommandManager.literal("skip")
									.executes(ctx -> stage(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "stage"), true)))))
					.then(CommandManager.literal("restore").executes(ctx -> {
						EndingState state = EndingState.get(ctx.getSource().getServer());
						if (state.done) {
							ctx.getSource().sendError(Text.literal("The ending happened in this world: it is never undone"));
							return 0;
						}
						EndingRuin.queueRestore(ctx.getSource().getServer());
						ctx.getSource().sendFeedback(() -> Text.literal("Putting the arena back"), true);
						return 1;
					}))
					.then(CommandManager.literal("screen").executes(ctx -> {
						EndingAftermath.reoffer(ctx.getSource().getPlayerOrThrow());
						return 1;
					})));
		}
		dispatcher.register(root);
	}

	private static ServerWorld amethyst(ServerCommandSource source) {
		ServerWorld world = source.getServer().getWorld(AmethystWorld.WORLD);
		if (world == null) {
			throw new IllegalStateException("no Amethyst world");
		}
		return world;
	}

	private static int points(ServerCommandSource source) {
		EndingWorld.Layout l = EndingWorld.templeLayout();
		double dist = Math.sqrt(l.impact().squaredDistanceTo(l.giant().x, l.impact().y, l.giant().z));
		double eye = l.impact().y + 1.62;
		double top = Math.toDegrees(Math.atan2(l.giant().y + EndingSite.GIANT_HEIGHT - eye, dist));
		source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
				"Ending (Amethyst world, temple at 0 0):%n arena %s%n giant_base %s%n impact %s%n rift %s%n yaw %.1f (from the platform to the arena)"
						+ "%n platform %.1f blocks from the centre; the giant's top (%d high) at %.0f deg up from the eyes: pitch -29, fov 75 frames it"
						+ "%n flight through the wall: yaw %.0f, height 9, diameter about 6", fmt(l.arena()), fmt(l.giant()), fmt(l.impact()), fmt(l.rift()), l.yaw(),
				dist, (int) EndingSite.GIANT_HEIGHT, top, l.yaw())).formatted(Formatting.LIGHT_PURPLE), false);
		ServerPlayerEntity player = source.getPlayer();
		if (player != null && player.getServerWorld().getRegistryKey() == AmethystWorld.WORLD) {
			SHOWING.put(player.getUuid(), 200);
			draw(player);
			source.sendFeedback(() -> Text.literal("Shown for 10 s: violet = arena and the giant's height, gold = impact and the player spots, white = the breach's edges"), false);
		}
		return 1;
	}

	private static String fmt(Vec3d v) {
		return String.format(Locale.ROOT, "%.1f %.1f %.1f", v.x, v.y, v.z);
	}

	private static void draw(ServerPlayerEntity player) {
		ServerWorld world = player.getServerWorld();
		if (world.getRegistryKey() != AmethystWorld.WORLD) {
			return;
		}
		Vec3d g = EndingSite.ARENA;
		for (int h = 0; h <= EndingSite.GIANT_HEIGHT; h += 3) {
			world.spawnParticles(player, VIOLET, true, g.x, g.y + h, g.z, 1, 0, 0, 0, 0);
		}
		Vec3d i = EndingSite.IMPACT;
		world.spawnParticles(player, ParticleTypes.END_ROD, true, i.x, i.y + 0.1, i.z, 6, 0.2, 0.0, 0.2, 0.0);
		List<Vec3d> spots = EndingSite.allSpots();
		for (Vec3d s : spots) {
			world.spawnParticles(player, GOLD, true, s.x, s.y + 0.2, s.z, 1, 0, 0, 0, 0);
		}
		// Outline the opening at the point where the trajectory crosses the wall.
		for (int point = 0; point < 24; point++) {
			double q = Math.PI * point / 12;
			double a = Math.toRadians(EndingSite.AZIMUTH) + (.4 + 3 * Math.cos(q)) / 32;
			world.spawnParticles(player, WHITE, true, Math.cos(a) * 32 + .5, g.y + 9 + 3 * Math.sin(q),
					Math.sin(a) * 32 + .5, 1, 0, 0, 0, 0);
		}
	}

	private static int tp(ServerPlayerEntity player) {
		ServerWorld world = player.getServer().getWorld(AmethystWorld.WORLD);
		if (world == null) {
			return 0;
		}
		Vec3d i = EndingSite.IMPACT;
		player.teleport(world, i.x, i.y, i.z, EndingSite.YAW, -29.0f);
		if (!EndingSite.present(world)) {
			player.sendMessage(Text.literal("The platform is not built here yet (it is built once the temple stands)").formatted(Formatting.RED));
		}
		return 1;
	}

	private static int debris(ServerCommandSource source, int stage) {
		ServerPlayerEntity player = source.getPlayer();
		if (player == null) {
			return 0;
		}
		ServerPlayNetworking.send(player, EndingRuin.preview(stage, 120));
		source.sendFeedback(() -> Text.literal("Debris of stage " + stage + " (client only: the blocks stay)"), false);
		return 1;
	}

	private static int status(ServerCommandSource source) {
		EndingState s = EndingState.get(source.getServer());
		source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
				"Ending: done %s, site version %d, scene active %s, stages done %s%s%s, queue %s, participants %d, screens waiting %d",
				s.done, s.siteVersion, s.sceneActive, s.applied(1) ? "1" : "-", s.applied(2) ? "2" : "-", s.applied(3) ? "3" : "-",
				s.queue, s.participants.size(), s.screenPending.size())), false);
		return 1;
	}

	private static int stage(ServerCommandSource source, int stage, boolean skip) {
		EndingRuin.queueBreak(source.getServer(), stage, skip);
		source.sendFeedback(() -> Text.literal("Breaking stage " + stage + (skip ? " (fast)" : "")), true);
		return 1;
	}

	/** The whole ending, story included, on the demo scene with everyone in the Amethyst world near the temple. */
	private static int scene(ServerCommandSource source) {
		ServerWorld world = amethyst(source);
		if (EndingWorld.storyDone(source.getServer())) {
			source.sendError(Text.literal("The ending already happened in this world"));
			return 0;
		}
		List<ServerPlayerEntity> players = world.getPlayers(p -> p.squaredDistanceTo(EndingSite.ARENA) < 128 * 128 && !p.isSpectator());
		EndingWorld.Layout layout = EndingWorld.prepare(world, EndingSite.ARENA, EndingSite.YAW);
		Cutscene.Builder b = Cutscene.builder(CutsceneDirector.ENDING_DEMO, CutsceneDirector.ENDING_DEMO_TICKS).world(world).viewers(players);
		EndingWorld.stageFinale(b, world, layout);
		b.onEnd((s, outcome) -> {
					if (outcome.completed()) {
						EndingWorld.finish(s);
					} else {
						EndingWorld.cancel(s);
					}
				})
				.start();
		source.sendFeedback(() -> Text.literal("The ending plays for " + players.size() + " player(s): this world changes for good"), true);
		return 1;
	}
}
