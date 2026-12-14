package com.amethystmod.ending;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtInt;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.PersistentState;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The ending, saved with the world (in the overworld, file {@code data/amethystmod_ending.dat}): the site by
 * the temple, how far the arena has been wrecked, whether the story ending happened, and who still has to
 * see the final screen.
 */
public final class EndingState extends PersistentState {
	/** Version of the site (platform and crystal) built by the temple; 0 = not built yet. */
	public int siteVersion;
	final java.util.BitSet plains = new java.util.BitSet();
	/** The story ending happened (once a world; never undone). */
	public boolean done;
	/** Game time of the ending (overworld time), or -1. */
	public long doneAt = -1;
	/** A story scene has started wrecking the arena and has not finished or been cancelled yet. */
	public boolean sceneActive;
	/** Stages of the wreck fully applied (bit {@code 1 << stage}). */
	public int stagesApplied;
	/** Work still to do on the arena, in order: {@code stage} (break) or {@code -stage} (restore). */
	public final List<Integer> queue = new ArrayList<>();
	/** How far the first job of the queue has come (the next block layer, absolute y). */
	public int cursorY = Integer.MIN_VALUE;
	/** Everyone who took part in the ending. */
	public final Set<UUID> participants = new LinkedHashSet<>();
	/** Participants who have not chosen on the final screen yet. */
	public final Set<UUID> screenPending = new LinkedHashSet<>();

	public static final PersistentState.Type<EndingState> TYPE = new PersistentState.Type<>(EndingState::new, EndingState::load, null);

	private static EndingState load(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
		EndingState s = new EndingState();
		s.plains.or(java.util.BitSet.valueOf(nbt.getLongArray("plains")));
		s.siteVersion = nbt.getInt("siteVersion");
		s.done = nbt.getBoolean("done");
		s.doneAt = nbt.contains("doneAt") ? nbt.getLong("doneAt") : -1;
		s.sceneActive = nbt.getBoolean("sceneActive");
		s.stagesApplied = nbt.getInt("stagesApplied");
		for (NbtElement e : nbt.getList("queue", NbtElement.INT_TYPE)) {
			s.queue.add(((NbtInt) e).intValue());
		}
		s.cursorY = nbt.contains("cursorY") ? nbt.getInt("cursorY") : Integer.MIN_VALUE;
		readUuids(nbt.getList("participants", NbtElement.INT_ARRAY_TYPE), s.participants);
		readUuids(nbt.getList("screenPending", NbtElement.INT_ARRAY_TYPE), s.screenPending);
		return s;
	}

	private static void readUuids(NbtList list, Set<UUID> into) {
		for (NbtElement e : list) {
			try {
				into.add(NbtHelper.toUuid(e));
			} catch (IllegalArgumentException ignored) {
				// not a player id
			}
		}
	}

	private static NbtList writeUuids(Set<UUID> ids) {
		NbtList list = new NbtList();
		for (UUID id : ids) {
			list.add(NbtHelper.fromUuid(id));
		}
		return list;
	}

	@Override
	public NbtCompound writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
		nbt.putLongArray("plains", plains.toLongArray());
		nbt.putInt("siteVersion", siteVersion);
		nbt.putBoolean("done", done);
		nbt.putLong("doneAt", doneAt);
		nbt.putBoolean("sceneActive", sceneActive);
		nbt.putInt("stagesApplied", stagesApplied);
		NbtList q = new NbtList();
		for (int job : queue) {
			q.add(NbtInt.of(job));
		}
		nbt.put("queue", q);
		nbt.putInt("cursorY", cursorY);
		nbt.put("participants", writeUuids(participants));
		nbt.put("screenPending", writeUuids(screenPending));
		return nbt;
	}

	public boolean applied(int stage) {
		return (stagesApplied & (1 << stage)) != 0;
	}

	public static EndingState get(MinecraftServer server) {
		return server.getOverworld().getPersistentStateManager().getOrCreate(TYPE, "amethystmod_ending");
	}
}
