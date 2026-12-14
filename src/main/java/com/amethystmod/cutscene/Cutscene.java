package com.amethystmod.cutscene;

import com.amethystmod.AmethystMod;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * One running scene on the server: who watches it, its clock, its named points, its story marks and how it
 * ended. The server owns the length of the scene, the lock on the players and every story decision; what is
 * shown comes from the client's scene file ({@code assets/amethystmod/cutscenes/<id>.json}).
 *
 * <p>Built with {@link #builder}, ended exactly once: {@link Outcome#FINISHED} when the clock runs out,
 * {@link Outcome#SKIPPED} when every watching player agreed to skip, {@link Outcome#CANCELLED} when it was
 * stopped (a required point vanished, the server stops, a command). The end handler runs once in every case.
 */
public final class Cutscene {
	public enum Outcome {
		FINISHED, SKIPPED, CANCELLED;

		/** Whether the story should move on as if the scene was seen (finished or skipped). */
		public boolean completed() {
			return this != CANCELLED;
		}
	}

	/** A story action at a tick of the scene. */
	@FunctionalInterface
	public interface Action {
		/** {@code skipping} is true when it runs late, because the scene was skipped or rewound past it. */
		void run(Cutscene scene, boolean skipping);
	}

	private static final class Mark {
		final int tick;
		final boolean essential;
		final Action action;
		boolean done;

		Mark(int tick, boolean essential, Action action) {
			this.tick = tick;
			this.essential = essential;
			this.action = action;
		}
	}

	private static final class Point {
		final String name;
		Vec3d pos;
		final float yaw;
		Entity entity;
		final Vec3d offset;
		final boolean required;

		Point(String name, Vec3d pos, float yaw, Entity entity, Vec3d offset, boolean required) {
			this.name = name;
			this.pos = pos;
			this.yaw = yaw;
			this.entity = entity;
			this.offset = offset;
			this.required = required;
		}

		CutscenePackets.AnchorData data() {
			if (entity != null) {
				return new CutscenePackets.AnchorData(name, true, entity.getId(), offset.x, offset.y, offset.z, yaw);
			}
			return new CutscenePackets.AnchorData(name, false, 0, pos.x, pos.y, pos.z, yaw);
		}
	}

	static final class Viewer {
		final UUID id;
		ServerPlayerEntity player;
		Vec3d hold;
		boolean voted;

		Viewer(ServerPlayerEntity player) {
			this.id = player.getUuid();
			this.player = player;
			this.hold = player.getPos();
		}
	}

	final int id;
	final Identifier scene;
	final ServerWorld world;
	final int duration;
	final boolean skippable;
	final boolean debug;
	final boolean endWhenEmpty;
	private final Map<String, Point> points = new LinkedHashMap<>();
	private final Map<String, String> params;
	private final List<Mark> marks = new ArrayList<>();
	private final BiConsumer<Cutscene, Outcome> onEnd;
	final Map<UUID, Viewer> viewers = new LinkedHashMap<>();
	int elapsed;
	boolean paused;
	private boolean ended;
	private Outcome outcome;

	private Cutscene(int id, Builder b) {
		this.id = id;
		this.scene = b.scene;
		this.world = b.world;
		this.duration = b.duration;
		this.skippable = b.skippable;
		this.debug = b.debug;
		this.endWhenEmpty = b.endWhenEmpty;
		this.params = b.params;
		this.points.putAll(b.points);
		this.marks.addAll(b.marks);
		this.marks.sort(Comparator.comparingInt(m -> m.tick));
		this.onEnd = b.onEnd;
	}

	public static Builder builder(Identifier scene, int durationTicks) {
		return new Builder(scene, durationTicks);
	}

	// ---- what a scene's code can read and change -------------------------------------------------

	public int id() {
		return id;
	}

	public Identifier sceneId() {
		return scene;
	}

	public ServerWorld world() {
		return world;
	}

	/** Ticks since the start (does not move while paused). */
	public int elapsed() {
		return elapsed;
	}

	public int duration() {
		return duration;
	}

	public boolean isEnded() {
		return ended;
	}

	/** How it ended, or null while it runs. */
	public Outcome outcome() {
		return outcome;
	}

	/** The players still watching (online, in this world, not released). */
	public List<ServerPlayerEntity> viewers() {
		List<ServerPlayerEntity> list = new ArrayList<>(viewers.size());
		for (Viewer v : viewers.values()) {
			list.add(v.player);
		}
		return list;
	}

	public boolean watches(ServerPlayerEntity player) {
		return viewers.containsKey(player.getUuid());
	}

	/** Where a named point is now (null if there is no such point). */
	public Vec3d point(String name) {
		Point p = points.get(name);
		if (p == null) {
			return null;
		}
		return p.entity != null ? p.entity.getPos().add(p.offset) : p.pos;
	}

	/**
	 * Moves (or adds) a fixed point and tells the watching clients: the scene can carry on around a place that
	 * no longer depends on any entity.
	 */
	public void setPoint(String name, Vec3d pos, float yaw) {
		Point p = new Point(name, pos, yaw, null, Vec3d.ZERO, false);
		points.put(name, p);
		send(new CutscenePackets.Anchor(id, p.data()));
	}

	/**
	 * For story marks that move a player on purpose (a teleport): the place the player is held at from now on.
	 * Without it the hold would pull them back.
	 */
	public void holdAt(ServerPlayerEntity player, Vec3d pos) {
		Viewer v = viewers.get(player.getUuid());
		if (v != null) {
			v.hold = pos;
		}
	}

	// ---- life ------------------------------------------------------------------------------------

	CutscenePackets.Start startPacket() {
		List<CutscenePackets.AnchorData> list = new ArrayList<>(points.size());
		for (Point p : points.values()) {
			list.add(p.data());
		}
		return new CutscenePackets.Start(id, scene, duration, elapsed, paused, skippable, debug, list, params);
	}

	/** Adds a viewer: no fake players, no clients without the mod. Returns whether they now watch. */
	boolean addViewer(ServerPlayerEntity player) {
		if (player instanceof FakePlayer || player.getClass() != ServerPlayerEntity.class || player.networkHandler == null
				|| !ServerPlayNetworking.canSend(player, CutscenePackets.Start.ID) || player.getWorld() != world || !player.isAlive()) {
			return false;
		}
		viewers.put(player.getUuid(), new Viewer(player));
		ServerPlayNetworking.send(player, startPacket());
		return true;
	}

	/** Releases one player. {@code tell}: send them the end (not when they already left). */
	void removeViewer(UUID uuid, boolean tell, Outcome why) {
		Viewer v = viewers.remove(uuid);
		if (v == null) {
			return;
		}
		release(v.player, tell, why);
		CutsceneDirector.forget(uuid, this);
		if (!ended) {
			if (viewers.isEmpty() && endWhenEmpty) {
				end(Outcome.CANCELLED);
			} else {
				countVotes();
			}
		}
	}

	private void release(ServerPlayerEntity player, boolean tell, Outcome why) {
		player.fallDistance = 0;
		if (tell && player.networkHandler != null && ServerPlayNetworking.canSend(player, CutscenePackets.End.ID)) {
			ServerPlayNetworking.send(player, new CutscenePackets.End(id, why.ordinal()));
		}
	}

	void vote(ServerPlayerEntity player) {
		Viewer v = viewers.get(player.getUuid());
		if (v == null || v.voted || !skippable || ended) {
			return;
		}
		v.voted = true;
		countVotes();
	}

	private void countVotes() {
		if (!skippable || viewers.isEmpty()) {
			return;
		}
		int votes = 0;
		for (Viewer v : viewers.values()) {
			if (v.voted) {
				votes++;
			}
		}
		if (votes == 0) {
			return;
		}
		if (votes >= viewers.size()) {
			end(Outcome.SKIPPED);
			return;
		}
		for (Viewer v : viewers.values()) {
			ServerPlayNetworking.send(v.player, new CutscenePackets.SkipStatus(id, votes, viewers.size(), v.voted));
		}
	}

	void tick() {
		if (ended) {
			return;
		}
		// the points that follow an entity: a required one that is gone stops the scene, another one freezes
		for (Point p : points.values()) {
			if (p.entity != null && (p.entity.isRemoved() || p.entity.getWorld() != world)) {
				if (p.required) {
					AmethystMod.LOGGER.info("Cutscene {} #{}: the point '{}' lost its entity, cancelling", scene, id, p.name);
					end(Outcome.CANCELLED);
					return;
				}
				p.pos = p.entity.getPos().add(p.offset);
				p.entity = null;
				send(new CutscenePackets.Anchor(id, p.data()));
			}
		}
		hold();
		if (paused) {
			if (world.getTime() % 10 == 0) {
				sync(false);
			}
			return;
		}
		elapsed++;
		runMarks(elapsed, false);
		if (ended) {
			return;
		}
		if (elapsed >= duration) {
			end(Outcome.FINISHED);
			return;
		}
		if (elapsed % 10 == 0) {
			sync(false);
		}
	}

	/** Keeps the watching players where they stood: no walking, no being pushed, falling is allowed. */
	private void hold() {
		for (Viewer v : viewers.values()) {
			ServerPlayerEntity p = v.player;
			p.fallDistance = 0;
			if (p.hasVehicle()) {
				continue;
			}
			Vec3d at = p.getPos();
			double dx = at.x - v.hold.x;
			double dz = at.z - v.hold.z;
			if (at.y < v.hold.y) {
				v.hold = new Vec3d(v.hold.x, at.y, v.hold.z);
			}
			if (dx * dx + dz * dz > 0.5 * 0.5 || at.y > v.hold.y + 1.25) {
				p.networkHandler.requestTeleport(v.hold.x, Math.min(at.y, v.hold.y), v.hold.z, p.getYaw(), p.getPitch());
			}
		}
	}

	private void runMarks(int upTo, boolean skipping) {
		for (Mark m : marks) {
			if (m.tick > upTo) {
				break;
			}
			if (m.done) {
				continue;
			}
			m.done = true;
			if (skipping && !m.essential) {
				continue;
			}
			try {
				m.action.run(this, skipping);
			} catch (RuntimeException e) {
				AmethystMod.LOGGER.error("Cutscene {} #{}: the mark at tick {} failed", scene, id, m.tick, e);
			}
			if (ended) {
				return;
			}
		}
	}

	/** Pauses or resumes the clock (developer scenes only). */
	public void setPaused(boolean paused) {
		this.paused = paused;
		sync(false);
	}

	/**
	 * Jumps the clock (developer scenes only). Story marks passed on the way are not replayed: the essential
	 * ones run late, the others are dropped; a mark already done never runs again.
	 */
	public void seek(int tick) {
		int to = Math.max(0, Math.min(duration - 1, tick));
		if (to > elapsed) {
			runMarks(to, true);
		}
		elapsed = to;
		sync(true);
	}

	/** Ends the scene (once): sends the end, releases everyone, then runs the end handler. */
	public void end(Outcome why) {
		if (ended) {
			return;
		}
		if (why == Outcome.SKIPPED) {
			// the same final state as watching it through: the essential marks still run, the rest is dropped
			runMarks(Integer.MAX_VALUE, true);
		}
		ended = true;
		outcome = why;
		for (Viewer v : new ArrayList<>(viewers.values())) {
			release(v.player, true, why);
			CutsceneDirector.forget(v.id, this);
		}
		viewers.clear();
		CutsceneDirector.remove(this);
		if (onEnd != null) {
			try {
				onEnd.accept(this, why);
			} catch (RuntimeException e) {
				AmethystMod.LOGGER.error("Cutscene {} #{}: the end handler failed", scene, id, e);
			}
		}
	}

	void sync(boolean seek) {
		send(new CutscenePackets.Sync(id, elapsed, paused, seek));
	}

	private void send(net.minecraft.network.packet.CustomPayload payload) {
		for (Viewer v : viewers.values()) {
			if (v.player.networkHandler != null) {
				ServerPlayNetworking.send(v.player, payload);
			}
		}
	}

	@Override
	public String toString() {
		return scene + " #" + id + " " + elapsed + "/" + duration + (paused ? " (paused)" : "") + ", " + viewers.size() + " watching";
	}

	// ---- building -------------------------------------------------------------------------------

	public static final class Builder {
		private final Identifier scene;
		private final int duration;
		private ServerWorld world;
		private final List<ServerPlayerEntity> players = new ArrayList<>();
		private final Map<String, Point> points = new LinkedHashMap<>();
		private final Map<String, String> params = new LinkedHashMap<>();
		private final List<Mark> marks = new ArrayList<>();
		private BiConsumer<Cutscene, Outcome> onEnd;
		private boolean skippable = true;
		private boolean debug;
		private boolean endWhenEmpty;

		private Builder(Identifier scene, int duration) {
			if (duration <= 0) {
				throw new IllegalArgumentException("A cutscene needs a positive length: " + scene);
			}
			this.scene = scene;
			this.duration = duration;
		}

		public Builder world(ServerWorld world) {
			this.world = world;
			return this;
		}

		public Builder viewers(Collection<ServerPlayerEntity> list) {
			players.addAll(list);
			return this;
		}

		/** A fixed point; {@code yaw} turns the scene's local coordinates around it (Minecraft yaw, degrees). */
		public Builder point(String name, Vec3d pos, float yaw) {
			points.put(name, new Point(name, pos, yaw, null, Vec3d.ZERO, false));
			return this;
		}

		/**
		 * A point that follows an entity (its feet plus {@code offset}, in world axes). {@code required}: the
		 * scene is cancelled if the entity disappears; otherwise the point freezes where it was last.
		 */
		public Builder follow(String name, Entity entity, Vec3d offset, float yaw, boolean required) {
			points.put(name, new Point(name, entity.getPos(), yaw, entity, offset, required));
			return this;
		}

		/** A text value the client can read (for example {@code giant} = {@code leviathan}). */
		public Builder param(String key, String value) {
			params.put(key, value);
			return this;
		}

		/** A story action at {@code tick}, dropped when the scene is skipped past it. */
		public Builder mark(int tick, Action action) {
			marks.add(new Mark(tick, false, action));
			return this;
		}

		/** A story action at {@code tick} that always happens: late (with {@code skipping}) if skipped past. */
		public Builder essential(int tick, Action action) {
			marks.add(new Mark(tick, true, action));
			return this;
		}

		/** Runs exactly once when the scene ends, whatever the reason. */
		public Builder onEnd(BiConsumer<Cutscene, Outcome> handler) {
			this.onEnd = handler;
			return this;
		}

		public Builder onComplete(Consumer<Cutscene> handler) {
			this.onEnd = (scene, outcome) -> {
				if (outcome.completed()) {
					handler.accept(scene);
				}
			};
			return this;
		}

		public Builder skippable(boolean skippable) {
			this.skippable = skippable;
			return this;
		}

		/** Developer scene: may be paused and rewound by command. */
		public Builder debug() {
			this.debug = true;
			return this;
		}

		/** End (cancelled) as soon as nobody watches: for scenes that only hold the players. */
		public Builder endWhenEmpty() {
			this.endWhenEmpty = true;
			return this;
		}

		/** Starts the scene. Players already in another scene leave it. Runs even with nobody watching. */
		public Cutscene start() {
			if (world == null) {
				throw new IllegalStateException("A cutscene needs a world: " + scene);
			}
			Cutscene cutscene = new Cutscene(CutsceneDirector.nextId(), this);
			CutsceneDirector.add(cutscene);
			for (ServerPlayerEntity player : players) {
				CutsceneDirector.leave(player, Outcome.CANCELLED);
				if (cutscene.addViewer(player)) {
					CutsceneDirector.remember(player.getUuid(), cutscene);
				}
			}
			if (cutscene.viewers.isEmpty() && endWhenEmpty) {
				cutscene.end(Outcome.CANCELLED);
				return cutscene;
			}
			// marks at tick 0 run at once, so the scene's opening happens in the same tick as the start
			cutscene.runMarks(0, false);
			return cutscene;
		}
	}
}
