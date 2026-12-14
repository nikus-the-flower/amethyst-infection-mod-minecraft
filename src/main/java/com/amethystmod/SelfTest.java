package com.amethystmod;

import com.amethystmod.block.ModBlocks;
import com.amethystmod.entity.HeartCrystalEntity;
import com.amethystmod.entity.HeartEntity;
import com.amethystmod.entity.ModEntities;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.TempleBuilder;
import com.amethystmod.world.TempleDesign;
import com.amethystmod.world.TowerBuilder;
import com.amethystmod.world.TowerDesign;
import com.amethystmod.world.TowerState;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.MapColor;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.Heightmap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Development self-test, only active with -Damethystmod.selftest=true. Once the tower and the temple
 * are built it draws maps of the Amethyst world and cross-sections of both buildings into
 * run/selftest/, then fights the Heart with two invulnerable dummy players through every stage,
 * checks that the return portal opens, writes a report and stops the server.
 */
public final class SelfTest {
	/** Fake players used as boss targets during the test (empty otherwise). */
	public static final List<ServerPlayerEntity> DUMMIES = new ArrayList<>();
	/** Balance table: armoured stand-ins the bosses aim area attacks at (empty outside the self-test). */
	public static final List<net.minecraft.entity.LivingEntity> STAND_INS = new ArrayList<>();
	private static final boolean ENABLED = Boolean.getBoolean("amethystmod.selftest");
	private static final int MAP_RADIUS = Integer.getInteger("amethystmod.selftest.radius", 192);
	private static final File OUT = new File("selftest");
	private static final List<String> REPORT = new ArrayList<>();

	private static int phase;
	/** The story places test: ticks left, the altar, the dummy talking to Ricardo. */
	private static int siteTicks;
	private static BlockPos altarPos;
	private static ServerPlayerEntity siteDummy;
	/** The infection core test: ticks since its start (0 = not running), the world, its dummy and its core. */
	private static int coreTicks;
	private static ServerWorld coreWorld;
	private static ServerPlayerEntity coreDummy;
	private static com.amethystmod.world.CoreState.Core testCore;
	private static final int CORE_X = 170;
	private static final int CORE_Z = 40;
	private static final int CORE_TEST_TICKS = 1000;
	/** The Amitariel test runs alongside the rest: ticks left, his dummy, the boss. */
	private static int amitTicks;
	private static ServerPlayerEntity amitDummy;
	private static com.amethystmod.entity.AmitarielEntity amitariel;
	/** The reflection test, after his moves: ticks left (the hall shatters, he dies there, everyone comes back). */
	private static int reflTicks;
	private static final int REFL_TICKS = 260;
	private static int ticks;
	private static int mapRow;
	private static BufferedImage map;
	private static BufferedImage biomes;
	private static final Map<String, Integer> biomeColors = new HashMap<>();
	private static final Map<String, Integer> biomeCounts = new HashMap<>();
	private static HeartEntity heart;
	private static ServerPlayerEntity fallDummy;
	private static final int[] STAGE_END = {1300, 2400, 3500, 7000};
	private static HeartEntity.Move lastMove = HeartEntity.Move.NONE;

	private SelfTest() {
	}

	public static void register() {
		if (!ENABLED) {
			return;
		}
		ServerLifecycleEvents.SERVER_STARTED.register(server -> log("server started"));
		ServerTickEvents.END_SERVER_TICK.register(SelfTest::tick);
	}

	private static void log(String line) {
		AmethystMod.LOGGER.info("[selftest] {}", line);
		REPORT.add(line);
	}

	private static void tick(MinecraftServer server) {
		try {
			step(server);
		} catch (Throwable e) {
			log("FAILED: " + e);
			for (StackTraceElement el : e.getStackTrace()) {
				REPORT.add("    at " + el);
			}
			finish(server);
		}
	}

	private static void step(MinecraftServer server) throws IOException {
		ServerWorld amethyst = server.getWorld(AmethystWorld.WORLD);
		ticks++;
		if (amitTicks > 0) {
			amitarielTick(server.getOverworld());
		}
		if (reflTicks > 0) {
			reflectionTick(server);
		}
		if (balTicks > 0) {
			balanceTick(server.getOverworld());
		}
		if (finishing && amitTicks <= 0 && reflTicks <= 0 && balTicks <= 0) {
			finishing = false;
			finish(server);
			return;
		}
		if (coreTicks > 0) {
			coreTick();
		}
		if (siteTicks > 0) {
			sitesTick(server.getOverworld());
		}
		switch (phase) {
			case 0 -> {
				if (amethyst == null) {
					log("FAILED: the Amethyst world does not exist");
					finish(server);
					return;
				}
				if (!TowerBuilder.busy() && !TempleBuilder.busy() && ticks > 40) {
					log("tower and temple built after " + ticks + " ticks");
					OUT.mkdirs();
					sliceTower(server.getOverworld());
					// Keep the new temple ticking while the map is sampled, even during tick sprint.
					for (int cx = -3; cx <= 2; cx++) {
						for (int cz = -3; cz <= 2; cz++) {
							amethyst.setChunkForced(cx, cz, true);
						}
					}
					sliceTemple(amethyst);
					for (int cx=0;cx<=3;cx++) for (int cz=3;cz<=6;cz++) amethyst.setChunkForced(cx,cz,true);
					int size = MAP_RADIUS * 2;
					map = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
					biomes = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
					phase = 1;
				}
			}
			case 1 -> {
				for (int n = 0; n < 4 && mapRow < MAP_RADIUS * 2; n++, mapRow++) {
					mapRow(amethyst, mapRow);
				}
				if (mapRow >= MAP_RADIUS * 2) {
					ImageIO.write(map, "png", new File(OUT, "amethyst_map.png"));
					slice(amethyst, 120, -MAP_RADIUS, MAP_RADIUS - 1, 0, 255, "terrain_slice_x120.png");
					Map<String, Integer> surface = new HashMap<>();
					for (int x = -MAP_RADIUS; x < MAP_RADIUS; x += 3) {
						for (int z = -MAP_RADIUS; z < MAP_RADIUS; z += 3) {
							BlockPos top = new BlockPos(x, amethyst.getTopY(Heightmap.Type.WORLD_SURFACE, x, z) - 1, z);
							surface.merge(amethyst.getBlockState(top).getBlock().getTranslationKey(), 1, Integer::sum);
						}
					}
					surface.forEach((k, v) -> log("surface block " + k + ": " + v));
					ImageIO.write(biomes, "png", new File(OUT, "amethyst_biomes.png"));
					int total = biomeCounts.values().stream().mapToInt(Integer::intValue).sum();
					biomeCounts.forEach((k, v) -> log(String.format("biome %s: %.1f%% (color #%06x)", k, 100.0 * v / total, biomeColors.get(k))));
					log("maps written");
					phase = 2;
					ticks = 0;
				}
			}
			case 2 -> {
				if (ticks >= 60) {
					if (ticks < 1200 && amethyst.getEntitiesByType(ModEntities.HEART,
							new Box(-40, 60, -40, 40, 200, 40), Entity::isAlive).isEmpty()) return;
					// the tower rift has been open all along, so its landing spots should be ready: no waiting
					long t0 = System.nanoTime();
					net.minecraft.util.math.Vec3d arrival = AmethystWorld.findArrival(amethyst, amethyst.getRandom());
					log("rift arrival chosen in " + (System.nanoTime() - t0) / 1_000_000 + " ms at " + BlockPos.ofFloored(arrival));
					startFight(amethyst);
					phase = 3;
					ticks = 0;
				}
			}
			case 3 -> fight(server, amethyst);
			default -> {
			}
		}
	}

	// ---- pictures ------------------------------------------------------------------------

	private static int shade(int rgb, double f) {
		int r = (int) Math.min(255, ((rgb >> 16) & 255) * f);
		int g = (int) Math.min(255, ((rgb >> 8) & 255) * f);
		int b = (int) Math.min(255, (rgb & 255) * f);
		return r << 16 | g << 8 | b;
	}

	private static int colorOf(ServerWorld world, BlockPos pos, BlockState state) {
		if (state.isAir()) {
			return 0x100818;
		}
		if (state.isOf(ModBlocks.CLEAR_AMETHYST)) {
			return 0xC8A0FF;
		}
		if (state.isOf(ModBlocks.BRILLIANT_AMETHYST)) {
			return 0xFFD0FF;
		}
		return state.getMapColor(world, pos).getRenderColor(MapColor.Brightness.NORMAL) & 0xFFFFFF;
	}

	private static void mapRow(ServerWorld world, int row) {
		int z = row - MAP_RADIUS;
		for (int col = 0; col < MAP_RADIUS * 2; col++) {
			int x = col - MAP_RADIUS;
			world.getChunk(x >> 4, z >> 4);
			int top = world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z);
			int rgb;
			if (top <= world.getBottomY()) {
				rgb = 0x05030A;
			} else {
				BlockPos pos = new BlockPos(x, top - 1, z);
				rgb = shade(colorOf(world, pos, world.getBlockState(pos)), 0.45 + 0.75 * (top - 30) / 150.0);
			}
			map.setRGB(col, row, rgb);
			String biome = world.getBiome(new BlockPos(x, Math.max(top, 80), z)).getKey().map(k -> k.getValue().getPath()).orElse("?");
			int color = biomeColors.computeIfAbsent(biome, b -> 0x404040 + (b.hashCode() & 0xBFBFBF));
			biomeCounts.merge(biome, 1, Integer::sum);
			biomes.setRGB(col, row, top <= world.getBottomY() ? 0 : color);
		}
	}

	private static void slice(ServerWorld world, int minZ, int maxZ, int minY, int maxY, String name) throws IOException {
		slice(world, 0, minZ, maxZ, minY, maxY, name);
	}

	private static void slice(ServerWorld world, int x, int minZ, int maxZ, int minY, int maxY, String name) throws IOException {
		BufferedImage img = new BufferedImage(maxZ - minZ + 1, maxY - minY + 1, BufferedImage.TYPE_INT_RGB);
		for (int z = minZ; z <= maxZ; z++) {
			for (int y = minY; y <= maxY; y++) {
				BlockPos pos = new BlockPos(x, y, z);
				img.setRGB(z - minZ, maxY - y, colorOf(world, pos, world.getBlockState(pos)));
			}
		}
		ImageIO.write(img, "png", new File(OUT, name));
	}

	private static void sliceTower(ServerWorld overworld) throws IOException {
		TowerState state = TowerState.get(overworld);
		TowerDesign design = new TowerDesign(state.baseY);
		overworld.getChunk(0, 0);
		slice(overworld, -40, 40, state.baseY - 8, design.topY() + 2, "tower_slice.png");
		front(overworld, state.baseY - 8, design.topY() + 2, "tower_front.png");
		log("tower base y=" + state.baseY + ", top y=" + design.topY() + ", hall floor " + design.floorY(TowerDesign.BOSS_FLOOR)
				+ ", amitariel " + overworld.getEntitiesByType(ModEntities.AMITARIEL, new Box(-20, state.baseY, -20, 20, design.topY(), 20), e -> true).size());
		int blocked = 0;
		for (int z = 13; z <= TowerDesign.REACH; z++) {
			for (int x = -1; x <= 1; x++) {
				for (int y = state.baseY + 1; y <= state.baseY + 2; y++) {
					if (!overworld.getBlockState(new BlockPos(x, y, z)).getCollisionShape(overworld, new BlockPos(x, y, z)).isEmpty()) {
						blocked++;
					}
				}
			}
		}
		log("path to the door: " + blocked + " solid blocks in the way");
		startAmitarielTest(overworld, design);
		startCoreTest(overworld);
		startSitesTest(overworld);
		// Amitariel's fall opens the rift in his hall
		com.amethystmod.entity.RiftManager.openTowerRift(overworld);
		log("tower rift after his fall: " + overworld.getEntitiesByType(ModEntities.RIFT, new Box(design.riftPos()).expand(3), e -> true).size()
				+ " at " + design.riftPos() + ", arrival block " + overworld.getBlockState(design.arrivalPos()).getBlock()
				+ " / " + overworld.getBlockState(design.arrivalPos().up()).getBlock());
	}

	/** The tower seen from the south: the first block met along each line of sight. */
	private static void front(ServerWorld world, int minY, int maxY, String name) throws IOException {
		int r = TowerDesign.REACH + 4;
		BufferedImage img = new BufferedImage(r * 2 + 1, maxY - minY + 1, BufferedImage.TYPE_INT_RGB);
		for (int x = -r; x <= r; x++) {
			for (int y = minY; y <= maxY; y++) {
				int color = 0x9AB8E0;
				for (int z = r; z >= -r; z--) {
					BlockPos pos = new BlockPos(x, y, z);
					BlockState s = world.getBlockState(pos);
					if (!s.isAir()) {
						color = shade(colorOf(world, pos, s), 0.6 + 0.4 * (z + r) / (2.0 * r));
						break;
					}
				}
				img.setRGB(x + r, maxY - y, color);
			}
		}
		ImageIO.write(img, "png", new File(OUT, name));
	}

	private static void sliceTemple(ServerWorld world) throws IOException {
		slice(world, -50, 50, TempleDesign.bottomY(), TempleDesign.topY() + 2, "temple_slice.png");
		BufferedImage img = new BufferedImage(97, 97, BufferedImage.TYPE_INT_RGB);
		int y = TempleDesign.FLOOR_Y + 1;
		for (int x = -48; x <= 48; x++) {
			for (int z = -48; z <= 48; z++) {
				BlockPos pos = new BlockPos(x, y, z);
				BlockState s = world.getBlockState(pos);
				img.setRGB(x + 48, z + 48, s.isAir() ? colorOf(world, pos.down(), world.getBlockState(pos.down())) : shade(colorOf(world, pos, s), 1.4));
			}
		}
		ImageIO.write(img, "png", new File(OUT, "temple_floor_plan.png"));
	}

	// ---- the fight -----------------------------------------------------------------------

	private static void startFight(ServerWorld world) {
		List<HeartEntity> hearts = world.getEntitiesByType(ModEntities.HEART, new Box(-40, 60, -40, 40, 200, 40), Entity::isAlive);
		if (hearts.isEmpty()) {
			log("FAILED: no Heart in the temple");
			finish(world.getServer());
			return;
		}
		heart = hearts.get(0);
		log("Heart found at " + heart.getBlockPos() + " health " + heart.getHealth());
		double[][] spots = {{9, 0}, {-7, 7}};
		for (int i = 0; i < spots.length; i++) {
			FakePlayer dummy = FakePlayer.get(world, new GameProfile(UUID.nameUUIDFromBytes(("amethyst-dummy-" + i).getBytes(StandardCharsets.UTF_8)), "Dummy" + i));
			dummy.refreshPositionAndAngles(heart.getX() + spots[i][0], heart.getY(), heart.getZ() + spots[i][1], 0, 0);
			dummy.setInvulnerable(true);
			DUMMIES.add(dummy);
		}
	}

	private static String lastStatus = "";

	private static void fight(MinecraftServer server, ServerWorld world) {
		if (heart == null) {
			return;
		}
		if (ticks % 20 == 0) {
			String status = "stage " + heart.getStage() + " health " + Math.round(heart.getHealth()) + "/" + Math.round(heart.getMaxHealth())
					+ " pylons " + world.getEntitiesByType(ModEntities.HEART_PYLON, heart.getBoundingBox().expand(40), Entity::isAlive).size()
					+ " sentinels " + world.getEntitiesByType(ModEntities.HEART_SENTINEL, heart.getBoundingBox().expand(40), Entity::isAlive).size()
					+ " nodes " + world.getEntitiesByType(ModEntities.HEART_NODE, heart.getBoundingBox().expand(10), Entity::isAlive).size();
			if (!status.equals(lastStatus)) {
				log("t=" + ticks + " " + status);
				lastStatus = status;
			}
		}
		if (ticks == 160) {
			for (HeartCrystalEntity pylon : world.getEntitiesByType(ModEntities.HEART_PYLON, heart.getBoundingBox().expand(40), Entity::isAlive)) {
				pylon.damage(world.getDamageSources().genericKill(), Float.MAX_VALUE);
			}
			log("pylons destroyed");
		}
		HeartEntity.Move move = heart.currentMove();
		if (move != lastMove) {
			if (move != HeartEntity.Move.NONE) {
				log("t=" + ticks + " stage " + heart.getStage() + " attack " + move);
			}
			lastMove = move;
		}
		// each phase runs for a while, then its health bar is emptied in one blow
		for (int i = 0; i < 3; i++) {
			if (ticks == STAGE_END[i]) {
				heart.damage(world.getDamageSources().magic(), 1_000_000f);
				log("t=" + ticks + " phase bar emptied: stage now " + heart.getStage() + " health " + heart.getHealth() + "/" + heart.getMaxHealth());
			}
			if (ticks == STAGE_END[i] - 300) {
				probeWeakPoints(world);
			}
		}
		if (ticks == STAGE_END[2] + 10) {
			// the last phase plays every brick-built attack once, so each one runs at least once
			for (HeartEntity.Move m : HeartEntity.Move.values()) {
				if (m.scripted()) {
					HeartEntity.FORCED.add(m);
				}
			}
		}
		int end = STAGE_END[3];
		if (ticks == end - 300) {
			probeWeakPoints(world);
			heart.setHealth(heart.getMaxHealth() * 0.06f);
			log("Heart health set to 6% of the last bar");
		}
		if (ticks == end) {
			heart.damage(world.getDamageSources().magic(), 1_000_000f);
			log("Heart dealt a killing blow: dying=" + heart.isAlive() + " health " + heart.getHealth());
		}
		if (ticks == end + 1460 && (!heart.isAlive() || com.amethystmod.ending.EndingWorld.storyDone(server))) {
			throw new IllegalStateException("The phase-five finale committed before the tunnel");
		}
		if (ticks == end + com.amethystmod.cutscene.CutsceneDirector.ENDING_DEMO_TICKS + 40) {
			if (heart.isAlive() || !com.amethystmod.ending.EndingWorld.storyDone(server)) {
				throw new IllegalStateException("The phase-five finale did not commit");
			}
			verifyPlain(world);
			log("after death scene: heart alive=" + heart.isAlive());
			int rifts = world.getEntitiesByType(ModEntities.RIFT,
					new Box(BlockPos.ofFloored(com.amethystmod.entity.RiftManager.templeRift())).expand(3), e -> true).size();
			if (rifts != 0) throw new IllegalStateException("Legacy temple rift spawned after the finale");
			log("temple rift after the Heart: " + rifts + ", old frame " + world.getBlockState(TempleDesign.portalKeystone()).getBlock());
			log("SUCCESS");
			finish(server);
		}
	}

	private static void verifyPlain(ServerWorld world) {
		int spikes=0;
		for (int x=0;x<64;x++) for (int z=49;z<106;z++) {
			if (world.getBlockState(new BlockPos(x,105,z)).isOf(com.amethystmod.block.ModBlocks.AMETHYST_CRYSTAL_BLOCK)) spikes++;
		}
		for (int d=8;d<47;d++) {
			var floor=BlockPos.ofFloored(com.amethystmod.ending.EndingSite.local(0,0,d));
			if (world.getBlockState(floor.down()).isAir() || !world.getBlockState(floor).isAir())
				throw new IllegalStateException("Blocked or missing landing corridor at "+floor);
		}
		if(spikes<1)throw new IllegalStateException("Missing plain crystals");
		log("Crystal plain: "+spikes+" tall crystal blocks, clear flight corridor");
	}

	/** Infected columns (top block infected) and land columns (top block not water) in a square around a point. */
	private static int[] countLand(ServerWorld world, int cx, int cz, int r) {
		int infected = 0;
		int land = 0;
		// an unloaded chunk would read as empty ground: load them all first
		for (int x = (cx - r) >> 4; x <= (cx + r) >> 4; x++) {
			for (int z = (cz - r) >> 4; z <= (cz + r) >> 4; z++) {
				world.getChunk(x, z);
			}
		}
		BlockPos.Mutable pos = new BlockPos.Mutable();
		for (int x = cx - r; x <= cx + r; x++) {
			for (int z = cz - r; z <= cz + r; z++) {
				if ((x - cx) * (x - cx) + (z - cz) * (z - cz) > r * r) {
					continue;
				}
				BlockState top = world.getBlockState(pos.set(x, world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z) - 1, z));
				if (!top.getFluidState().isEmpty()) {
					continue;
				}
				land++;
				if (InfectionSpread.isInfected(top)) {
					infected++;
				}
			}
		}
		return new int[]{infected, land};
	}

	private static int countWastes(ServerWorld world, int cx, int cz, int r) {
		int n = 0;
		for (int x = cx - r; x <= cx + r; x += 4) {
			for (int z = cz - r; z <= cz + r; z += 4) {
				int y = world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
				if (world.getBiome(new BlockPos(x, y, z)).matchesKey(InfectionManager.CRYSTAL_WASTES)) {
					n++;
				}
			}
		}
		return n;
	}

	private static com.amethystmod.entity.InfectionCoreEntity coreEntity(ServerWorld world) {
		List<com.amethystmod.entity.InfectionCoreEntity> list = world.getEntitiesByType(ModEntities.INFECTION_CORE,
				new Box(CORE_X - 4, world.getBottomY(), CORE_Z - 4, CORE_X + 5, world.getTopY(), CORE_Z + 5), e -> e.isAlive());
		return list.isEmpty() ? null : list.get(0);
	}

	/**
	 * The infection core test, away from the tower: plants a phase-1 core with a dummy beside it and lets it
	 * paint its land; then raises it to phase 3 and checks the barrier (a plain blow and a purified one), its
	 * creatures, the crystal wastes, a geode, and that its land stays when it dies. Also checks the tower's land.
	 */
	private static void startCoreTest(ServerWorld world) {
		for (int cx = (CORE_X >> 4) - 6; cx <= (CORE_X >> 4) + 6; cx++) {
			for (int cz = (CORE_Z >> 4) - 6; cz <= (CORE_Z >> 4) + 6; cz++) {
				world.setChunkForced(cx, cz, true);
				world.getChunk(cx, cz);
			}
		}
		coreWorld = world;
		int ground = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, CORE_X, CORE_Z);
		FakePlayer dummy = FakePlayer.get(world, new GameProfile(UUID.nameUUIDFromBytes("amethyst-dummy-core".getBytes(StandardCharsets.UTF_8)), "DummyC"));
		dummy.refreshPositionAndAngles(CORE_X + 4, ground, CORE_Z, 0, 0);
		dummy.setInvulnerable(true);
		coreDummy = dummy;
		DUMMIES.add(dummy);
		int[] before = countLand(world, CORE_X, CORE_Z, 40);
		InfectionManager.resetStats();
		testCore = CoreManager.plant(world, new BlockPos(CORE_X, ground, CORE_Z), 1);
		// most of the way through phase 1, so that its land is already some 20 blocks wide
		testCore.born -= (long) (CoreManager.phase2Ticks(world) * 0.6);
		coreTicks = 1;
		log("Core test: server tick before the core: avg " + String.format("%.1f", world.getServer().getAverageTickTime()) + " ms");
		int[] center = countLand(world, 0, 0, 46);
		log("Core test: core #" + testCore.id + " planted at " + CORE_X + " " + ground + " " + CORE_Z + ", land radius "
				+ Math.round(CoreManager.radius(testCore, world)) + ", infected columns around before: " + before[0] + "/" + before[1]
				+ "; the tower's land (r 46): " + center[0] + "/" + center[1] + " columns infected");
	}

	private static void coreTick() {
		ServerWorld world = coreWorld;
		int t = coreTicks++;
		com.amethystmod.entity.InfectionCoreEntity core = coreEntity(world);
		if (t == 400) {
			int[] land = countLand(world, CORE_X, CORE_Z, 40);
			log("Core test, phase 1 after 400 ticks: entity " + (core != null) + (core != null ? " phase " + core.getPhase() + " height " + core.getHeight() : "")
					+ ", infected columns " + land[0] + "/" + land[1] + "; " + InfectionManager.stats());
			try {
				topView(world, new BlockPos(CORE_X, world.getTopY(Heightmap.Type.MOTION_BLOCKING, CORE_X, CORE_Z), CORE_Z), 60, "core_phase1_top.png");
			} catch (IOException e) {
				log("Core test: " + e);
			}
			InfectionManager.resetStats();
			CoreManager.setPhase(world, testCore, 3);
		}
		if (t == 460 && core != null) {
			coreDummy.refreshPositionAndAngles(core.getX() + 2.5, core.getY(), core.getZ(), 90, 0);
			log("Core test, phase 3: entity phase " + core.getPhase() + ", height " + core.getHeight() + ", health " + core.getHealth()
					+ ", barrier " + core.getBarrier());
			coreDummy.setStackInHand(net.minecraft.util.Hand.MAIN_HAND, new net.minecraft.item.ItemStack(net.minecraft.item.Items.DIAMOND_SWORD));
			float h = core.getHealth();
			float b = core.getBarrier();
			core.damage(world.getDamageSources().playerAttack(coreDummy), 10.0f);
			log("Core test: a diamond sword blow: health " + h + " -> " + core.getHealth() + ", barrier " + b + " -> " + core.getBarrier());
			coreDummy.setStackInHand(net.minecraft.util.Hand.MAIN_HAND, new net.minecraft.item.ItemStack(com.amethystmod.item.ModItems.PURIFIER_BLADE));
			h = core.getHealth();
			b = core.getBarrier();
			core.damage(world.getDamageSources().playerAttack(coreDummy), 10.0f);
			log("Core test: a purifier's blade blow: health " + h + " -> " + core.getHealth() + ", barrier " + b + " -> " + core.getBarrier()
					+ " (purified: " + com.amethystmod.entity.InfectionCoreEntity.purified(world.getDamageSources().playerAttack(coreDummy)) + ")");
			coreDummy.refreshPositionAndAngles(CORE_X + 4, core.getY(), CORE_Z, 0, 0);
		}
		if (t >= 420 && t < CORE_TEST_TICKS && t % 60 == 0) {
			int[] land = countLand(world, CORE_X, CORE_Z, 92);
			log("Core test, front: tick " + t + ", land radius " + Math.round(CoreManager.radius(testCore, world)) + ", infected columns " + land[0]
					+ "/" + land[1] + ", whole server tick avg " + String.format("%.1f", world.getServer().getAverageTickTime()) + " ms");
		}
		if (t == CORE_TEST_TICKS) {
			int[] land = countLand(world, CORE_X, CORE_Z, 60);
			int mobs = world.getEntitiesByClass(com.amethystmod.entity.AmethystMob.class, new Box(CORE_X - 24, world.getBottomY(), CORE_Z - 24,
					CORE_X + 24, world.getTopY(), CORE_Z + 24), e -> !(e instanceof com.amethystmod.entity.InfectionCoreEntity)).size();
			log("Core test, phase 3 after " + (CORE_TEST_TICKS - 400) + " ticks: land radius " + Math.round(CoreManager.radius(testCore, world))
					+ ", infected columns " + land[0] + "/" + land[1] + ", crystal wastes cells " + countWastes(world, CORE_X, CORE_Z, 60)
					+ ", creatures around " + mobs + ", barrier " + (core != null ? core.getBarrier() : -1) + "; " + InfectionManager.stats());
			try {
				topView(world, new BlockPos(CORE_X, world.getTopY(Heightmap.Type.MOTION_BLOCKING, CORE_X, CORE_Z), CORE_Z), 70, "core_phase3_top.png");
				slice(world, CORE_X, CORE_Z - 70, CORE_Z + 70, world.getTopY(Heightmap.Type.MOTION_BLOCKING, CORE_X, CORE_Z) - 20,
						world.getTopY(Heightmap.Type.MOTION_BLOCKING, CORE_X, CORE_Z) + 25, "core_phase3_slice.png");
			} catch (IOException e) {
				log("Core test: " + e);
			}
			com.amethystmod.world.CoreState.Core child = CoreManager.throwGeode(world, testCore);
			log("Core test: geode " + (child == null ? "found no place" : "landed at " + child.x + " " + child.z + " (core #" + child.id + ", phase "
					+ CoreManager.phase(child, world) + ")") + "; cores in the world " + com.amethystmod.world.CoreState.get(world.getServer()).cores.size());
			if (core != null) {
				core.damage(world.getDamageSources().genericKill(), Float.MAX_VALUE);
			}
			int[] after = countLand(world, CORE_X, CORE_Z, 60);
			log("Core test: core destroyed (alive " + (core != null && core.isAlive()) + ", record left "
					+ (CoreManager.core(world.getServer(), testCore.id) != null) + "), infected columns now " + after[0] + "/" + after[1]);
			int[] center = countLand(world, 0, 0, 46);
			log("Core test: the tower's land (r 46): " + center[0] + "/" + center[1] + " columns infected");
			try {
				topView(world, new BlockPos(0, world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, 30, 30), 0), 64, "tower_land_top.png");
			} catch (IOException e) {
				log("Core test: " + e);
			}
			DUMMIES.remove(coreDummy);
			coreDummy.discard();
			for (int cx = (CORE_X >> 4) - 6; cx <= (CORE_X >> 4) + 6; cx++) {
				for (int cz = (CORE_Z >> 4) - 6; cz <= (CORE_Z >> 4) + 6; cz++) {
					world.setChunkForced(cx, cz, false);
				}
			}
			coreTicks = 0;
		}
	}

	/** Top-down picture of a place: the colour of the highest block of each column. */
	private static void topView(ServerWorld world, BlockPos c, int r, String name) throws IOException {
		BufferedImage img = new BufferedImage(r * 2 + 1, r * 2 + 1, BufferedImage.TYPE_INT_RGB);
		for (int x = -r; x <= r; x++) {
			for (int z = -r; z <= r; z++) {
				int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, c.getX() + x, c.getZ() + z) - 1;
				BlockPos pos = new BlockPos(c.getX() + x, top, c.getZ() + z);
				int color = colorOf(world, pos, world.getBlockState(pos));
				img.setRGB(x + r, z + r, shade(color, 0.55 + 0.45 * Math.max(0, Math.min(1, (top - c.getY() + 12) / 24.0))));
			}
		}
		ImageIO.write(img, "png", new File(OUT, name));
	}

	/** Builds every story place now, takes pictures, then tests the altar and Ricardo's gift. */
	private static void startSitesTest(ServerWorld world) {
		try {
			for (com.amethystmod.world.WorldSites.Kind kind : com.amethystmod.world.WorldSites.Kind.values()) {
				com.amethystmod.world.WorldSites.Site site = com.amethystmod.world.WorldSites.site(world.getServer(), kind);
				if (!site.built) {
					com.amethystmod.world.WorldSites.buildNow(world, site);
				}
				BlockPos o = site.origin();
				world.setChunkForced(o.getX() >> 4, o.getZ() >> 4, true);
				int scanR = (kind == com.amethystmod.world.WorldSites.Kind.HOUSE) ? 24
						: (kind == com.amethystmod.world.WorldSites.Kind.CASTLE ? 40 : 68);
				int chests = 0;
				for (BlockPos p : BlockPos.iterate(o.add(-scanR, -16, -scanR), o.add(scanR, 14, scanR))) {
					if (world.getBlockState(p).isOf(net.minecraft.block.Blocks.CHEST)) {
						chests++;
					}
				}
				if (kind == com.amethystmod.world.WorldSites.Kind.CRATER) {
					if (world.getBlockState(o.add(0, -69, -4)).isOf(net.minecraft.block.Blocks.CHEST)) {
						chests++; // Floor 3 Sanctum Purity Shard chest
					}
				}
				log("Site " + kind.id() + " at " + o + " (distance " + Math.round(Math.sqrt((double) o.getX() * o.getX() + (double) o.getZ() * o.getZ()))
						+ "), chests " + chests);
				topView(world, o, scanR, "site_" + kind.id() + "_top.png");
				int yLow = (kind == com.amethystmod.world.WorldSites.Kind.CRATER) ? o.getY() - 78 : o.getY() - 16;
				int sliceR = Math.min(scanR, 44);
				slice(world, o.getX(), o.getZ() - sliceR, o.getZ() + sliceR, yLow, o.getY() + 26, "site_" + kind.id() + "_slice.png");
			}
			log("spawn point " + world.getSpawnPos());
			com.amethystmod.world.WorldSites.Site crater = com.amethystmod.world.WorldSites.site(world.getServer(), com.amethystmod.world.WorldSites.Kind.CRATER);
			altarPos = crater.origin().add(0, -com.amethystmod.world.SiteDesigns.CRATER_DEPTH + 1, 0);
			List<com.amethystmod.block.AltarBlockEntity> pedestals = com.amethystmod.block.AltarBlockEntity.pedestals(world, altarPos);
			log("altar block " + world.getBlockState(altarPos).getBlock() + ", pedestals " + pedestals.size()
					+ ", ricardo " + world.getEntitiesByType(ModEntities.RICARDO, new Box(altarPos).expand(30), e -> true).size());
			net.minecraft.item.Item[] relics = {com.amethystmod.item.ModItems.PURITY_SHARD, com.amethystmod.item.ModItems.EMPEROR_CROWN,
					com.amethystmod.item.ModItems.CHAOS_FLASK};
			for (int i = 0; i < pedestals.size() && i < 3; i++) {
				pedestals.get(i).setStack(new net.minecraft.item.ItemStack(relics[i]));
			}
			log("altar awake with the relics: " + com.amethystmod.block.AltarBlockEntity.awake(world, altarPos));
			if (world.getBlockEntity(altarPos) instanceof com.amethystmod.block.AltarBlockEntity altar) {
				altar.beginRitual(new net.minecraft.item.ItemStack(com.amethystmod.item.ModItems.AMETHYST_ESSENCE, 5));
			}
			siteTicks = 120;
		} catch (IOException e) {
			log("Sites test: " + e);
		}
	}

	private static void sitesTick(ServerWorld world) {
		siteTicks--;
		if (siteTicks > 0) {
			return;
		}
		if (world.getBlockEntity(altarPos) instanceof com.amethystmod.block.AltarBlockEntity altar) {
			log("after the ritual the altar holds " + altar.getStack() + ", story altar awakened "
					+ com.amethystmod.world.StoryState.get(world.getServer()).altarAwakened);
		}
		List<com.amethystmod.entity.RicardoEntity> ricardo = world.getEntitiesByType(ModEntities.RICARDO, new Box(altarPos).expand(30), e -> true);
		if (!ricardo.isEmpty()) {
			FakePlayer dummy = FakePlayer.get(world, new GameProfile(UUID.nameUUIDFromBytes("amethyst-dummy-ricardo".getBytes(StandardCharsets.UTF_8)), "DummyR"));
			dummy.refreshPositionAndAngles(ricardo.get(0).getX() + 1, ricardo.get(0).getY(), ricardo.get(0).getZ(), 0, 0);
			ricardo.get(0).act(dummy, "gift");
			log("Ricardo's gift: amulet " + dummy.getInventory().contains(new net.minecraft.item.ItemStack(com.amethystmod.item.ModItems.PURITY_AMULET))
					+ ", offers " + ricardo.get(0).getOffers().size()
					+ ", sells the gnome axe " + ricardo.get(0).getOffers().stream().anyMatch(o -> o.getSellItem().isOf(com.amethystmod.item.ModItems.GNOME_AXE))
					+ ", the Silver Order sword " + ricardo.get(0).getOffers().stream().anyMatch(o -> o.getSellItem().isOf(com.amethystmod.item.ModItems.SILVER_ORDER_SWORD)));
		}
		// the gnome axe's leap: the arc it shows must end where it lands
		StringBuilder leaps = new StringBuilder();
		net.minecraft.util.math.Vec3d from = new net.minecraft.util.math.Vec3d(0, 64, 0);
		for (net.minecraft.util.math.Vec3d to : List.of(new net.minecraft.util.math.Vec3d(3, 64, 0), new net.minecraft.util.math.Vec3d(10, 64, 4),
				new net.minecraft.util.math.Vec3d(15, 58, 0), new net.minecraft.util.math.Vec3d(8, 69, -6))) {
			List<net.minecraft.util.math.Vec3d> path = com.amethystmod.item.GnomeAxeItem.path(from, to);
			leaps.append(String.format(" %.2f", path.get(path.size() - 1).distanceTo(to)));
		}
		log("Gnome axe leaps: miss in blocks for 3, 11, 16 down 6, 10 up 5:" + leaps);
	}

	/** Fights Amitariel in his hall with a dummy: each new move is played once, then he is left be. */
	private static void startAmitarielTest(ServerWorld world, TowerDesign design) {
		world.setChunkForced(0, 0, true);
		List<com.amethystmod.entity.AmitarielEntity> found = world.getEntitiesByType(ModEntities.AMITARIEL,
				new Box(-20, design.baseY, -20, 20, design.topY(), 20), e -> true);
		if (found.isEmpty()) {
			// a world from an earlier run: he fell there already, so summon him on his dais again
			com.amethystmod.entity.AmitarielEntity boss = ModEntities.AMITARIEL.create(world);
			if (boss == null) {
				log("Amitariel test: no Amitariel");
				return;
			}
			BlockPos at = design.riftPos();
			boss.refreshPositionAndAngles(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
			world.spawnEntity(boss);
			found = List.of(boss);
			log("Amitariel test: summoned him at " + at);
		}
		amitariel = found.get(0);
		FakePlayer dummy = FakePlayer.get(world, new GameProfile(UUID.nameUUIDFromBytes("amethyst-dummy-amitariel".getBytes(StandardCharsets.UTF_8)), "DummyA"));
		dummy.refreshPositionAndAngles(amitariel.getX() + 7, amitariel.getY(), amitariel.getZ() + 1, 0, 0);
		dummy.setInvulnerable(true);
		amitDummy = dummy;
		DUMMIES.add(dummy);
		amitariel.debugFight(dummy);
		amitTicks = 360;
		log("Amitariel test: fight started, " + amitariel.debugState());
	}

	private static void amitarielTick(ServerWorld world) {
		amitTicks--;
		int t = 360 - amitTicks;
		if (t == 20 || t == 120 || t == 220) {
			amitariel.debugMove((t - 20) / 100);
			log("Amitariel test: move " + new String[]{"whirl", "leap", "spears"}[(t - 20) / 100] + " started, " + amitariel.debugState());
		}
		if (t == 60 || t == 160 || t == 260) {
			log("Amitariel test: +40 ticks, " + amitariel.debugState() + ", phantom spears "
					+ world.getEntitiesByType(ModEntities.PHANTOM_SPEAR, amitariel.getBoundingBox().expand(40), e -> true).size());
		}
		if (t == 300) {
			// a player who falls in the fight is spared: whole again, at the entrance, with what they used up back
			FakePlayer fall = FakePlayer.get(world, new GameProfile(UUID.nameUUIDFromBytes("amethyst-dummy-fall".getBytes(StandardCharsets.UTF_8)), "DummyFall"));
			fall.refreshPositionAndAngles(amitariel.getX() + 3, amitariel.getY(), amitariel.getZ(), 0, 0);
			fall.getInventory().clear();
			fall.getInventory().insertStack(new net.minecraft.item.ItemStack(net.minecraft.item.Items.COOKED_BEEF, 4));
			fall.damage(world.getDamageSources().mobAttack(amitariel), 1.0f);
			fall.getInventory().getStack(0).decrement(1);
			fall.incrementStat(net.minecraft.stat.Stats.USED.getOrCreateStat(net.minecraft.item.Items.COOKED_BEEF));
			// a fake player cannot be hurt: the death is handed to the handler as the game would
			fall.setHealth(0.0f);
			boolean dies = BossDeaths.allowDeath(fall, world.getDamageSources().mobAttack(amitariel), 1000.0f);
			fallDummy = fall;
			log("Death test: after a lethal blow the death goes ahead " + dies + ", health " + fall.getHealth());
		}
		if (t == 303 && fallDummy != null) {
			log("Death test: two ticks later at " + fallDummy.getBlockPos() + " in " + fallDummy.getWorld().getRegistryKey().getValue()
					+ ", beef " + fallDummy.getInventory().count(net.minecraft.item.Items.COOKED_BEEF) + " (had 4, ate 1; a fake player keeps no statistics, so 3 here), "
					+ "fight active " + amitariel.fightActive() + ", building banned there " + BossDeaths.fightNear(world, amitariel.getBlockPos()));
		}
		if (amitTicks == 0) {
			log("Amitariel test: done, " + amitariel.debugState() + ", alive " + amitariel.isAlive() + ", phantom spears left "
					+ world.getEntitiesByType(ModEntities.PHANTOM_SPEAR, amitariel.getBoundingBox().expand(40), e -> true).size());
			// then the fight moves into his reflection
			amitDummy.refreshPositionAndAngles(amitariel.getX() + 6, amitariel.getY(), amitariel.getZ() + 2, 0, 0);
			amitariel.debugShatter();
			reflTicks = REFL_TICKS;
			log("Reflection test: the hall cracks, " + amitariel.debugState());
		}
	}

	private static void reflectionTick(MinecraftServer server) {
		reflTicks--;
		int t = REFL_TICKS - reflTicks;
		ServerWorld overworld = server.getOverworld();
		ServerWorld refl = com.amethystmod.world.Reflection.world(server);
		if (t == 95) {
			if (refl == null) {
				log("Reflection test: FAILED, no reflection world");
				reflTicks = 1;
				return;
			}
			List<com.amethystmod.entity.AmitarielEntity> there = refl.getEntitiesByType(ModEntities.AMITARIEL,
					new Box(-60, 0, -60, 60, 256, 60), e -> true);
			log("Reflection test: +95 ticks, amitariel in the reflection " + there.size() + ", left in the hall "
					+ overworld.getEntitiesByType(ModEntities.AMITARIEL, amitDummy.getBoundingBox().expand(40), e -> true).size()
					+ ", dummy in " + amitDummy.getWorld().getRegistryKey().getValue() + " at " + amitDummy.getBlockPos()
					+ ", disc centre " + refl.getBlockState(new BlockPos(0, com.amethystmod.world.Reflection.FLOOR - 1, 0)).getBlock()
					+ ", disc edge " + refl.getBlockState(new BlockPos(20, com.amethystmod.world.Reflection.FLOOR - 1, 0)).getBlock());
			if (!there.isEmpty()) {
				amitariel = there.get(0);
				log("Reflection test: " + amitariel.debugState());
				amitariel.debugDie();
			}
		}
		if (reflTicks == 0) {
			ServerPlayerEntity d = amitDummy;
			log("Reflection test: done, dummy in " + d.getWorld().getRegistryKey().getValue() + " at " + d.getBlockPos()
					+ ", amitariel alive in the reflection " + (refl == null ? -1 : refl.getEntitiesByType(ModEntities.AMITARIEL,
					new Box(-60, 0, -60, 60, 256, 60), e -> e.isAlive()).size())
					+ ", items in the hall " + overworld.getEntitiesByClass(net.minecraft.entity.ItemEntity.class,
					new Box(com.amethystmod.world.AmethystWorld.towerReturn(overworld), com.amethystmod.world.AmethystWorld.towerReturn(overworld)).expand(6), e -> true).size()
					+ ", players left in the reflection " + (refl == null ? -1 : refl.getPlayers().size()));
			DUMMIES.remove(d);
			d.discard();
			overworld.setChunkForced(0, 0, false);
		}
	}

	/** A dummy strikes the body, then aims at a weak point and strikes it, and reports both. */
	private static void probeWeakPoints(ServerWorld world) {
		ServerPlayerEntity dummy = DUMMIES.stream().filter(d -> d.getWorld() == world).findFirst().orElse(DUMMIES.get(0));
		List<net.minecraft.util.math.Vec3d> points = heart.weakPoints();
		net.minecraft.util.math.Vec3d target = points.isEmpty() ? heart.getPos().add(0, 3, 0) : points.get(0);
		net.minecraft.util.math.Vec3d stand = new net.minecraft.util.math.Vec3d(target.x, heart.getY() - 1, target.z)
				.add(target.subtract(heart.getPos()).multiply(1, 0, 1).normalize().multiply(2.5));
		dummy.refreshPositionAndAngles(stand.x, stand.y, stand.z, 0, 0);
		dummy.lookAt(net.minecraft.command.argument.EntityAnchorArgumentType.EntityAnchor.EYES, target);
		boolean wasOpen = heart.isOpen();
		heart.setOpenForTest(true);
		float before = heart.getHealth();
		heart.timeUntilRegen = 0;
		heart.damage(world.getDamageSources().playerAttack(dummy), 10.0f);
		float aimed = before - heart.getHealth();
		// a blow on the body away from every weak point: from the side, level with the top of the body
		dummy.refreshPositionAndAngles(heart.getX() + 6, heart.getY() + 8, heart.getZ(), 0, 0);
		dummy.lookAt(net.minecraft.command.argument.EntityAnchorArgumentType.EntityAnchor.EYES, heart.getPos().add(0, 9.5, 0));
		before = heart.getHealth();
		heart.timeUntilRegen = 0;
		heart.damage(world.getDamageSources().playerAttack(dummy), 10.0f);
		float body = before - heart.getHealth();
		// an area ability centred on the weak point: it finds the body, and must count as a weak-point hit
		before = heart.getHealth();
		heart.timeUntilRegen = 0;
		for (net.minecraft.entity.LivingEntity e : com.amethystmod.item.Fx.around(world, target, 3.0, t -> t == heart)) {
			e.damage(world.getDamageSources().playerAttack(dummy), 10.0f);
		}
		float area = before - heart.getHealth();
		heart.setOpenForTest(wasOpen);
		log("probe stage " + heart.getStage() + " (opened for the probe) weak points " + points.size()
				+ ": aimed hit took " + aimed + ", body hit took " + body + ", area hit on a weak point took " + area);
	}

	// ---- balance table -----------------------------------------------------------------------

	/** The armour the stand-ins wear: each column of the balance table. */
	private static final String[] KITS = {"none", "diamond", "diamond P4", "netherite P4", "amethyst", "purified", "purified P4"};
	/** How far the stand-in stands from Amitariel for each attack, and how long each attack is given to play out. */
	private static final Map<String, double[]> SETUP = Map.of(
			"melee", new double[]{2.0, 30}, "Lunge", new double[]{10, 120}, "Whirl", new double[]{2.5, 110},
			"Leap", new double[]{10, 100}, "Pillars", new double[]{8, 80}, "Spears", new double[]{12, 220},
			"ShootShards", new double[]{12, 110}, "Storm", new double[]{8, 110}, "Blink", new double[]{8, 70});
	private static final int BAL_Y = 300;
	private static boolean balanceDone;
	private static int balTicks;
	private static final List<com.amethystmod.entity.AmitarielEntity> balBosses = new ArrayList<>();
	private static final List<net.minecraft.entity.mob.MobEntity> balStandIns = new ArrayList<>();
	private static final List<BlockPos> balCentres = new ArrayList<>();
	private static final List<com.amethystmod.entity.AbilityGoals.Windup> balGoals = new ArrayList<>();
	/** The attacks in order, each played in phase 1 then 2: index = phase * attacks + attack. */
	private static int balSlot = -1;
	private static int balSlotTicks;
	/** [slot][kit] = {hits, raw damage, damage taken, biggest single hit}. */
	private static double[][][] balResult;

	/**
	 * Seven Amitariels on platforms high over the overworld, each facing a stand-in in a different armour, play every
	 * attack in both phases. The stand-ins are husks that do not move, with no armour of their own and a huge health
	 * bar refilled before every attack, so the table shows what each attack does to a player who stays in it.
	 */
	private static void startBalance(ServerWorld world) {
		List<String> attacks = com.amethystmod.entity.AmitarielEntity.ATTACKS;
		balResult = new double[attacks.size() * 2][KITS.length][4];
		var protection = world.getRegistryManager().get(net.minecraft.registry.RegistryKeys.ENCHANTMENT)
				.getEntry(net.minecraft.enchantment.Enchantments.PROTECTION).orElseThrow();
		for (int k = 0; k < KITS.length; k++) {
			BlockPos c = new BlockPos(3000 + k * 96, BAL_Y, 3000);
			for (int cx = -1; cx <= 1; cx++) {
				for (int cz = -1; cz <= 1; cz++) {
					world.setChunkForced((c.getX() >> 4) + cx, (c.getZ() >> 4) + cz, true);
				}
			}
			for (BlockPos p : BlockPos.iterate(c.add(-16, -1, -16), c.add(16, -1, 16))) {
				world.setBlockState(p, net.minecraft.block.Blocks.SMOOTH_STONE.getDefaultState());
			}
			net.minecraft.entity.mob.HuskEntity stand = net.minecraft.entity.EntityType.HUSK.create(world);
			com.amethystmod.entity.AmitarielEntity boss = ModEntities.AMITARIEL.create(world);
			if (stand == null || boss == null) {
				log("Balance table: FAILED, cannot create the stand-ins");
				return;
			}
			stand.setAiDisabled(true);
			stand.setPersistent();
			stand.getAttributeInstance(net.minecraft.entity.attribute.EntityAttributes.GENERIC_ARMOR).setBaseValue(0);
			stand.getAttributeInstance(net.minecraft.entity.attribute.EntityAttributes.GENERIC_MAX_HEALTH).setBaseValue(1024);
			stand.getAttributeInstance(net.minecraft.entity.attribute.EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE).setBaseValue(1);
			stand.getAttributeInstance(net.minecraft.entity.attribute.EntityAttributes.ZOMBIE_SPAWN_REINFORCEMENTS).setBaseValue(0);
			net.minecraft.item.Item[] armour = switch (k) {
				case 1, 2 -> new net.minecraft.item.Item[]{net.minecraft.item.Items.DIAMOND_HELMET, net.minecraft.item.Items.DIAMOND_CHESTPLATE,
						net.minecraft.item.Items.DIAMOND_LEGGINGS, net.minecraft.item.Items.DIAMOND_BOOTS};
				case 3 -> new net.minecraft.item.Item[]{net.minecraft.item.Items.NETHERITE_HELMET, net.minecraft.item.Items.NETHERITE_CHESTPLATE,
						net.minecraft.item.Items.NETHERITE_LEGGINGS, net.minecraft.item.Items.NETHERITE_BOOTS};
				case 4 -> new net.minecraft.item.Item[]{com.amethystmod.item.ModItems.AMETHYST_HELMET, com.amethystmod.item.ModItems.AMETHYST_CHESTPLATE,
						com.amethystmod.item.ModItems.AMETHYST_LEGGINGS, com.amethystmod.item.ModItems.AMETHYST_BOOTS};
				case 5, 6 -> new net.minecraft.item.Item[]{com.amethystmod.item.ModItems.PURIFIED_HELMET, com.amethystmod.item.ModItems.PURIFIED_CHESTPLATE,
						com.amethystmod.item.ModItems.PURIFIED_LEGGINGS, com.amethystmod.item.ModItems.PURIFIED_BOOTS};
				default -> new net.minecraft.item.Item[0];
			};
			net.minecraft.entity.EquipmentSlot[] slots = {net.minecraft.entity.EquipmentSlot.HEAD, net.minecraft.entity.EquipmentSlot.CHEST,
					net.minecraft.entity.EquipmentSlot.LEGS, net.minecraft.entity.EquipmentSlot.FEET};
			for (int i = 0; i < armour.length; i++) {
				net.minecraft.item.ItemStack stack = new net.minecraft.item.ItemStack(armour[i]);
				if (KITS[k].endsWith("P4")) {
					stack.addEnchantment(protection, 4);
				}
				stand.equipStack(slots[i], stack);
			}
			stand.setHealth(stand.getMaxHealth());
			stand.refreshPositionAndAngles(c.getX() + 8.5, c.getY(), c.getZ() + 0.5, 0, 0);
			boss.refreshPositionAndAngles(c.getX() + 0.5, c.getY(), c.getZ() + 0.5, 0, 0);
			boss.scripted = true;
			world.spawnEntity(stand);
			world.spawnEntity(boss);
			boss.debugFight(stand);
			balBosses.add(boss);
			balStandIns.add(stand);
			balCentres.add(c);
			balGoals.add(null);
			STAND_INS.add(stand);
		}
		FightLog.hitListener = (boss, victim, attack, raw, taken, blocked) -> {
			int k = balStandIns.indexOf(victim);
			if (k < 0 || balSlot < 0 || balBosses.get(k) != boss) {
				return;
			}
			double[] r = balResult[balSlot][k];
			r[0]++;
			r[1] += raw;
			r[2] += taken;
			r[3] = Math.max(r[3], taken);
		};
		balTicks = 1;
		balSlot = -1;
		balSlotTicks = 0;
		log("Balance table: " + KITS.length + " stand-ins ready");
	}

	private static void balanceTick(ServerWorld world) {
		List<String> attacks = com.amethystmod.entity.AmitarielEntity.ATTACKS;
		for (int k = 0; k < balBosses.size(); k++) {
			com.amethystmod.entity.AbilityGoals.Windup goal = balGoals.get(k);
			if (goal != null) {
				if (goal.shouldContinue()) {
					goal.tick();
				} else {
					goal.stop();
					balGoals.set(k, null);
				}
			}
			// he stays at full health: below half he would transform
			balBosses.get(k).setHealth(balBosses.get(k).getMaxHealth());
		}
		if (--balSlotTicks > 0) {
			return;
		}
		balSlot++;
		if (balSlot >= attacks.size() * 2) {
			balanceReport(attacks);
			return;
		}
		String attack = attacks.get(balSlot % attacks.size());
		int phase = balSlot < attacks.size() ? 1 : 2;
		double[] setup = SETUP.get(attack);
		balSlotTicks = (int) setup[1];
		for (int k = 0; k < balBosses.size(); k++) {
			com.amethystmod.entity.AmitarielEntity boss = balBosses.get(k);
			net.minecraft.entity.mob.MobEntity stand = balStandIns.get(k);
			BlockPos c = balCentres.get(k);
			if (balGoals.get(k) != null) {
				balGoals.get(k).stop();
				balGoals.set(k, null);
			}
			boss.debugPhase(phase);
			boss.setVelocity(net.minecraft.util.math.Vec3d.ZERO);
			boss.refreshPositionAndAngles(c.getX() + 0.5, c.getY(), c.getZ() + 0.5, -90, 0);
			stand.setVelocity(net.minecraft.util.math.Vec3d.ZERO);
			stand.refreshPositionAndAngles(c.getX() + 0.5 + setup[0], c.getY(), c.getZ() + 0.5, 90, 0);
			stand.clearStatusEffects();
			stand.setHealth(stand.getMaxHealth());
			stand.timeUntilRegen = 0;
			boss.debugFight(stand);
			if (attack.equals("melee")) {
				boss.tryAttack(stand);
			} else {
				com.amethystmod.entity.AbilityGoals.Windup goal = boss.debugAbility(attack);
				goal.start();
				balGoals.set(k, goal);
			}
		}
	}

	private static void balanceReport(List<String> attacks) {
		balTicks = 0;
		FightLog.hitListener = null;
		List<String> lines = new ArrayList<>();
		lines.add("Amitariel balance table: damage one use of each attack does to a player who stays in it.");
		lines.add("Each cell: health lost (hits). 20 = a full health bar. 'raw' is the damage before armour, for the first column.");
		for (int phase = 1; phase <= 2; phase++) {
			lines.add("");
			lines.add("Phase " + phase);
			StringBuilder head = new StringBuilder(String.format(java.util.Locale.ROOT, "%-12s %7s", "attack", "raw"));
			for (String kit : KITS) {
				head.append(String.format(java.util.Locale.ROOT, " %13s", kit));
			}
			lines.add(head.toString());
			for (int a = 0; a < attacks.size(); a++) {
				double[][] row = balResult[(phase - 1) * attacks.size() + a];
				StringBuilder line = new StringBuilder(String.format(java.util.Locale.ROOT, "%-12s %7.1f", attacks.get(a), row[0][1]));
				for (double[] cell : row) {
					line.append(String.format(java.util.Locale.ROOT, " %13s", String.format(java.util.Locale.ROOT, "%.1f (%d)", cell[2], (int) cell[0])));
				}
				lines.add(line.toString());
			}
		}
		lines.forEach(SelfTest::log);
		try (PrintWriter out = new PrintWriter(new File(OUT, "balance.txt"), StandardCharsets.UTF_8)) {
			lines.forEach(out::println);
		} catch (IOException e) {
			log("Balance table: cannot write balance.txt: " + e);
		}
		for (int k = 0; k < balBosses.size(); k++) {
			balBosses.get(k).discard();
			balStandIns.get(k).discard();
		}
		STAND_INS.clear();
	}

	/** finish() waits for the Amitariel scenes still playing. */
	private static boolean finishing;

	private static void finish(MinecraftServer server) {
		if (!balanceDone && phase != 99) {
			balanceDone = true;
			startBalance(server.getOverworld());
		}
		if (amitTicks > 0 || reflTicks > 0 || balTicks > 0) {
			finishing = true;
			phase = 98;
			return;
		}
		phase = 99;
		DUMMIES.clear();
		try {
			OUT.mkdirs();
			try (PrintWriter out = new PrintWriter(new File(OUT, "report.txt"), StandardCharsets.UTF_8)) {
				REPORT.forEach(out::println);
			}
		} catch (IOException e) {
			AmethystMod.LOGGER.error("cannot write selftest report", e);
		}
		server.stop(false);
	}
}
