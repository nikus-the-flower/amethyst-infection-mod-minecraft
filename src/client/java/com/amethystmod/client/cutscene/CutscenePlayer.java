package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import com.mojang.blaze3d.systems.RenderSystem;
import com.amethystmod.client.ClientFx;
import com.amethystmod.client.ShaderCompat;
import com.amethystmod.cutscene.Cutscene;
import com.amethystmod.cutscene.CutsceneDirector;
import com.amethystmod.cutscene.CutscenePackets;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Plays the scene the server started, on this client: its own clock (kept in step with the server), the camera
 * every frame, the actors and effects, sound and shake on time, and the screen tracks ({@link CutsceneHud}).
 * Every way out (the end, a skip, death, leaving, a world change, a lost server, a broken file) goes through
 * {@link #stop}, and nothing of the game is changed while a scene runs except the client-only entities of its
 * effects: camera, field of view, HUD, hand and controls simply return to normal once the scene is gone.
 */
public final class CutscenePlayer {
	/** A one-shot moment older than this (ticks) when the clock jumps over it is dropped, not played late. */
	private static final float STALE = 10.0f;
	/** Without a word from the server for this long (ticks, while not paused) the scene ends on its own. */
	private static final int LOST = 80;
	/** Holding the skip key this long (ticks) asks to skip. */
	static final int SKIP_HOLD = 20;

	private static Session current;
	/** The scene played last (for /cutscenekey to measure from its points). */
	private static Session last;
	/** Ticks of the black fade that covers the jump after a skip. */
	private static int afterFade;
	private static float lastTickDelta;
	private static float lastVanillaFov = 70.0f;
	/** Set by the server's end message just before {@link #stop}: whether the scene was seen (finished or skipped). */
	private static boolean finishing;
	/** Whether the scene stopped last was seen to its end or skipped (not cancelled, lost or broken off). */
	private static boolean lastCompleted;

	private CutscenePlayer() {
	}

	/** The scene being played, or null. */
	@Nullable
	public static SceneView current() {
		return current;
	}

	static Session session() {
		return current;
	}

	static Session last() {
		return last;
	}

	static int afterFade() {
		return afterFade;
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(CutscenePackets.Start.ID, (payload, context) -> start(payload));
		ClientPlayNetworking.registerGlobalReceiver(CutscenePackets.Sync.ID, (payload, context) -> {
			if (current != null && current.id == payload.session()) {
				current.sync(payload.elapsed(), payload.paused(), payload.seek());
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(CutscenePackets.Anchor.ID, (payload, context) -> {
			if (current != null && current.id == payload.session()) {
				current.anchors.put(payload.anchor().name(), payload.anchor());
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(CutscenePackets.End.ID, (payload, context) -> {
			if (current != null && current.id == payload.session()) {
				int o = payload.outcome();
				finishing = o >= 0 && o < Cutscene.Outcome.values().length && Cutscene.Outcome.values()[o].completed();
				stop(payload.outcome() == Cutscene.Outcome.SKIPPED.ordinal() ? "skipped" : "ended",
						payload.outcome() == Cutscene.Outcome.SKIPPED.ordinal());
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(CutscenePackets.SkipStatus.ID, (payload, context) -> {
			if (current != null && current.id == payload.session()) {
				current.votes = payload.votes();
				current.needed = payload.needed();
				current.voted |= payload.mine();
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			stop("disconnected", false);
			last = null;
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> stop("joined a server", false));
		ClientTickEvents.START_CLIENT_TICK.register(client -> {
			// held in place on this side too: pushes and knockback do not move a watching player
			if (current != null && client.player != null && !client.isPaused()) {
				Vec3d v = client.player.getVelocity();
				client.player.setVelocity(0, Math.min(v.y, 0), 0);
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(CutscenePlayer::tick);
		// Render the forming giant into the opaque scene before the dome glass writes depth.
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			if (behindGlass()) renderWorld(context);
		});
		WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> {
			if (!behindGlass()) renderWorld(context);
		});
		Placeholders.register();
	}

	// ---- start and stop ---------------------------------------------------------------------------

	private static void start(CutscenePackets.Start packet) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.world == null) {
			return;
		}
		if (current != null) {
			stop("replaced by " + packet.scene(), false);
		}
		SceneDef def = null;
		boolean look = packet.scene().equals(CutsceneDirector.LOOK_AT);
		if (!look) {
			def = SceneLibrary.get(packet.scene());
			String problem = def == null ? SceneLibrary.problem(packet.scene()) : missingPoints(def, packet);
			if (problem != null) {
				AmethystMod.LOGGER.error("Cannot play cutscene {}: {}", packet.scene(), problem);
				client.player.sendMessage(Text.literal("Cutscene " + packet.scene() + " cannot play: " + problem).formatted(Formatting.RED), false);
				ClientPlayNetworking.send(new CutscenePackets.Abort(packet.session(), problem.length() > 500 ? problem.substring(0, 500) : problem));
				return;
			}
			if (def.duration != packet.duration()) {
				AmethystMod.LOGGER.warn("Cutscene {}: the file says {} ticks, the server {} (the server's length wins)", packet.scene(),
						def.duration, packet.duration());
			}
		}
		current = new Session(packet, def, look, client.world);
		afterFade = 0;
		ClientPlayerEntity player = client.player;
		if (client.interactionManager != null) {
			if (player.isUsingItem()) {
				client.interactionManager.stopUsingItem(player);
			}
			client.interactionManager.cancelBlockBreaking();
		}
	}

	@Nullable
	private static String missingPoints(SceneDef def, CutscenePackets.Start packet) {
		List<String> missing = new ArrayList<>();
		for (String name : def.anchors) {
			if (!name.equals(SceneParser.PLAYER_EYE) && packet.anchors().stream().noneMatch(a -> a.name().equals(name))) {
				missing.add(name);
			}
		}
		return missing.isEmpty() ? null : "the server did not send the point(s) " + missing;
	}

	/** Ends the scene on this client, whatever the reason. Safe to call at any time, any number of times. */
	public static void stop(String why, boolean skipped) {
		Session s = current;
		if (s == null) {
			return;
		}
		current = null;
		last = s;
		lastCompleted = finishing;
		finishing = false;
		AmethystMod.LOGGER.debug("Cutscene {} #{} stopped: {}", s.sceneId, s.id, why);
		for (CutsceneActorRenderer r : CutsceneActors.all()) {
			try {
				r.end(s);
			} catch (RuntimeException e) {
				AmethystMod.LOGGER.error("Cutscene actor cleanup failed", e);
			}
		}
		for (CutsceneEffect e : CutsceneEffects.all()) {
			try {
				e.end(s);
			} catch (RuntimeException ex) {
				AmethystMod.LOGGER.error("Cutscene effect cleanup failed", ex);
			}
		}
		for (Entity e : s.temporary) {
			if (!e.isRemoved()) {
				e.discard();
			}
		}
		s.temporary.clear();
		ClientFx.stopShake();
		afterFade = skipped ? 12 : 0;
	}

	// ---- the clock ----------------------------------------------------------------------------------

	private static void tick(MinecraftClient client) {
		if (afterFade > 0 && !client.isPaused()) {
			afterFade--;
		}
		Session s = current;
		if (s == null) {
			return;
		}
		if (client.world != s.world || client.player == null) {
			stop("the world changed", false);
			return;
		}
		if (client.player.isDead()) {
			stop("the player died", false);
			return;
		}
		if (client.isPaused()) {
			return;
		}
		if (!s.serverPaused) {
			s.syncAge++;
			float target = s.syncElapsed + s.syncAge;
			float err = target - s.time;
			if (Math.abs(err) > 20) {
				// far off (a long lag): jump; the one-shot moments passed on the way are dropped as stale
				s.time = target;
			} else {
				s.time += 1.0f + MathHelper.clamp(err * 0.1f, -0.5f, 0.5f);
			}
		}
		if (++s.sinceSync > LOST) {
			AmethystMod.LOGGER.warn("Cutscene {} #{}: no word from the server, ending it here", s.sceneId, s.id);
			stop("lost the server", false);
			return;
		}
		if (s.time > s.duration + 40) {
			stop("ran past its end", false);
			return;
		}
		// skipping: hold the key; in a group, everyone must agree (the server counts)
		if (s.skippable && !s.voted) {
			boolean holding = client.currentScreen == null && CutsceneInput.skipHeld();
			s.skipHold = holding ? s.skipHold + 1 : Math.max(0, s.skipHold - 2);
			if (s.skipHold >= SKIP_HOLD) {
				s.voted = true;
				ClientPlayNetworking.send(new CutscenePackets.SkipVote(s.id));
			}
		}
		if (s.def != null && s.def.skipHint && s.skippable && CutsceneInput.anyKeyTapped()) {
			s.hintTicks = 60;
		} else if (s.hintTicks > 0) {
			s.hintTicks--;
		}
	}

	// ---- every frame --------------------------------------------------------------------------------

	/** Called once a frame before the camera is placed (from the camera's update). */
	public static void frame(float tickDelta) {
		lastTickDelta = tickDelta;
		Session s = current;
		if (s != null) {
			try {
				s.frame(tickDelta);
			} catch (RuntimeException e) {
				AmethystMod.LOGGER.error("Cutscene {} failed to play, ending it", s.sceneId, e);
				ClientPlayNetworking.send(new CutscenePackets.Abort(s.id, "client error: " + e));
				stop("error", false);
			}
		}
	}

	/** The scene's camera this frame, or null to leave the camera to the game. */
	@Nullable
	public static CameraRig.Shot shot() {
		Session s = current;
		return s != null && s.shot.free ? s.shot : null;
	}

	/** Whether the player's own body is drawn while the scene's camera is free. */
	public static boolean showBody() {
		return current != null && current.body;
	}

	/** Whether the vanilla first-person hand should be hidden. */
	public static boolean hideHand() {
		return current != null && !current.hand;
	}

	/**
	 * Whether the scene stopped last was seen to its end or skipped, as the server said. False when it was
	 * cancelled, or stopped on this side (death, a lost connection, a changed world, an error). For the effects'
	 * {@code end}, which runs inside {@link #stop}.
	 */
	public static boolean lastCompleted() {
		return lastCompleted;
	}

	/**
	 * Whether the world should not draw this entity now. The ending is staged in the real world: its actors stand
	 * in for the players and the Heart, so the real ones (and every player's held items with them) are not drawn,
	 * nor the temple's creatures and loose drops around the scene.
	 */
	public static boolean hidesEntity(Entity e) {
		Session s = current;
		if (s == null || !s.ending || e instanceof HeroPuppet || s.temporary.contains(e)) {
			return false;
		}
		if (e instanceof PlayerEntity) {
			return true;
		}
		boolean ours = Registries.ENTITY_TYPE.getId(e.getType()).getNamespace().equals(AmethystMod.MOD_ID);
		if (!ours && !(e instanceof ItemEntity) && !(e instanceof ExperienceOrbEntity)) {
			return false;
		}
		return near(e, s.point("arena"), 52) || near(e, s.point("stage"), 24);
	}

	private static boolean near(Entity e, @Nullable Vec3d p, double r) {
		return p != null && e.squaredDistanceTo(p) < r * r;
	}

	/** Whether the player's controls are taken (walking, looking, attacking, using). */
	public static boolean locksInput() {
		return current != null;
	}

	public static boolean hidesHud() {
		Session s = current;
		return s != null && s.def != null && s.inAny(s.def.hideHud);
	}

	/** The field of view to use, given the game's own. */
	public static double fov(double vanilla) {
		lastVanillaFov = (float) vanilla;
		Session s = current;
		if (s == null || !s.shot.free || Float.isNaN(s.shot.fov)) {
			return vanilla;
		}
		if (s.ending) {
			var window = MinecraftClient.getInstance().getWindow();
			double aspect = (double)window.getFramebufferWidth()/Math.max(1,window.getFramebufferHeight());
			if (aspect < 4.0/3) {
				double lens = Math.tan(Math.toRadians(s.shot.fov * .5));
				return Math.min(120, Math.toDegrees(2*Math.atan(lens * 4/(3*aspect))));
			}
		}
		return s.shot.fov;
	}

	/** The world pass: actors and lasting effects. */
	private static boolean behindGlass() {
		Session s = current;
		return s != null && s.sceneId.equals(CutsceneDirector.ENDING_DEMO) && s.frameTime < 650;
	}

	private static void renderWorld(WorldRenderContext context) {
		Session s = current;
		if (s == null || s.def == null || ShaderCompat.shadowPass()) {
			return;
		}
		if (!s.sceneId.equals(CutsceneDirector.ENDING_DEMO)) {
			drawScene(context, s);
			return;
		}
		// The independent sky and the giant must stay visible even at short render distances.
		float start = RenderSystem.getShaderFogStart(), end = RenderSystem.getShaderFogEnd();
		try {
			RenderSystem.setShaderFogEnd(300);
			RenderSystem.setShaderFogStart(240);
			drawScene(context, s);
		} finally {
			RenderSystem.setShaderFogStart(start);
			RenderSystem.setShaderFogEnd(end);
		}
	}

	private static void drawScene(WorldRenderContext context, Session s) {
		MinecraftClient client = MinecraftClient.getInstance();
		Vec3d cam = context.camera().getPos();
		MatrixStack matrices = context.matrixStack() != null ? context.matrixStack() : new MatrixStack();
		VertexConsumerProvider.Immediate buffers = client.getBufferBuilders().getEntityVertexConsumers();
		for (int i = 0; i < s.actorFrames.length; i++) {
			ActorFrame a = s.actorFrames[i];
			if (!a.visible) {
				continue;
			}
			matrices.push();
			matrices.translate(a.pos.x - cam.x, a.pos.y - cam.y, a.pos.z - cam.z);
			matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-a.yaw));
			matrices.scale(a.scale, a.scale, a.scale);
			try {
				s.actorRenderers[i].render(a, matrices, buffers, light(s.world, a.pos));
			} catch (RuntimeException e) {
				AmethystMod.LOGGER.error("Cutscene actor {} failed to draw", a.role, e);
			}
			matrices.pop();
		}
		for (int i = 0; i < s.effectFrames.length; i++) {
			SceneDef.EventCue cue = s.def.events.get(i);
			CutsceneEffect effect = s.effects[i];
			if (effect == null || cue.to() <= cue.at() || s.frameTime < cue.at() || s.frameTime >= cue.to()) {
				continue;
			}
			EffectFrame e = s.effectFrame(i);
			matrices.push();
			matrices.translate(e.pos.x - cam.x, e.pos.y - cam.y, e.pos.z - cam.z);
			matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-e.yaw));
			try {
				effect.render(e, matrices, buffers);
			} catch (RuntimeException ex) {
				AmethystMod.LOGGER.error("Cutscene effect {} failed to draw", cue.id(), ex);
			}
			matrices.pop();
		}
		buffers.draw();
	}

	/** The first-person pass (over the world, after the depth is cleared), from the hand rendering. */
	public static void renderFirstPerson() {
		Session s = current;
		if (s == null || s.def == null || s.actorFrames.length == 0) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		VertexConsumerProvider.Immediate buffers = client.getBufferBuilders().getEntityVertexConsumers();
		MatrixStack matrices = new MatrixStack();
		for (int i = 0; i < s.actorFrames.length; i++) {
			ActorFrame a = s.actorFrames[i];
			if (a.visible) {
				try {
					s.actorRenderers[i].renderFirstPerson(a, matrices, buffers, LightmapTextureManager.MAX_LIGHT_COORDINATE);
				} catch (RuntimeException e) {
					AmethystMod.LOGGER.error("Cutscene actor {} failed to draw in first person", a.role, e);
				}
			}
		}
		buffers.draw();
	}

	private static int light(ClientWorld world, Vec3d pos) {
		return WorldRenderer.getLightmapCoordinates(world, BlockPos.ofFloored(pos));
	}

	// ---- one scene ----------------------------------------------------------------------------------

	static final class Session implements SceneView {
		final int id;
		final Identifier sceneId;
		@Nullable
		final SceneDef def;
		final boolean look;
		final int duration;
		final boolean skippable;
		final boolean debug;
		/** The ending, staged in the real world (its own atmosphere, real entities hidden). */
		final boolean ending;
		final ClientWorld world;
		final Map<String, CutscenePackets.AnchorData> anchors = new HashMap<>();
		/** Last known positions of entity points, used if the entity is out of sight. */
		private final Map<String, Vec3d> lastSeen = new HashMap<>();
		final Map<String, String> params;
		final float startYaw;

		/** The clock: ticks, without the frame's fraction. */
		float time;
		float syncElapsed;
		int syncAge;
		int sinceSync;
		boolean serverPaused;
		/** The moment of this frame and the last moment whose one-shot cues were played. */
		float frameTime;
		float tickDelta;
		private float cueTime = -1;

		final CameraRig rig = new CameraRig();
		final CameraRig.Shot shot = new CameraRig.Shot();
		boolean body;
		boolean hand = true;

		final ActorFrame[] actorFrames;
		final CutsceneActorRenderer[] actorRenderers;
		final Map<String, Vec3d> actorPoints = new HashMap<>();
		final EffectFrame[] effectFrames;
		final CutsceneEffect[] effects;
		private final boolean[] effectStarted;
		final List<Entity> temporary = new ArrayList<>();

		int skipHold;
		boolean voted;
		int votes;
		int needed;
		int hintTicks = 60;
		private boolean warnedChunk;
		private long lastFrameNanos;
		/** How far the camera is lifted out of the ground this frame (eases back down, jumps up). */
		private double lift;
		/** Where the scene's camera was last frame, before lifting (a jump is a cut: the lift starts over). */
		private Vec3d lastShot;

		Session(CutscenePackets.Start packet, @Nullable SceneDef def, boolean look, ClientWorld world) {
			this.id = packet.session();
			this.sceneId = packet.scene();
			this.def = def;
			this.look = look;
			this.duration = packet.duration();
			this.skippable = packet.skippable();
			this.debug = packet.debug();
			this.ending = packet.scene().equals(CutsceneDirector.ENDING_DEMO);
			this.world = world;
			this.params = packet.params();
			for (CutscenePackets.AnchorData a : packet.anchors()) {
				anchors.put(a.name(), a);
			}
			ClientPlayerEntity player = MinecraftClient.getInstance().player;
			this.startYaw = player == null ? 0 : player.getYaw();
			// the clock starts at the server's tick minus the part of a tick this frame already shows, so the
			// first frame is exactly at the start
			this.time = packet.elapsed() - lastTickDelta;
			this.syncElapsed = packet.elapsed();
			this.serverPaused = packet.paused();
			this.cueTime = packet.elapsed() > 0 ? packet.elapsed() : -1;
			int actors = def == null ? 0 : def.actors.size();
			this.actorFrames = new ActorFrame[actors];
			this.actorRenderers = new CutsceneActorRenderer[actors];
			for (int i = 0; i < actors; i++) {
				SceneDef.ActorTrack track = def.actors.get(i);
				ActorFrame a = new ActorFrame();
				a.id = track.id();
				a.role = track.role();
				a.variant = variant(track);
				a.clip = track.clip();
				a.loop = track.loop();
				a.scale = track.scale();
				a.scene = this;
				a.points = actorPoints;
				actorFrames[i] = a;
				actorRenderers[i] = CutsceneActors.get(a.role, a.variant);
			}
			int events = def == null ? 0 : def.events.size();
			this.effectFrames = new EffectFrame[events];
			this.effects = new CutsceneEffect[events];
			this.effectStarted = new boolean[events];
			for (int i = 0; i < events; i++) {
				SceneDef.EventCue cue = def.events.get(i);
				EffectFrame e = new EffectFrame();
				e.id = cue.id();
				e.at = cue.at();
				e.to = cue.to();
				e.params = cue.params();
				e.scene = this;
				e.owner = this;
				effectFrames[i] = e;
				effects[i] = CutsceneEffects.get(cue.id());
				if (effects[i] == null) {
					AmethystMod.LOGGER.warn("Cutscene {}: no effect is registered for the event '{}', it is skipped", sceneId, cue.id());
				}
			}
		}

		/** {@code "$giant"} or an empty variant takes the session's param named after the role. */
		private String variant(SceneDef.ActorTrack track) {
			String v = track.variant();
			if (v.startsWith("$")) {
				return params.getOrDefault(v.substring(1), "");
			}
			return v.isEmpty() ? params.getOrDefault(track.role(), "") : v;
		}

		void sync(int elapsed, boolean paused, boolean seek) {
			sinceSync = 0;
			syncElapsed = elapsed;
			syncAge = 0;
			serverPaused = paused;
			if (seek || paused) {
				time = elapsed;
			}
			if (seek) {
				cueTime = elapsed;
				for (int i = 0; i < effectStarted.length; i++) {
					effectStarted[i] = def != null && def.events.get(i).at() < elapsed;
				}
			}
		}

		boolean inAny(List<SceneDef.Range> ranges) {
			for (SceneDef.Range r : ranges) {
				if (frameTime >= r.from() && frameTime < r.to()) {
					return true;
				}
			}
			return false;
		}

		void frame(float delta) {
			MinecraftClient client = MinecraftClient.getInstance();
			ClientPlayerEntity player = client.player;
			if (player == null) {
				return;
			}
			tickDelta = delta;
			frameTime = MathHelper.clamp(time + (serverPaused ? 0 : delta), 0, duration);
			long now = System.nanoTime();
			float seconds = lastFrameNanos == 0 ? 0 : Math.min(0.25f, (now - lastFrameNanos) / 1.0e9f);
			lastFrameNanos = now;

			if (look) {
				lookAtFocus(player, seconds);
				shot.free = false;
				body = false;
				hand = true;
				return;
			}
			if (def == null) {
				return;
			}
			// actors first: they name the points the camera and the effects may follow
			actorPoints.clear();
			for (int i = 0; i < actorFrames.length; i++) {
				updateActor(i);
			}
			cues();
			Vec3d eye = player.getCameraPosVec(delta);
			rig.evaluate(def.camera, frameTime, new CameraRig.Points() {
				@Override
				public Vec3d toWorld(String point, Vec3d local) {
					Vec3d w = Session.this.toWorld(point, local);
					return w != null ? w : eye;
				}

				@Override
				public float yaw(String point) {
					return pointYaw(point);
				}
			}, eye, player.getYaw(delta), player.getPitch(delta), lastVanillaFov, shot);
			if (shot.free && ending) {
				guard(seconds);
			}
			body = shot.free;
			hand = !shot.free;
			for (SceneDef.ViewRange v : def.view) {
				if (frameTime >= v.from() && frameTime < v.to()) {
					if (v.body() != null) {
						body = v.body();
					}
					if (v.hand() != null) {
						hand = v.hand();
					}
				}
			}
			if (shot.free && !warnedChunk && !world.getChunkManager().isChunkLoaded(ChunkSectionPos.getSectionCoord(shot.pos.x),
					ChunkSectionPos.getSectionCoord(shot.pos.z))) {
				warnedChunk = true;
				AmethystMod.LOGGER.warn("Cutscene {}: the camera at {} is in a chunk this client has not loaded (too far from the player)",
						sceneId, shot.pos);
			}
		}

		/**
		 * Keeps the camera out of solid blocks: the paths are laid out for the temple as built, but a seed's terrain,
		 * a player's building or a rehearsal far from the temple can stand in the way. The camera rises at once
		 * when something solid is around it and settles back slowly, so it never looks through a wall.
		 */
		private void guard(float seconds) {
			double need = 0;
			BlockPos.Mutable at = new BlockPos.Mutable();
			for (int step = 0; step <= 16; step++) {
				need = step * 0.5;
				if (clear(at, shot.pos.x, shot.pos.y + need, shot.pos.z)) {
					break;
				}
			}
			boolean cut = lastShot == null || lastShot.squaredDistanceTo(shot.pos) > 16;
			lastShot = shot.pos;
			if (need >= lift || cut) {
				lift = need;
			} else if (seconds > 0) {
				lift = need + (lift - need) * Math.exp(-2.5 * seconds);
			}
			if (lift > 1.0e-3) {
				shot.pos = shot.pos.add(0, lift, 0);
			}
		}

		/** Nothing solid within the camera's near plane of this point. */
		private boolean clear(BlockPos.Mutable at, double x, double y, double z) {
			// The portal shot descends to 0.14 blocks above the platform.
			// Keep the near plane clear without stepping the camera up half a block.
			final double r = frameTime >= 1301 && frameTime < 1440 ? 0.1 : 0.3;
			for (int i = 0; i < 8; i++) {
				at.set(x + ((i & 1) == 0 ? -r : r), y + ((i & 2) == 0 ? -r : r), z + ((i & 4) == 0 ? -r : r));
				if (!world.getBlockState(at).getCollisionShape(world, at).isEmpty()) {
					return false;
				}
			}
			return true;
		}

		/** The old held scenes: the player's own view turns smoothly toward the target. */
		private void lookAtFocus(ClientPlayerEntity player, float seconds) {
			Vec3d target = point("focus");
			if (target == null || seconds <= 0) {
				return;
			}
			Vec3d eye = player.getCameraPosVec(tickDelta);
			float wantYaw = (float) CameraRig.yawTo(eye, target);
			float wantPitch = (float) CameraRig.pitchTo(eye, target);
			float k = 1.0f - (float) Math.exp(-4.0 * seconds);
			float yaw = player.getYaw() + MathHelper.wrapDegrees(wantYaw - player.getYaw()) * k;
			float pitch = MathHelper.clamp(player.getPitch() + (wantPitch - player.getPitch()) * k, -90, 90);
			player.setYaw(yaw);
			player.setPitch(pitch);
			player.prevYaw = yaw;
			player.prevPitch = pitch;
			player.setHeadYaw(yaw);
		}

		private void updateActor(int i) {
			SceneDef.ActorTrack track = def.actors.get(i);
			ActorFrame a = actorFrames[i];
			float local = frameTime - track.from();
			float length = track.to() - track.from();
			a.visible = frameTime >= track.from() && frameTime < track.to();
			a.progress = length <= 0 ? 1 : MathHelper.clamp(local / length, 0, 1);
			a.localTime = track.loop() && length > 0 ? ((local % length) + length) % length : MathHelper.clamp(local, 0, length);
			Vec3d offset = track.offset();
			float yaw = track.yaw();
			List<SceneDef.ActorKey> keys = track.keys();
			if (!keys.isEmpty()) {
				// the actor's own path (walking up, flying): straight between keys, smoothed in and out
				float t = MathHelper.clamp(local, 0, length);
				SceneDef.ActorKey k0 = keys.get(0);
				SceneDef.ActorKey k1 = k0;
				for (SceneDef.ActorKey k : keys) {
					if (k.t() <= t) {
						k0 = k;
						k1 = k;
					} else {
						k1 = k;
						break;
					}
				}
				float u = k1.t() > k0.t() ? SceneDef.Ease.IN_OUT.apply((t - k0.t()) / (k1.t() - k0.t())) : 0;
				offset = offset.add(k0.offset().lerp(k1.offset(), u));
				yaw += k0.yaw() + MathHelper.wrapDegrees(k1.yaw() - k0.yaw()) * u;
			}
			Vec3d world = toWorld(track.anchor(), offset);
			a.pos = world != null ? world : Vec3d.ZERO;
			a.yaw = pointYaw(track.anchor()) + yaw;
			// only a track on screen names points: several tracks of one actor (one per clip) share its point names
			a.points = a.visible ? actorPoints : null;
			try {
				actorRenderers[i].update(a);
			} catch (RuntimeException e) {
				AmethystMod.LOGGER.error("Cutscene actor {} failed to update", a.role, e);
			}
		}

		/** The one-shot moments between the last frame and this one: sounds, shakes, the starts of effects. */
		private void cues() {
			float from = cueTime;
			float to = frameTime;
			if (to < from) {
				// the clock went back (a developer rewind): play forward again from here
				cueTime = to;
				return;
			}
			if (to == from) {
				return;
			}
			cueTime = to;
			for (SceneDef.SoundCue c : def.sounds) {
				if (c.at() > from && c.at() <= to && to - c.at() <= STALE) {
					playSound(c);
				}
			}
			for (SceneDef.ShakeCue c : def.shakes) {
				if (c.at() > from && c.at() <= to && to - c.at() <= STALE) {
					ClientFx.addShake(c.strength(), c.ticks());
				}
			}
			for (int i = 0; i < effectFrames.length; i++) {
				SceneDef.EventCue cue = def.events.get(i);
				if (effectStarted[i] || cue.at() > to) {
					continue;
				}
				effectStarted[i] = true;
				if (effects[i] != null && cue.at() > from && to - cue.at() <= STALE) {
					try {
						effects[i].start(effectFrame(i));
					} catch (RuntimeException e) {
						AmethystMod.LOGGER.error("Cutscene effect {} failed to start", cue.id(), e);
					}
				}
			}
		}

		private void playSound(SceneDef.SoundCue c) {
			MinecraftClient client = MinecraftClient.getInstance();
			SoundEvent event = Registries.SOUND_EVENT.get(c.sound());
			if (event == null) {
				event = SoundEvent.of(c.sound());
			}
			if (c.anchor() == null) {
				client.getSoundManager().play(new PositionedSoundInstance(event.getId(), c.category(), c.volume(), c.pitch(),
						Random.create(), false, 0, SoundInstance.AttenuationType.NONE, 0, 0, 0, true));
				return;
			}
			Vec3d at = toWorld(c.anchor(), c.offset());
			if (at != null) {
				world.playSound(at.x, at.y, at.z, event, c.category(), c.volume(), c.pitch(), false);
			}
		}

		EffectFrame effectFrame(int i) {
			SceneDef.EventCue cue = def.events.get(i);
			EffectFrame e = effectFrames[i];
			e.localTime = Math.max(0, frameTime - cue.at());
			e.progress = cue.to() > cue.at() ? MathHelper.clamp((frameTime - cue.at()) / (cue.to() - cue.at()), 0, 1) : 1;
			Vec3d at = toWorld(cue.anchor(), cue.offset());
			e.pos = at != null ? at : Vec3d.ZERO;
			e.yaw = pointYaw(cue.anchor()) + cue.yaw();
			return e;
		}

		/** A client-only entity that lives until the scene ends. */
		void spawn(Entity entity) {
			ClientFx.add(world, entity);
			temporary.add(entity);
		}

		// ---- SceneView ----

		@Override
		public int session() {
			return id;
		}

		@Override
		public Identifier scene() {
			return sceneId;
		}

		@Override
		public float time() {
			return frameTime;
		}

		@Override
		public float tickDelta() {
			return tickDelta;
		}

		@Override
		public Vec3d cameraPos() {
			return MinecraftClient.getInstance().gameRenderer.getCamera().getPos();
		}

		@Override
		@Nullable
		public Vec3d point(String name) {
			if (name.equals(SceneParser.PLAYER_EYE)) {
				ClientPlayerEntity player = MinecraftClient.getInstance().player;
				return player == null ? null : player.getCameraPosVec(tickDelta);
			}
			CutscenePackets.AnchorData a = anchors.get(name);
			if (a == null) {
				return actorPoints.get(name);
			}
			if (!a.entity()) {
				return new Vec3d(a.x(), a.y(), a.z());
			}
			Entity e = world.getEntityById(a.entityId());
			if (e != null && !e.isRemoved()) {
				Vec3d p = e.getLerpedPos(tickDelta).add(a.x(), a.y(), a.z());
				lastSeen.put(name, p);
				return p;
			}
			// out of this client's sight: where it was last seen (the server sends a fixed point if it is gone)
			return lastSeen.get(name);
		}

		@Override
		public float pointYaw(String name) {
			// The tracking shots use offsets in the flight corridor's frame.
			if (name.equals("hero.chest") || name.equals("hero.head")) {
				for (ActorFrame actor : actorFrames) {
					if (actor.visible && "hero".equals(actor.id)) return actor.yaw;
				}
			}
			if (name.equals(SceneParser.PLAYER_EYE)) {
				return startYaw;
			}
			CutscenePackets.AnchorData a = anchors.get(name);
			return a == null ? 0 : a.yaw();
		}

		@Override
		@Nullable
		public Vec3d toWorld(String name, Vec3d local) {
			Vec3d base = point(name);
			if (base == null) {
				return null;
			}
			return base.add(CutsceneDirector.rotate(local, pointYaw(name)));
		}

		@Override
		public String param(String key, String fallback) {
			return params.getOrDefault(key, fallback);
		}

		@Override
		public ClientWorld world() {
			return world;
		}
	}
}
