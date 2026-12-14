package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import com.amethystmod.ending.EndingRuin;
import com.amethystmod.ending.EndingWorld;
import com.amethystmod.world.TempleDesign;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The temple's arena coming apart in the ending, on this client: the real blocks of the three wreck zones
 * ({@link EndingRuin#inZone}) leave their place in groups of up to 2×2×2 and fly as spinning chunks drawn with the
 * blocks' own models, or crumble to dust; floor slabs float up around the rising giant.
 *
 * <ul>
 * <li>{@link EndingWorld#RUIN_REAL} (the story): the server breaks the blocks; this client takes each group away a
 * moment before (never after) the server would, so the chunk flies from where the block stood, and draws the
 * debris. A cancelled scene puts back what only this client had taken.</li>
 * <li>{@link EndingWorld#RUIN_VISUAL} (a rehearsal): only this client takes the blocks away, and puts every one of
 * them back when the scene ends or the clock is wound back past it. The server's world is never changed.</li>
 * </ul>
 *
 * Every group's flight is a pure function of the scene time (no simulation), so seeking shows the right state.
 * Only blocks still exactly as the temple built them, without a block entity, take part (as on the server).
 */
final class FinaleRuin implements CutsceneEffect {
	/** Scene tick each stage starts on this client, and the share of its groups that fly (the rest crumble). */
	private static final float[] START = {0, EndingWorld.BREACH_TICK + 0.5f, 526, EndingWorld.FALL_TICK};
	private static final int[] FLYING = {0, 100, 70, 30};
	private static final float GRAVITY = 0.045f;
	private static final int MAX_LIFE = 110;
	private static final float SETTLE = 14;
	private static final float SHRINK = 9;
	/** Scene tick when the floating slabs fall back. */
	private static final float FLOAT_DROP = 689;

	/** One flying (or crumbling) piece of the arena: a few blocks moving as one. */
	private static final class Group {
		final int stage;
		final List<BlockPos> blocks = new ArrayList<>();
		final List<BlockState> states = new ArrayList<>();
		float tick = Float.MAX_VALUE;
		boolean flies;
		boolean floats;
		double cx, cy, cz, vx, vy, vz, gravity, spin;
		float ax, ay, az;
		/** Ticks after launch when it reaches the ground (MAX_LIFE if it never does). */
		float land;
		boolean taken;
		boolean dusted;

		Group(int stage) {
			this.stage = stage;
		}
	}

	private int session = Integer.MIN_VALUE;
	private String mode = EndingWorld.RUIN_NONE;
	private ClientWorld world;
	private final List<Group> groups = new ArrayList<>();
	/** Every block this client took away and has not put back, with what it was. */
	private final Map<BlockPos, BlockState> taken = new HashMap<>();
	private float lastTime = -1;

	// ---- the plan ----------------------------------------------------------------------------------------------

	private static int hash(int x, int y, int z) {
		int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return h & 0x7fffffff;
	}

	private static double rand(int seed, int salt) {
		return (hash(seed, salt, 977) % 10007) / 10007.0;
	}

	/** When this client takes a block of a stage away: the scene's choreography, but never after the server does. */
	private static float tickOf(int stage, int x, int y, int z) {
		float server = switch (stage) {
			case 1 -> EndingWorld.BREACH_TICK;
			case 2 -> EndingWorld.FLOOR_TICK;
			default -> EndingWorld.FALL_TICK;
		} + (EndingRuin.maxY(stage) - y) / (float) EndingRuin.LAYERS_PER_TICK;
		double r = Math.sqrt(x * x + z * z);
		int ry = y - TempleDesign.FLOOR_Y;
		float choreo;
		switch (stage) {
			case 1 -> {
				double angle = Math.toRadians(com.amethystmod.ending.EndingSite.AZIMUTH);
				double side = z * Math.cos(angle) - x * Math.sin(angle) - .4;
				choreo = START[1] + (float)(Math.hypot(side, ry - 9.5) * .54);
			}
			case 2 -> choreo = START[2] + (float) ((r - 6) * 0.52 + rand(x * 31 + z, 5) * 1.5);
			default -> {
				double yaw = Math.toRadians(com.amethystmod.ending.EndingSite.YAW);
				double across=x*Math.cos(yaw)+z*Math.sin(yaw), along=z*Math.cos(yaw)-x*Math.sin(yaw);
				double distance=Math.hypot(Math.hypot(along,(ry-35)*.91),Math.max(0,26-Math.abs(across)));
				double hit=across<0?321:408;
				double seed=rand(hash(x,y,z),7);
				if(ry<=TempleDesign.WALL_HEIGHT)choreo=(float)(578+seed*32);
				else if(distance<8)choreo=(float)(hit-4+distance*.4);
				else if(distance<12)choreo=(float)(hit+25+seed*103);
				else choreo=(float)(Math.min(564+distance*.87,540+Math.max(0,62-ry)*1.45)+seed*8);
			}
		}
		return Math.min(choreo, server);
	}

	// A rehearsal can start before all packets arrive. Plan each chunk when available.
	private long planned;
	private int nextScan;

	private void plan(ClientWorld world) {
		long fresh=0;
		for(int x=-3;x<=2;x++) for(int z=-3;z<=2;z++) {
			if(world.getChunkManager().isChunkLoaded(x,z)) fresh |= 1L << ((x+3)*6+z+3);
		}
		fresh &= ~planned;
		if (fresh==0)return;
		planned |= fresh;
		Map<Long, Group> cells = new HashMap<>();
		BlockPos.Mutable at = new BlockPos.Mutable();
		long started = System.nanoTime();
		for (int stage = 1; stage <= EndingRuin.STAGES; stage++) {
			for (int y = EndingRuin.maxY(stage); y >= EndingRuin.minY(stage); y--) {
				for (int x = -34; x <= 34; x++) {
					for (int z = -34; z <= 34; z++) {
						int bit=((x>>4)+3)*6+(z>>4)+3;
						if ((fresh & (1L<<bit))==0 || !EndingRuin.inZone(stage, x, y, z)) {
							continue;
						}
						BlockState design = TempleDesign.stateAt(x, y, z);
						if (design == null || design.isAir()) {
							continue;
						}
						// only what still stands as the temple built it (what players changed stays, as on the server)
						if (!world.getBlockState(at.set(x, y, z)).equals(design) || world.getBlockEntity(at) != null) {
							continue;
						}
						int cell = stage == 1 ? 1 : 2;
						long key = (BlockPos.asLong(Math.floorDiv(x, cell), Math.floorDiv(y, cell), Math.floorDiv(z, cell)) << 2) | stage;
						final int s = stage;
						Group g = cells.computeIfAbsent(key, k -> new Group(s));
						g.blocks.add(new BlockPos(x, y, z));
						g.states.add(design);
						g.tick = Math.min(g.tick, tickOf(stage, x, y, z));
					}
				}
			}
		}
		groups.addAll(cells.values());
		for (Group g : cells.values()) {
			launch(g);
		}
		groups.sort((a, b) -> Float.compare(a.tick, b.tick));
		AmethystMod.LOGGER.debug("Ending ruin: {} groups planned in {} ms", groups.size(), (System.nanoTime() - started) / 1_000_000);
	}

	/** Works out a group's flight from its place: speed, spin, where it lands. */
	private static void launch(Group g) {
		double sx = 0, sy = 0, sz = 0;
		for (BlockPos p : g.blocks) {
			sx += p.getX() + 0.5;
			sy += p.getY() + 0.5;
			sz += p.getZ() + 0.5;
		}
		int n = g.blocks.size();
		g.cx = sx / n;
		g.cy = sy / n;
		g.cz = sz / n;
		BlockPos first = g.blocks.get(0);
		int seed = hash(first.getX(), first.getY(), first.getZ());
		double r = Math.max(0.5, Math.sqrt(g.cx * g.cx + g.cz * g.cz));
		double ox = g.cx / r, oz = g.cz / r;
		g.flies = seed % 100 < FLYING[g.stage];
		g.gravity = GRAVITY;
		double ry = g.cy - TempleDesign.FLOOR_Y;
		switch (g.stage) {
			case 1 -> {
				// blown out of the wall towards the platform, the dome sector thrown higher
				double speed = 0.67 + 0.95 * rand(seed, 1);
				g.vx = ox * speed + (rand(seed, 2) - 0.5) * 1.15;
				g.vz = oz * speed + (rand(seed, 3) - 0.5) * 1.15;
				g.vy = -.22 + .96 * rand(seed, 4);
				g.spin = 6 + 14 * rand(seed, 5);
			}
			case 2 -> {
				// slabs of the floor torn up; some float slowly up around the giant
				g.floats = rand(seed, 6) < 0.45;
				g.vx = ox * 0.08 * rand(seed, 2);
				g.vz = oz * 0.08 * rand(seed, 3);
				g.vy = g.floats ? 0.0 : 0.22 + 0.28 * rand(seed, 4);
				g.gravity = g.floats ? 0 : 0.03;
				g.spin = 2 + 7 * rand(seed, 5);
			}
			default -> {
				// columns and dome: falling in, crumbling, scattering outwards a little
				double out = g.tick<530?.7:.25+rand(seed,7)*.4;
				g.vx = ox * out + (rand(seed, 2) - 0.5) * 0.12;
				g.vz = oz * out + (rand(seed, 3) - 0.5) * 0.12;
				g.vy = .21 + .35 * rand(seed, 4);
				g.spin = 3 + 9 * rand(seed, 5);
			}
		}
		Vector3f axis = new Vector3f((float) rand(seed, 11) - 0.5f, (float) rand(seed, 12) - 0.5f, (float) rand(seed, 13) - 0.5f);
		if (axis.lengthSquared() < 1e-4) {
			axis.set(1, 0, 0);
		}
		axis.normalize();
		g.ax = axis.x;
		g.ay = axis.y;
		g.az = axis.z;
		// the ground: the arena floor inside the island, nothing beyond it (it falls out of sight)
		double ground = Math.sqrt(g.cx * g.cx + g.cz * g.cz) < TempleDesign.ISLAND_RADIUS ? TempleDesign.FLOOR_Y + 1.5 : TempleDesign.FLOOR_Y - 60;
		g.land = MAX_LIFE;
		if (g.floats) {
			// held up until the giant has risen, then a short fall back onto the floor
			g.land = Math.min(MAX_LIFE, Math.max(10, FLOAT_DROP - g.tick) + 16);
		} else {
			// y(t) = cy + vy t - g t²/2 = ground, the later root
			double a = -g.gravity / 2, b = g.vy, c = g.cy - ground;
			if (a < 0) {
				double disc = b * b - 4 * a * c;
				if (disc >= 0) {
					double t = (-b - Math.sqrt(disc)) / (2 * a);
					if (t > 0) {
						g.land = (float) Math.min(MAX_LIFE, t);
					}
				}
			}
		}
	}

	// ---- the effect -------------------------------------------------------------------------------------------

	@Override
	public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientWorld w = client.world;
		if (w == null) {
			return;
		}
		if (session != e.scene.session()) {
			reset();
			session = e.scene.session();
			mode = e.scene.param(EndingWorld.RUIN, EndingWorld.RUIN_NONE);
			world = w;
			if (!mode.equals(EndingWorld.RUIN_NONE)) {
				plan(w);
			}
		}
		if (mode.equals(EndingWorld.RUIN_NONE) || w != world) {
			return;
		}
		float t = e.scene.time();
		if (t>=nextScan && planned!=(1L<<36)-1) {
			nextScan=(int)t+10;
			plan(w);
		}
		boolean forward = t >= lastTime && t - lastTime < 10;
		update(w, t, forward);
		lastTime = t;
		draw(client, w, e, matrices, buffers, t);
	}

	/** Takes away the groups whose time has come and (rehearsal, rewind) puts back those whose time has not. */
	private void update(ClientWorld w, float t, boolean forward) {
		BlockPos.Mutable at = new BlockPos.Mutable();
		for (Group g : groups) {
			boolean due = t >= g.tick;
			if (due && !g.taken) {
				g.taken = true;
				for (int i = 0; i < g.blocks.size(); i++) {
					BlockPos p = g.blocks.get(i);
					BlockState was = w.getBlockState(p);
					if (was.equals(g.states.get(i)) && w.getBlockEntity(p) == null) {
						w.setBlockState(p, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
						taken.put(p, was);
					}
				}
				if (forward && !g.dusted) {
					dust(w, g);
				}
				g.dusted = true;
			} else if (!due && g.taken && (mode.equals(EndingWorld.RUIN_VISUAL) || !forward)) {
				g.taken = false;
				g.dusted = false;
				for (BlockPos p : g.blocks) {
					putBack(w, at.set(p));
				}
			}
		}
	}

	private void putBack(ClientWorld w, BlockPos pos) {
		BlockState was = taken.remove(pos.toImmutable());
		if (was != null && w.getBlockState(pos).isAir()) {
			w.setBlockState(pos, was, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
		}
	}

	/** A puff of the blocks' own particles where a group leaves (more for the ones that only crumble). */
	private static void dust(ClientWorld w, Group g) {
		int n = g.flies ? 2 : 5;
		for (int i = 0; i < n && i < g.blocks.size() * 2; i++) {
			BlockPos p = g.blocks.get(i % g.blocks.size());
			double h = hash(p.getX(), p.getY() + i, p.getZ());
			double dx = (h % 97) / 97.0 - 0.5, dz = (h % 89) / 89.0 - 0.5;
			w.addParticle(new BlockStateParticleEffect(ParticleTypes.BLOCK, g.states.get(i % g.states.size())),
					p.getX() + 0.5 + dx, p.getY() + 0.5, p.getZ() + 0.5 + dz, dx * 0.4, 0.1, dz * 0.4);
		}
		if (!g.flies && g.stage != 2 && (hash(g.blocks.get(0).getX(), 3, g.blocks.get(0).getZ()) & 3) == 0) {
			w.addParticle(ParticleTypes.LARGE_SMOKE, g.cx, g.cy, g.cz, 0, 0.02, 0);
		}
	}

	private void draw(MinecraftClient client, ClientWorld w, EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers, float t) {
		Vec3d cam = e.scene.cameraPos();
		BlockRenderManager blocks = client.getBlockRenderManager();
		matrices.push();
		// back from the event's frame to world axes around the camera
		matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(e.yaw));
		matrices.translate(cam.x - e.pos.x, cam.y - e.pos.y, cam.z - e.pos.z);
		BlockPos.Mutable at = new BlockPos.Mutable();
		Quaternionf spin = new Quaternionf();
		for (Group g : groups) {
			if (!g.flies) {
				continue;
			}
			float age = t - g.tick;
			if (age < 0) {
				break; // sorted by launch time
			}
			if (age > g.land + SETTLE + SHRINK) {
				continue;
			}
			double x, y, z;
			float turn;
			if (g.floats) {
				// lifted slowly, circling the giant, dropped when the giant has risen
				double up = smooth(age / 60.0) * (5 + 9 * rand(hash((int) g.cx, 1, (int) g.cz), 21));
				double drop = Math.max(0, t - FLOAT_DROP);
				double orbit = Math.toRadians(age * (0.35 + 0.4 * rand((int) (g.cx * 7), 22)));
				double cos = Math.cos(orbit), sin = Math.sin(orbit);
				x = g.cx * cos - g.cz * sin;
				z = g.cx * sin + g.cz * cos;
				y = g.cy + up + 0.4 * Math.sin(age * 0.07 + g.cx) - GRAVITY / 2 * drop * drop;
				turn = (float) (g.spin * Math.min(age, g.land) * 0.4);
				if (drop > 0) {
					y = Math.max(y, TempleDesign.FLOOR_Y + 1.5);
				}
			} else {
				float flight = Math.min(age, g.land);
				x = g.cx + g.vx * flight;
				z = g.cz + g.vz * flight;
				y = g.cy + g.vy * flight - g.gravity / 2 * flight * flight;
				turn = (float) (g.spin * (flight + 0.15 * Math.max(0, age - g.land)));
			}
			float scale = 1 - (float) smooth((age - g.land - SETTLE) / SHRINK);
			if (g.stage == 1) {
				double size = .19 + .56 * rand(hash((int)Math.floor(g.cx), (int)g.cy, (int)Math.floor(g.cz)), 9);
				scale *= (float)(1 - (1 - size) * smooth(age / 3));
			}
			if (scale <= 0.02f) {
				continue;
			}
			int light = WorldRenderer.getLightmapCoordinates(w, at.set(x, y + 0.5, z));
			light = LightmapTextureManager.pack(Math.max(LightmapTextureManager.getBlockLightCoordinates(light), 6),
					LightmapTextureManager.getSkyLightCoordinates(light));
			spin.setAngleAxis((float) Math.toRadians(turn), g.ax, g.ay, g.az);
			matrices.push();
			matrices.translate(x - cam.x, y - cam.y, z - cam.z);
			matrices.multiply(spin);
			matrices.scale(scale, scale, scale);
			for (int i = 0; i < g.blocks.size(); i++) {
				BlockPos p = g.blocks.get(i);
				matrices.push();
				matrices.translate(p.getX() - g.cx, p.getY() - g.cy, p.getZ() - g.cz);
				blocks.renderBlockAsEntity(g.states.get(i), matrices, buffers, light, OverlayTexture.DEFAULT_UV);
				matrices.pop();
			}
			matrices.pop();
		}
		matrices.pop();
	}

	private static double smooth(double t) {
		t = MathHelper.clamp(t, 0, 1);
		return t * t * (3 - 2 * t);
	}

	/**
	 * The scene ended: a rehearsal puts every block back; the story keeps the server's wreck, except that a
	 * cancelled ending puts back what only this client had taken (the server restores the rest).
	 */
	@Override
	public void end(SceneView scene) {
		if (scene.session() != session) {
			return;
		}
		ClientWorld w = MinecraftClient.getInstance().world;
		boolean restore = mode.equals(EndingWorld.RUIN_VISUAL) || !CutscenePlayer.lastCompleted();
		if (restore && w != null && w == world) {
			for (Map.Entry<BlockPos, BlockState> entry : new ArrayList<>(taken.entrySet())) {
				if (w.getBlockState(entry.getKey()).isAir()) {
					w.setBlockState(entry.getKey(), entry.getValue(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
				}
			}
		}
		reset();
	}

	private void reset() {
		planned=0;
		nextScan=10;
		groups.clear();
		taken.clear();
		session = Integer.MIN_VALUE;
		mode = EndingWorld.RUIN_NONE;
		world = null;
		lastTime = -1;
	}
}
