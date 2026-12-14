package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import com.amethystmod.cutscene.Cutscene;
import com.amethystmod.cutscene.CutsceneDirector;
import com.amethystmod.entity.HeartEntity;
import com.amethystmod.entity.ModEntities;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.StoryState;
import com.amethystmod.world.TempleBuilder;
import com.amethystmod.world.TempleDesign;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Development test of the ending's world side, only with {@code -Damethystmod.endingtest=run1|run2|run3}, in
 * a throwaway world (three server starts on the same world, in order). Writes {@code endingtest/report-<phase>.txt}
 * in the run folder and stops the server.
 * <ol>
 * <li>run1: the site, the layout, the stages, a repeated stage, a cancelled ending (the arena comes back block
 * for block), then a server stop in the middle of a stage with no end handler (a crash).</li>
 * <li>run2: the crash recovery puts the arena back; Ricardo and creatures in the overworld; a skipped ending
 * runs to the end: wreck, consequences, nothing else touched, players' blocks kept, repeated calls harmless.</li>
 * <li>run3: after a restart: still ended, not rebuilt, no Heart back, a Ricardo saved in an unloaded chunk
 * vanishes when it loads, the waiting screen remembered.</li>
 * </ol>
 */
final class EndingSelfTest {
	private static final String PHASE = System.getProperty("amethystmod.endingtest", "");
	private static final File OUT = new File("endingtest");
	private static final int X0 = -40, X1 = 40, Z0 = -40, Z1 = 70, Y0 = 80, Y1 = 180;
	private static final UUID SOMEONE = UUID.fromString("00000000-0000-4000-8000-00000000e4d1");
	private static final BlockPos FAR = new BlockPos(3000, 0, 3000);

	private static final Deque<Step> STEPS = new ArrayDeque<>();
	private static final List<String> REPORT = new ArrayList<>();
	private static int failures;
	private static int ticks;
	private static MinecraftServer server;
	private static MinecraftServer stopping;
	private static Cutscene scene;
	private static final List<UUID> overworldMobs = new ArrayList<>();

	private record Step(String name, BooleanSupplier ready, Runnable action) {
	}

	private EndingSelfTest() {
	}

	static void register() {
		if (!PHASE.startsWith("run")) {
			return;
		}
		ServerLifecycleEvents.SERVER_STARTED.register(s -> {
			server = s;
			plan();
		});
		ServerTickEvents.START_SERVER_TICK.register(s -> {
			if (stopping == s) {
				stopping = null;
				s.stop(false);
			}
		});
		ServerTickEvents.END_SERVER_TICK.register(s -> {
			if (server == null) {
				return;
			}
			ticks++;
			if (ticks > 24000) {
				check(false, "timed out waiting for: " + (STEPS.isEmpty() ? "?" : STEPS.peek().name()));
				end();
				return;
			}
			Step step = STEPS.peek();
			if (step != null && step.ready().getAsBoolean()) {
				STEPS.poll();
				try {
					step.action().run();
				} catch (RuntimeException e) {
					AmethystMod.LOGGER.error("[endingtest] step {} failed", step.name(), e);
					check(false, step.name() + " threw " + e);
					end();
				}
			}
		});
	}

	private static void then(String name, BooleanSupplier ready, Runnable action) {
		STEPS.add(new Step(name, ready, action));
	}

	private static void then(String name, Runnable action) {
		then(name, () -> true, action);
	}

	private static void log(String line) {
		REPORT.add(line);
		AmethystMod.LOGGER.info("[endingtest] {}", line);
	}

	private static void check(boolean ok, String what) {
		log((ok ? "ok   " : "FAIL ") + what);
		if (!ok) {
			failures++;
		}
	}

	private static ServerWorld amethyst() {
		return server.getWorld(AmethystWorld.WORLD);
	}

	private static EndingState state() {
		return EndingState.get(server);
	}

	private static boolean idle() {
		return state().queue.isEmpty();
	}

	// ---- the plan -------------------------------------------------------------------------------------------

	private static void plan() {
		then("the temple and the site", () -> ticks % 20 == 0 && TempleBuilder.State.get(amethyst()).built && !TempleBuilder.busy()
				&& state().siteVersion == EndingSite.VERSION, () -> log("phase " + PHASE + ", temple and site ready after " + ticks + " ticks"));
		switch (PHASE) {
			case "run1" -> run1();
			case "run2" -> run2();
			case "run3" -> run3();
			default -> log("unknown phase " + PHASE);
		}
		then("report", EndingSelfTest::end);
	}

	private static void run1() {
		then("site", () -> {
			ServerWorld w = amethyst();
			w.getChunk(BlockPos.ofFloored(EndingSite.IMPACT));
			check(EndingSite.present(w), "the platform stands under impact " + EndingSite.IMPACT);
			int site = 0, crystal = 0, top = Integer.MIN_VALUE;
			BlockPos.Mutable p = new BlockPos.Mutable();
			for (int y = EndingSite.TOP_Y - 18; y <= EndingSite.TOP_Y + 20; y++) {
				for (int x = EndingSite.SITE_X - 14; x <= EndingSite.SITE_X + 14; x++) {
					for (int z = EndingSite.SITE_Z - 14; z <= EndingSite.SITE_Z + 14; z++) {
						BlockState s = EndingSite.stateAt(x, y, z);
						if (s != null && w.getBlockState(p.set(x, y, z)).equals(s)) {
							site++;
							if (y > EndingSite.TOP_Y) {
								crystal++;
								top = Math.max(top, y);
							}
						}
					}
				}
			}
			check(site > 800 && crystal > 60, "site blocks in place: " + site + ", of them the crystal " + crystal + ", its top at y " + top);
			List<Vec3d> spots = EndingSite.spots(w, 16);
			long distinct = spots.stream().distinct().count();
			check(distinct >= 12, "free player spots on the platform: " + distinct + " distinct of 16");
			check(spots.get(0).equals(EndingSite.IMPACT), "the first spot is impact");
			EndingWorld.Layout l = EndingWorld.prepare(w, EndingSite.ARENA.add(3, 0, -2), 0);
			check(l.temple() && Math.abs(l.yaw() - 158.0) < 0.5, String.format(Locale.ROOT, "temple layout whatever the yaw asked: yaw %.2f", l.yaw()));
			double d = Math.sqrt(l.impact().squaredDistanceTo(l.arena().x, l.impact().y, l.arena().z));
			check(d > 95 && d < 97, String.format(Locale.ROOT, "impact %.1f blocks from the arena centre", d));
			// local +Z of the layout's yaw points from impact to the arena
			double rad = Math.toRadians(l.yaw());
			Vec3d fwd = new Vec3d(-Math.sin(rad), 0, Math.cos(rad));
			Vec3d to = l.arena().subtract(l.impact()).normalize();
			check(fwd.dotProduct(to) > 0.999, "yaw looks from impact at the arena");
			EndingWorld.Layout v = EndingWorld.prepare(server.getOverworld(), new Vec3d(100, 70, 100), 90);
			check(!v.temple() && v.impact().distanceTo(new Vec3d(196, 70, 100)) < 1e-6, "elsewhere: a stand-in, impact 96 behind (" + v.impact() + ")");
		});
		then("the site keeps players' blocks", () -> {
			ServerWorld w = amethyst();
			BlockPos planks = BlockPos.ofFloored(EndingSite.local(-2, 2, -1));
			BlockPos chest = BlockPos.ofFloored(EndingSite.local(2, 0, 4));
			check(EndingSite.clearsAt(planks.getX(), planks.getY(), planks.getZ()), "a block over the platform is in the cleared room");
			w.setBlockState(planks, Blocks.OAK_PLANKS.getDefaultState());
			w.setBlockState(chest, Blocks.CHEST.getDefaultState());
			BlockPos natural = BlockPos.ofFloored(EndingSite.local(-3, 1, 2));
			w.setBlockState(natural, com.amethystmod.block.ModBlocks.INFECTED_STONE.getDefaultState());
			state().siteVersion = 0;
			EndingWorld.ensureSite(w);
			check(w.getBlockState(planks).isOf(Blocks.OAK_PLANKS) && w.getBlockState(chest).isOf(Blocks.CHEST),
					"building the site again keeps planks and a chest placed on it");
			check(w.getBlockState(natural).isAir(), "but clears the world's own stone over the platform");
			w.setBlockState(planks, Blocks.AIR.getDefaultState());
			w.setBlockState(chest, Blocks.AIR.getDefaultState());
		});
		then("canaries and snapshot", () -> {
			placeCanaries();
			saveSnapshot();
		});
		then("stages 1 and 2", () -> {
			scene = sceneWith(true, 5, 10, -1);
		});
		then("stages applied", () -> idle() && state().applied(1) && state().applied(2), () -> {
			check(EndingRuin.COUNTS[1][0] >= 40 && EndingRuin.COUNTS[1][0] <= 130, "stage 1 broke " + EndingRuin.COUNTS[1][0] + " blocks");
			check(EndingRuin.COUNTS[2][0] > 300, "stage 2 broke " + EndingRuin.COUNTS[2][0] + " blocks");
			check(state().sceneActive, "the scene is marked active (for crash recovery)");
			EndingWorld.breakStage(scene, 1, false);
			check(idle(), "stage 1 again: nothing queued");
			state().stagesApplied &= ~(1 << 1);
			EndingWorld.breakStage(scene, 1, false);
		});
		then("stage 1 run again", EndingSelfTest::idle, () -> {
			check(EndingRuin.COUNTS[1][0] == 0, "stage 1 forced to run again broke " + EndingRuin.COUNTS[1][0] + " blocks (0 expected)");
			Report r = compare();
			check(r.unexpected == 0, "only the stages' blocks changed: " + r);
			scene.end(Cutscene.Outcome.CANCELLED);
			check(!state().done, "cancelled: the ending did not happen");
		});
		then("restored", () -> idle() && ticks % 5 == 0, () -> {
			Report r = compare();
			check(r.total == 0, "after the cancel the arena is block for block as before: " + r);
			check(!state().sceneActive && state().stagesApplied == 0, "nothing applied, no scene active");
			canaries();
		});
		then("crash setup", () -> scene = sceneWith(false, 3, -1, -1));
		then("stopping in the middle of stage 1", () -> !state().queue.isEmpty() && state().queue.get(0) == 1
				&& state().cursorY != Integer.MIN_VALUE && state().cursorY < EndingRuin.maxY(1) - 12, () -> log("server stopping with the queue " + state().queue + " at y " + state().cursorY
				+ " and no end handler: like a crash"));
	}

	private static void run2() {
		then("crash recovery", () -> idle() && ticks % 5 == 0, () -> {
			Report r = compare();
			check(r.total == 0, "after the crash the arena came back block for block: " + r);
			check(!state().sceneActive && !state().done && state().stagesApplied == 0, "the crash counted as a cancel");
			canaries();
		});
		then("overworld creatures", () -> {
			ServerWorld o = server.getOverworld();
			BlockPos spawn = o.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, o.getSpawnPos());
			overworldMobs.add(spawnAt(o, ModEntities.RICARDO, spawn.add(3, 0, 0)));
			overworldMobs.add(spawnAt(o, ModEntities.STALKER, spawn.add(-3, 0, 0)));
			overworldMobs.add(spawnAt(o, EntityType.VILLAGER, spawn.add(0, 0, 3)));
			overworldMobs.add(spawnAt(o, EntityType.WOLF, spawn.add(0, 0, -3)));
			o.setChunkForced(FAR.getX() >> 4, FAR.getZ() >> 4, true);
			o.getChunk(FAR.getX() >> 4, FAR.getZ() >> 4);
			BlockPos far = o.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, FAR);
			UUID r = spawnAt(o, ModEntities.RICARDO, far);
			overworldMobs.add(r);
			o.setChunkForced(FAR.getX() >> 4, FAR.getZ() >> 4, false);
			log("Ricardo, a stalker, a villager and a wolf by the spawn " + spawn + "; a Ricardo far off at " + far + ", left to unload");
		});
		then("the far Ricardo unloaded", () -> server.getOverworld().getEntity(overworldMobs.get(4)) == null,
				() -> log("the far chunk is unloaded (after " + ticks + " ticks)"));
		then("skipped ending", () -> scene = sceneWith(true, 10, 20, 30));
		then("skip", () -> scene.elapsed() >= 3, () -> scene.end(Cutscene.Outcome.SKIPPED));
		then("ending done", () -> idle() && ticks % 5 == 0, () -> {
			EndingState s = state();
			check(s.done && s.stagesApplied == 0b1110 && !s.sceneActive, "done, stages 1 to 3 applied: " + s.stagesApplied);
			check(StoryState.get(server).heartDefeated, "the Heart counts as defeated (infection stops)");
			check(EndingWorld.overworldCleared(), "the overworld is cleared");
			check(EndingRuin.COUNTS[3][0] > 5000, "stage 3 broke " + EndingRuin.COUNTS[3][0] + " blocks");
			Report r = compare();
			check(r.unexpected == 0 && r.total > 7000, "only the temple's own blocks in the stages changed: " + r);
			canaries();
			ServerWorld o = server.getOverworld();
			check(o.getEntity(overworldMobs.get(0)) == null, "Ricardo by the spawn is gone");
			check(o.getEntity(overworldMobs.get(1)) == null, "the stalker is gone");
			check(o.getEntity(overworldMobs.get(2)) != null, "the villager stays");
			check(o.getEntity(overworldMobs.get(3)) != null, "the wolf stays");
			HeartEntity heart = ModEntities.HEART.create(o);
			check(heart != null && !EndingAftermath.leaves(heart), "a Heart from a spawn egg is not taken away");
			BlockPos spawn = o.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, o.getSpawnPos());
			overworldMobs.add(spawnAt(o, ModEntities.WEAVER, spawn.add(5, 0, 5)));
			// the Heart of the fight: the main copy decides what becomes of it; here it goes, to see it never comes back
			for (HeartEntity h : amethyst().getEntitiesByType(ModEntities.HEART, new Box(-60, 50, -60, 60, 200, 60), e -> true)) {
				h.discard();
			}
			int before = state().participants.size();
			EndingWorld.finish(server, true, java.util.Set.of(UUID.randomUUID()));
			check(state().participants.size() == before && idle(), "a second finish changes nothing");
			EndingWorld.breakStage(scene, 2, false);
			check(idle(), "a stage after the ending: nothing queued");
			state().screenPending.add(SOMEONE);
			state().markDirty();
		});
		then("a new creature in the overworld", () -> ticks % 5 == 0, () -> {
			check(server.getOverworld().getEntity(overworldMobs.get(5)) == null, "a weaver spawned after the ending is gone the next tick");
		});
	}

	private static void run3() {
		then("after the restart", () -> ticks > 60, () -> {
			EndingState s = state();
			check(s.done && s.stagesApplied == 0b1110 && s.queue.isEmpty(), "still ended, stages kept, nothing to do");
			check(EndingWorld.overworldCleared(), "the overworld stays cleared");
			check(s.screenPending.contains(SOMEONE), "a player who has not seen the screen yet is remembered");
			check(TempleBuilder.State.get(amethyst()).built, "the temple is not rebuilt");
			Report r = compare();
			check(r.unexpected == 0 && r.total > 7000, "the wreck is still there: " + r);
			int hearts = amethyst().getEntitiesByType(ModEntities.HEART, new Box(-60, 50, -60, 60, 200, 60), e -> true).size();
			check(hearts == 0, "no Heart came back to the temple (" + hearts + ")");
			canaries();
			server.getOverworld().setChunkForced(FAR.getX() >> 4, FAR.getZ() >> 4, true);
		});
		then("the far chunk loaded", () -> ticks > 200, () -> {
			ServerWorld o = server.getOverworld();
			int ricardos = o.getEntitiesByType(ModEntities.RICARDO, new Box(FAR).expand(64, 400, 64), e -> true).size();
			check(ricardos == 0, "the Ricardo saved in an unloaded chunk is gone once it loads (" + ricardos + " left)");
			o.setChunkForced(FAR.getX() >> 4, FAR.getZ() >> 4, false);
		});
	}

	private static Cutscene sceneWith(boolean handler, int s1, int s2, int s3) {
		ServerWorld w = amethyst();
		EndingWorld.Layout layout = EndingWorld.prepare(w, EndingSite.ARENA, 0);
		Cutscene.Builder b = Cutscene.builder(CutsceneDirector.ENDING_DEMO, 200).world(w).viewers(List.of());
		EndingWorld.configure(b, layout);
		b.essential(2, (s, skipping) -> EndingWorld.moveToImpact(s));
		b.essential(s1, (s, skipping) -> EndingWorld.breakStage(s, 1, skipping));
		if (s2 > 0) {
			b.essential(s2, (s, skipping) -> EndingWorld.breakStage(s, 2, skipping));
		}
		if (s3 > 0) {
			b.essential(s3, (s, skipping) -> EndingWorld.breakStage(s, 3, skipping));
		}
		if (handler) {
			b.onEnd((s, outcome) -> {
				if (outcome.completed()) {
					EndingWorld.finish(s);
				} else {
					EndingWorld.cancel(s);
				}
			});
		}
		return b.start();
	}

	private static UUID spawnAt(ServerWorld world, EntityType<?> type, BlockPos pos) {
		Entity e = type.create(world);
		if (e == null) {
			throw new IllegalStateException("cannot create " + type);
		}
		e.refreshPositionAndAngles(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
		if (e instanceof net.minecraft.entity.mob.MobEntity mob) {
			mob.setPersistent();
			mob.initialize(world, world.getLocalDifficulty(pos), SpawnReason.COMMAND, null);
		}
		world.spawnEntity(e);
		return e.getUuid();
	}

	// ---- players' blocks -------------------------------------------------------------------------------------

	private static BlockPos canary1, canary2, canary3;

	private static BlockPos find(int stage, int ry) {
		for (int dx = -34; dx <= 34; dx++) {
			for (int dz = -34; dz <= 34; dz++) {
				int y = TempleDesign.FLOOR_Y + ry;
				BlockState design = TempleDesign.stateAt(dx, y, dz);
				if (design != null && !design.isAir() && EndingRuin.inZone(stage, dx, y, dz)) {
					return new BlockPos(dx, y, dz);
				}
			}
		}
		throw new IllegalStateException("no block of stage " + stage + " at ry " + ry);
	}

	private static void placeCanaries() {
		ServerWorld w = amethyst();
		canary1 = find(1, 10);
		w.setBlockState(canary1, Blocks.DIRT.getDefaultState());
		canary2 = find(3, 10);
		w.setBlockState(canary2, Blocks.CHEST.getDefaultState());
		if (w.getBlockEntity(canary2) instanceof ChestBlockEntity chest) {
			chest.setStack(0, new ItemStack(Items.DIAMOND, 3));
		}
		canary3 = find(2, 0);
		w.setBlockState(canary3, Blocks.COBBLESTONE.getDefaultState());
		log("players' blocks: dirt in the wall at " + canary1 + " (stage 1), a chest with diamonds in a column at " + canary2
				+ " (stage 3), cobblestone in the floor at " + canary3 + " (stage 2)");
	}

	private static void canaries() {
		ServerWorld w = amethyst();
		if (canary1 == null) {
			canary1 = find(1, 10);
			canary2 = find(3, 10);
			canary3 = find(2, 0);
		}
		boolean chest = w.getBlockEntity(canary2) instanceof ChestBlockEntity c && c.getStack(0).isOf(Items.DIAMOND) && c.getStack(0).getCount() == 3;
		check(w.getBlockState(canary1).isOf(Blocks.DIRT) && chest && w.getBlockState(canary3).isOf(Blocks.COBBLESTONE),
				"players' blocks untouched (dirt, chest with its 3 diamonds, cobblestone)");
	}

	// ---- the snapshot ----------------------------------------------------------------------------------------

	private static File snapshotFile() {
		return new File(OUT, "snapshot.bin.gz");
	}

	private static void saveSnapshot() {
		OUT.mkdirs();
		ServerWorld w = amethyst();
		BlockPos.Mutable p = new BlockPos.Mutable();
		try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(new FileOutputStream(snapshotFile())))) {
			for (int y = Y0; y <= Y1; y++) {
				for (int x = X0; x <= X1; x++) {
					for (int z = Z0; z <= Z1; z++) {
						out.writeInt(Block.getRawIdFromState(w.getBlockState(p.set(x, y, z))));
					}
				}
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		log("snapshot of " + (X1 - X0 + 1) * (Z1 - Z0 + 1) * (Y1 - Y0 + 1) + " blocks saved");
	}

	private record Report(int total, int expected, int unexpected, String first) {
		@Override
		public String toString() {
			return total + " changed, " + expected + " by the stages, " + unexpected + " otherwise" + (first.isEmpty() ? "" : " (first: " + first + ")");
		}
	}

	private static Report compare() {
		ServerWorld w = amethyst();
		BlockPos.Mutable p = new BlockPos.Mutable();
		int total = 0, expected = 0, unexpected = 0;
		String first = "";
		try (DataInputStream in = new DataInputStream(new GZIPInputStream(new FileInputStream(snapshotFile())))) {
			for (int y = Y0; y <= Y1; y++) {
				for (int x = X0; x <= X1; x++) {
					for (int z = Z0; z <= Z1; z++) {
						BlockState was = Block.getStateFromRawId(in.readInt());
						BlockState now = w.getBlockState(p.set(x, y, z));
						if (was.equals(now)) {
							continue;
						}
						total++;
						BlockState design = TempleDesign.stateAt(x, y, z);
						boolean staged = false;
						for (int s = 1; s <= EndingRuin.STAGES; s++) {
							staged |= state().applied(s) && EndingRuin.inZone(s, x, y, z);
						}
						if (staged && now.isAir() && was.equals(design)) {
							expected++;
						} else {
							unexpected++;
							if (first.isEmpty()) {
								first = x + " " + y + " " + z + " " + was + " -> " + now;
							}
						}
					}
				}
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		return new Report(total, expected, unexpected, first);
	}

	private static void end() {
		STEPS.clear();
		log(failures == 0 ? "ALL OK" : failures + " FAILED");
		OUT.mkdirs();
		try (PrintWriter w = new PrintWriter(new File(OUT, "report-" + PHASE + ".txt"), StandardCharsets.UTF_8)) {
			REPORT.forEach(w::println);
		} catch (IOException e) {
			AmethystMod.LOGGER.error("cannot write the ending test report", e);
		}
		MinecraftServer s = server;
		server = null;
		Thread watch = new Thread(() -> {
			try {
				Thread.sleep(20000);
				for (ServerWorld w : s.getWorlds()) {
					Object tm = field(w.getChunkManager(), "ticketManager");
					Object byPos = field(tm, "ticketsByPosition");
					Object holders = field(field(w.getChunkManager(), "chunkLoadingManager"), "currentChunkHolders");
					AmethystMod.LOGGER.warn("[endingtest] still stopping: {} tickets {} holders {}", w.getRegistryKey().getValue(), byPos, ((java.util.Map<?, ?>) holders).size());
				}
			} catch (Exception e) {
				AmethystMod.LOGGER.warn("[endingtest] watch failed", e);
			}
		}, "endingtest-watch");
		watch.setDaemon(true);
		watch.start();
		// saved now, then stopped at the start of the next tick (no chunk work of this tick left behind)
		s.saveAll(false, true, true);
		stopping = s;
	}

	private static Object field(Object o, String name) throws ReflectiveOperationException {
		for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
			try {
				java.lang.reflect.Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f.get(o);
			} catch (NoSuchFieldException ignored) {
				// up
			}
		}
		throw new NoSuchFieldException(name);
	}
}
