package com.amethystmod.cutscene;

import com.amethystmod.AmethystMod;
import com.amethystmod.entity.HeartEntity;
import com.amethystmod.entity.ModEntities;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import com.amethystmod.ending.EndingPackets;
import com.amethystmod.ending.EndingRehearsal;
import com.amethystmod.ending.EndingWorld;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.command.argument.IdentifierArgumentType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps the running {@link Cutscene}s: ticks them, keeps their players safe and out of the fight, releases a
 * player who dies, leaves, changes world or respawns, ends everything when the server stops, and owns the
 * {@code /cutscene} developer command.
 */
public final class CutsceneDirector {
	/** The built-in scene that only holds the players and turns their view to a target (the old scenes). */
	public static final Identifier LOOK_AT = Identifier.of(AmethystMod.MOD_ID, "look_at");
	public static final Identifier HEART_INTRO = Identifier.of(AmethystMod.MOD_ID, "heart_intro");
	public static final Identifier ENDING_DEMO = Identifier.of(AmethystMod.MOD_ID, "ending_demo");
	public static final int HEART_INTRO_TICKS = 140;
	public static final int ENDING_DEMO_TICKS = 1540;

	private static final Map<Integer, Cutscene> SESSIONS = new LinkedHashMap<>();
	private static final Map<UUID, Cutscene> BY_PLAYER = new HashMap<>();
	private static int nextId = ThreadLocalRandom.current().nextInt(1, 1 << 20);

	/** How a developer command starts a known scene from where its player stands. */
	@FunctionalInterface
	public interface Launcher {
		Cutscene.Builder build(ServerPlayerEntity source, String arg);
	}

	private static final Map<Identifier, Launcher> LAUNCHERS = new LinkedHashMap<>();

	private CutsceneDirector() {
	}

	public static void register() {
		CutscenePackets.register();
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			for (Cutscene c : new ArrayList<>(SESSIONS.values())) {
				c.tick();
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> leave(handler.player.getUuid(), false));
		ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> leave(player, Cutscene.Outcome.CANCELLED));
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> leave(newPlayer, Cutscene.Outcome.CANCELLED));
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayerEntity player) {
				leave(player, Cutscene.Outcome.CANCELLED);
			}
		});
		// a watching player takes no harm (and so no knockback); /kill and the void still work
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
				!(entity instanceof ServerPlayerEntity player && BY_PLAYER.containsKey(player.getUuid())
						&& !source.isIn(DamageTypeTags.BYPASSES_INVULNERABILITY)));
		// and cannot touch the fight or the world while the scene runs
		AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> locked(player) ? ActionResult.FAIL : ActionResult.PASS);
		UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> locked(player) ? ActionResult.FAIL : ActionResult.PASS);
		UseBlockCallback.EVENT.register((player, world, hand, hit) -> locked(player) ? ActionResult.FAIL : ActionResult.PASS);
		AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> locked(player) ? ActionResult.FAIL : ActionResult.PASS);
		UseItemCallback.EVENT.register((player, world, hand) -> locked(player)
				? TypedActionResult.fail(player.getStackInHand(hand)) : TypedActionResult.pass(player.getStackInHand(hand)));
		PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> !locked(player));
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> endAll());
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			SESSIONS.clear();
			BY_PLAYER.clear();
		});

		ServerPlayNetworking.registerGlobalReceiver(CutscenePackets.SkipVote.ID, (payload, context) -> {
			Cutscene c = BY_PLAYER.get(context.player().getUuid());
			if (c != null && c.id == payload.session()) {
				c.vote(context.player());
			}
		});
		ServerPlayNetworking.registerGlobalReceiver(CutscenePackets.Abort.ID, (payload, context) -> {
			Cutscene c = BY_PLAYER.get(context.player().getUuid());
			if (c != null && c.id == payload.session()) {
				AmethystMod.LOGGER.warn("Cutscene {} #{}: {} cannot play it: {}", c.scene, c.id, context.player().getName().getString(),
						payload.reason());
				c.removeViewer(context.player().getUuid(), true, Cutscene.Outcome.CANCELLED);
			}
		});

		defineLaunchers();
		CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> commands(dispatcher));
	}

	// ---- the bookkeeping Cutscene uses ------------------------------------------------------------

	static int nextId() {
		nextId = nextId >= Integer.MAX_VALUE - 1 ? 1 : nextId + 1;
		return nextId;
	}

	static void add(Cutscene c) {
		SESSIONS.put(c.id, c);
	}

	static void remove(Cutscene c) {
		SESSIONS.remove(c.id);
	}

	static void remember(UUID player, Cutscene c) {
		BY_PLAYER.put(player, c);
	}

	static void forget(UUID player, Cutscene c) {
		BY_PLAYER.remove(player, c);
	}

	// ---- public questions -----------------------------------------------------------------------

	/** The scene this player watches, or null. */
	public static Cutscene of(PlayerEntity player) {
		return player.getWorld().isClient ? null : BY_PLAYER.get(player.getUuid());
	}

	/** Whether the player is held by a scene (server side): no attacks, no use, no damage. */
	public static boolean locked(PlayerEntity player) {
		return !player.getWorld().isClient && BY_PLAYER.containsKey(player.getUuid());
	}

	/** Takes the player out of the scene they watch, if any. */
	public static void leave(ServerPlayerEntity player, Cutscene.Outcome why) {
		Cutscene c = BY_PLAYER.get(player.getUuid());
		if (c != null) {
			c.removeViewer(player.getUuid(), true, why);
		}
	}

	private static void leave(UUID player, boolean tell) {
		Cutscene c = BY_PLAYER.get(player);
		if (c != null) {
			c.removeViewer(player, tell, Cutscene.Outcome.CANCELLED);
		}
	}

	public static List<Cutscene> running() {
		return new ArrayList<>(SESSIONS.values());
	}

	private static void endAll() {
		for (Cutscene c : new ArrayList<>(SESSIONS.values())) {
			c.end(Cutscene.Outcome.CANCELLED);
		}
	}

	/** Lets {@code /cutscene play <id>} start a scene from where the player stands. */
	public static void defineLauncher(Identifier scene, Launcher launcher) {
		LAUNCHERS.put(scene, launcher);
	}

	// ---- developer scenes -----------------------------------------------------------------------

	private static void defineLaunchers() {
		// the Heart's intro as a preview: only the picture and the sound, the Heart itself does not change
		defineLauncher(HEART_INTRO, (source, arg) -> {
			ServerWorld world = source.getServerWorld();
			HeartEntity heart = world.getEntitiesByType(ModEntities.HEART, new Box(source.getBlockPos()).expand(128), e -> e.isAlive())
					.stream().min(Comparator.comparingDouble(e -> e.squaredDistanceTo(source))).orElse(null);
			Cutscene.Builder b = Cutscene.builder(HEART_INTRO, HEART_INTRO_TICKS).world(world).debug();
			if (heart != null) {
				b.follow("heart", heart, Vec3d.ZERO, 0.0f, false).point("arena", heart.getPos(), 0.0f);
			} else {
				Vec3d at = ahead(source, 20);
				b.point("heart", at, 0.0f).point("arena", at, 0.0f);
			}
			return b;
		});
		defineLauncher(ENDING_DEMO, CutsceneDirector::endingInPlace);
	}

	/**
	 * The ending's shots in place, from where the player stands looking forward (the player's spot is the impact
	 * site, the arena 96 blocks ahead): no blocks change and nothing of the story is touched. For the full rehearsal
	 * in the real temple use {@code /cutscene demo}. {@code arg}: the giant's form, apotheosis, humanoid or leviathan.
	 */
	private static Cutscene.Builder endingInPlace(ServerPlayerEntity source, String arg) {
		ServerWorld world = source.getServerWorld();
		float yaw = Math.round(source.getYaw());
		Cutscene.Builder b = Cutscene.builder(ENDING_DEMO, ENDING_DEMO_TICKS).world(world).debug();
		EndingWorld.stageRehearsal(b, EndingWorld.standIn(source.getPos(), yaw), giantVariant(arg));
		return b.mark(ENDING_DEMO_TICKS - 1, (scene, skipping) -> previewChoices(scene));
	}

	public static String giantVariant(String arg) {
		return "humanoid".equals(arg) || "leviathan".equals(arg) ? arg : "apotheosis";
	}

	public static void previewChoices(Cutscene scene) {
		for (ServerPlayerEntity viewer : scene.viewers()) {
			if (ServerPlayNetworking.canSend(viewer, EndingPackets.Screen.ID)) {
				ServerPlayNetworking.send(viewer, new EndingPackets.Screen(true));
			}
		}
	}

	/** Turns a local vector by a Minecraft yaw (local +Z is where yaw looks). */
	public static Vec3d rotate(Vec3d local, float yaw) {
		double r = Math.toRadians(yaw);
		double cos = Math.cos(r), sin = Math.sin(r);
		return new Vec3d(local.x * cos - local.z * sin, local.y, local.x * sin + local.z * cos);
	}

	private static Vec3d ahead(ServerPlayerEntity player, double distance) {
		return player.getPos().add(rotate(new Vec3d(0, 0, distance), player.getYaw()));
	}

	// ---- /cutscene ------------------------------------------------------------------------------

	private static void commands(CommandDispatcher<ServerCommandSource> dispatcher) {
		dispatcher.register(CommandManager.literal("cutscene").requires(s -> s.hasPermissionLevel(2))
				.then(CommandManager.literal("play")
						.then(CommandManager.argument("scene", IdentifierArgumentType.identifier())
								.suggests((ctx, b) -> CommandSource.suggestIdentifiers(LAUNCHERS.keySet(), b))
								.executes(ctx -> play(ctx, null, ""))
								.then(CommandManager.argument("targets", EntityArgumentType.players())
										.executes(ctx -> play(ctx, EntityArgumentType.getPlayers(ctx, "targets"), "")))))
				.then(CommandManager.literal("demo")
						.executes(ctx -> demo(ctx, "apotheosis"))
						.then(CommandManager.argument("variant", StringArgumentType.word())
								.suggests((ctx, b) -> CommandSource.suggestMatching(List.of("apotheosis", "humanoid", "leviathan"), b))
								.executes(ctx -> demo(ctx, StringArgumentType.getString(ctx, "variant")))))
				.then(CommandManager.literal("preview")
						.then(CommandManager.argument("scene", IdentifierArgumentType.identifier())
								.then(CommandManager.argument("ticks", IntegerArgumentType.integer(1, 20 * 600))
										.executes(ctx -> preview(ctx, null))
										.then(CommandManager.argument("targets", EntityArgumentType.players())
												.executes(ctx -> preview(ctx, EntityArgumentType.getPlayers(ctx, "targets")))))))
				.then(CommandManager.literal("stop")
						.executes(ctx -> stop(ctx, false))
						.then(CommandManager.literal("all").executes(ctx -> stop(ctx, true))))
				.then(CommandManager.literal("pause").executes(ctx -> pause(ctx, true)))
				.then(CommandManager.literal("resume").executes(ctx -> pause(ctx, false)))
				.then(CommandManager.literal("seek")
						.then(CommandManager.argument("tick", IntegerArgumentType.integer(0))
								.executes(ctx -> seek(ctx, IntegerArgumentType.getInteger(ctx, "tick")))))
				.then(CommandManager.literal("list").executes(CutsceneDirector::list)));
	}

	private static int play(CommandContext<ServerCommandSource> ctx, Collection<ServerPlayerEntity> targets, String arg)
			throws CommandSyntaxException {
		ServerPlayerEntity source = ctx.getSource().getPlayerOrThrow();
		Identifier scene = IdentifierArgumentType.getIdentifier(ctx, "scene");
		Launcher launcher = LAUNCHERS.get(scene);
		if (launcher == null) {
			ctx.getSource().sendError(Text.literal("No launcher for " + scene + ": use /cutscene preview <scene> <ticks>"));
			return 0;
		}
		return launch(ctx, launcher.build(source, arg), targets == null ? List.of(source) : targets);
	}

	/** The full ending rehearsal in the real temple: the player is taken there and brought back (see EndingRehearsal). */
	private static int demo(CommandContext<ServerCommandSource> ctx, String variant) throws CommandSyntaxException {
		ServerPlayerEntity source = ctx.getSource().getPlayerOrThrow();
		return EndingRehearsal.start(source, giantVariant(variant), ctx.getSource());
	}

	/** Any scene file, every point placed where the player stands (for writing new scenes). */
	private static int preview(CommandContext<ServerCommandSource> ctx, Collection<ServerPlayerEntity> targets) throws CommandSyntaxException {
		ServerPlayerEntity source = ctx.getSource().getPlayerOrThrow();
		Identifier scene = IdentifierArgumentType.getIdentifier(ctx, "scene");
		int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
		float yaw = Math.round(source.getYaw());
		Vec3d at = source.getPos();
		Cutscene.Builder b = Cutscene.builder(scene, ticks).world(source.getServerWorld()).debug();
		if (scene.equals(ENDING_DEMO)) {
			b.point(EndingWorld.STAGE, at, yaw).param("giant", "apotheosis").param(EndingWorld.RUIN, EndingWorld.RUIN_NONE);
		}
		for (String name : List.of("arena", "heart", "impact", "ricardo", "rift")) {
			b.point(name, at, yaw);
		}
		return launch(ctx, b, targets == null ? List.of(source) : targets);
	}

	private static int launch(CommandContext<ServerCommandSource> ctx, Cutscene.Builder b, Collection<ServerPlayerEntity> targets) {
		Cutscene c = b.viewers(targets).start();
		ctx.getSource().sendFeedback(() -> Text.literal("Started " + c), false);
		return c.id;
	}

	private static Cutscene mine(CommandContext<ServerCommandSource> ctx) throws CommandSyntaxException {
		Cutscene c = BY_PLAYER.get(ctx.getSource().getPlayerOrThrow().getUuid());
		if (c == null) {
			ctx.getSource().sendError(Text.literal("You are not in a cutscene"));
		}
		return c;
	}

	private static int stop(CommandContext<ServerCommandSource> ctx, boolean all) throws CommandSyntaxException {
		if (all) {
			int n = SESSIONS.size();
			endAll();
			ctx.getSource().sendFeedback(() -> Text.literal("Stopped " + n + " cutscene(s)"), false);
			return n;
		}
		Cutscene c = mine(ctx);
		if (c == null) {
			return 0;
		}
		c.end(Cutscene.Outcome.CANCELLED);
		ctx.getSource().sendFeedback(() -> Text.literal("Stopped " + c.scene), false);
		return 1;
	}

	private static int pause(CommandContext<ServerCommandSource> ctx, boolean paused) throws CommandSyntaxException {
		Cutscene c = mine(ctx);
		if (c == null) {
			return 0;
		}
		if (!c.debug) {
			ctx.getSource().sendError(Text.literal("Only developer scenes can be paused"));
			return 0;
		}
		c.setPaused(paused);
		ctx.getSource().sendFeedback(() -> Text.literal((paused ? "Paused " : "Resumed ") + c), false);
		return 1;
	}

	private static int seek(CommandContext<ServerCommandSource> ctx, int tick) throws CommandSyntaxException {
		Cutscene c = mine(ctx);
		if (c == null) {
			return 0;
		}
		if (!c.debug) {
			ctx.getSource().sendError(Text.literal("Only developer scenes can be rewound"));
			return 0;
		}
		c.seek(MathHelper.clamp(tick, 0, c.duration - 1));
		ctx.getSource().sendFeedback(() -> Text.literal("Now at " + c), false);
		return 1;
	}

	private static int list(CommandContext<ServerCommandSource> ctx) {
		if (SESSIONS.isEmpty()) {
			ctx.getSource().sendFeedback(() -> Text.literal("No cutscenes running"), false);
		}
		for (Cutscene c : SESSIONS.values()) {
			ctx.getSource().sendFeedback(() -> Text.literal(c.toString()), false);
		}
		return SESSIONS.size();
	}
}
