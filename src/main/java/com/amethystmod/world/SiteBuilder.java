package com.amethystmod.world;

import com.amethystmod.AmethystMod;
import com.amethystmod.item.LoreItem;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.block.TallPlantBlock;
import net.minecraft.block.VineBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.LecternBlockEntity;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.WrittenBookContentComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.RawFilteredPair;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Places a multi-piece {@link WorldSites.Site} across ticks without stalling the server:
 * <ul>
 *   <li>Uses an organic signed distance field (SDF) to each building's real silhouette (never square boxes).</li>
 *   <li>Expands wide, gentle sandy/grassy coastal peninsulas when pieces touch water or ocean.</li>
 *   <li>Places solid structure-material foundations strictly under masonry (zero stilts, zero levitation).</li>
 *   <li>Runs a final native overgrowth pass: biome-matched grass, ferns, wildflowers, moss patches,
 *       custom bushes, weathered ruin trees, and ancient broken paths linking complex buildings.</li>
 * </ul>
 */
public final class SiteBuilder {
	private static final int BLEND_COLS_PER_TICK = 320;
	private static final int BLOCKS_PER_TICK = 4500;
	private static final int DECOR_COLS_PER_TICK = 500;

	private final ServerWorld world;
	private final WorldSites.Site site;
	private final List<Blueprint.SitePiece> pieces;

	private int pieceIndex;
	private PieceJob active;
	private DecorJob decor;

	public SiteBuilder(ServerWorld world, WorldSites.Site site, List<Blueprint.SitePiece> pieces) {
		this.world = world;
		this.site = site;
		this.pieces = pieces;
	}

	/** @return true when all pieces and final overgrowth decoration have finished. */
	public boolean tick() {
		if (decor != null) {
			if (decor.tick()) {
				decor = null;
				site.built = true;
				WorldSites.State.get(world).markDirty();
				AmethystMod.LOGGER.info("Built {} ({} pieces + overgrowth) at {}, {}, {}",
						site.kind.id(), pieces.size(), site.x, site.y, site.z);
				return true;
			}
			return false;
		}
		if (active == null) {
			if (pieceIndex >= pieces.size()) {
				decor = new DecorJob();
				return false;
			}
			Blueprint.SitePiece piece = pieces.get(pieceIndex);
			active = new PieceJob(piece, pieceIndex == 0);
		}
		if (active.tick()) {
			active = null;
			pieceIndex++;
			if (pieceIndex >= pieces.size()) {
				decor = new DecorJob();
			}
		}
		return false;
	}

	// ---- per-piece phased job: organic SDF terrain blend -> block placement -> chests & markers ----

	private final class PieceJob {
		private final Blueprint.SitePiece piece;
		private final Blueprint bp;
		private final boolean isAnchor;
		private final int cx;
		private final int cz;
		private final int[] fullBounds;
		private final int[] surfBounds;

		private int blendRadius;
		private boolean overWater;
		private int baseY;
		private BlockPos origin;
		private int chunkMinX, chunkMaxX, chunkMinZ, chunkMaxZ;
		private final List<int[]> blendColumns = new ArrayList<>();
		private final Set<Long> footprintCols = new HashSet<>();
		private int sdfX0, sdfZ0, sdfW, sdfH;
		private float[] sdfDist;
		private List<Map.Entry<BlockPos, BlockState>> blockOrder;
		private int stage; // 0 = init, 1 = terrain blend, 2 = place blocks, 3 = finish
		private int cursor;
		private BlockState biomeTopSoil = Blocks.GRASS_BLOCK.getDefaultState();
		private BlockState biomeSubSoil = Blocks.DIRT.getDefaultState();

		PieceJob(Blueprint.SitePiece piece, boolean isAnchor) {
			this.piece = piece;
			this.bp = piece.blueprint();
			this.isAnchor = isAnchor;
			this.cx = site.x + piece.dx();
			this.cz = site.z + piece.dz();
			this.fullBounds = bp.bounds(false);
			this.surfBounds = bp.bounds(true);
			int span = Math.max(surfBounds[3] - surfBounds[0], surfBounds[5] - surfBounds[2]);
			this.blendRadius = bp.blendMode == Blueprint.BlendMode.SUBTERRANEAN ? 0
					: bp.blendMode == Blueprint.BlendMode.CRATER ? 12
					: Math.max(8, Math.min(12, span / 4));
		}

		boolean tick() {
			switch (stage) {
				case 0 -> {
					init();
					stage = 1;
					cursor = 0;
				}
				case 1 -> {
					int end = Math.min(blendColumns.size(), cursor + BLEND_COLS_PER_TICK);
					BlockPos.Mutable m = new BlockPos.Mutable();
					for (; cursor < end; cursor++) {
						int[] col = blendColumns.get(cursor);
						applyBlendColumn(col[0], col[1], m);
					}
					if (cursor >= blendColumns.size()) {
						stage = 2;
						cursor = 0;
					}
				}
				case 2 -> {
					int end = Math.min(blockOrder.size(), cursor + BLOCKS_PER_TICK);
					BlockPos.Mutable m = new BlockPos.Mutable();
					for (; cursor < end; cursor++) {
						Map.Entry<BlockPos, BlockState> e = blockOrder.get(cursor);
						BlockPos p = e.getKey();
						m.set(origin.getX() + p.getX(), origin.getY() + p.getY(), origin.getZ() + p.getZ());
						if (m.getY() <= world.getBottomY() + 1) {
							continue;
						}
						world.setBlockState(m, e.getValue(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
					}
					if (cursor >= blockOrder.size()) {
						stage = 3;
					}
				}
				default -> {
					finish();
					return true;
				}
			}
			return false;
		}

		private void init() {
			// Pre-force generously enough for water peninsula expansion (up to +22 blocks)
			int maxPad = bp.clearPad + Math.max(blendRadius, 22) + 3;
			int minX = cx + Math.min(fullBounds[0], surfBounds[0] - maxPad);
			int maxX = cx + Math.max(fullBounds[3], surfBounds[3] + maxPad);
			int minZ = cz + Math.min(fullBounds[2], surfBounds[2] - maxPad);
			int maxZ = cz + Math.max(fullBounds[5], surfBounds[5] + maxPad);
			chunkMinX = minX >> 4;
			chunkMaxX = maxX >> 4;
			chunkMinZ = minZ >> 4;
			chunkMaxZ = maxZ >> 4;
			forceChunks(true);

			// Detect if this piece sits over water OR into a steep hillside -> expand wide smooth blend radius!
			overWater = detectWaterNearFootprint();
			if (overWater && bp.blendMode != Blueprint.BlendMode.SUBTERRANEAN) {
				blendRadius = Math.max(blendRadius, 19);
			}

			baseY = computeBaseY();
			if (bp.blendMode != Blueprint.BlendMode.SUBTERRANEAN) {
				int hillAbove = detectHillAbove(baseY);
				if (hillAbove > 5) {
					blendRadius = Math.min(22, Math.max(blendRadius, blendRadius + hillAbove));
				}
			}
			if (isAnchor) {
				site.y = baseY;
			}
			origin = new BlockPos(cx, baseY, cz);
			detectLocalSoil();

			for (Map.Entry<BlockPos, BlockState> e : bp.blocks.entrySet()) {
				if (e.getKey().getY() >= -2 && !e.getValue().isAir()) {
					footprintCols.add(colKey(e.getKey().getX(), e.getKey().getZ()));
				}
			}

			if (bp.blendMode == Blueprint.BlendMode.LEVEL) {
				int pad = bp.clearPad + blendRadius + 3;
				sdfX0 = surfBounds[0] - pad;
				sdfZ0 = surfBounds[2] - pad;
				int rx1 = surfBounds[3] + pad;
				int rz1 = surfBounds[5] + pad;
				sdfW = rx1 - sdfX0 + 1;
				sdfH = rz1 - sdfZ0 + 1;
				buildOrganicSdf();

				for (int lx = sdfX0; lx <= rx1; lx++) {
					for (int lz = sdfZ0; lz <= rz1; lz++) {
						float d = sdfDist[(lx - sdfX0) * sdfH + (lz - sdfZ0)];
						if (d <= bp.clearPad + blendRadius + 2.5f) {
							blendColumns.add(new int[]{lx, lz});
						}
					}
				}
			} else if (bp.blendMode == Blueprint.BlendMode.CRATER) {
				int r = 16 + blendRadius + 3;
				for (int lx = -r; lx <= r; lx++) {
					for (int lz = -r; lz <= r; lz++) {
						if (lx * lx + lz * lz <= r * r) {
							blendColumns.add(new int[]{lx, lz});
						}
					}
				}
			}

			blockOrder = new ArrayList<>(bp.blocks.entrySet());
			blockOrder.sort(Comparator.comparingInt(e -> e.getKey().getY()));
		}

		/** 2-pass Chamfer distance transform to the actual occupied building silhouette (organic, non-rectangular!). */
		private void buildOrganicSdf() {
			final float INF = 1e6f;
			sdfDist = new float[sdfW * sdfH];
			Arrays.fill(sdfDist, INF);
			for (long key : footprintCols) {
				int lx = (int) (key >> 32);
				int lz = (int) key;
				int ix = lx - sdfX0;
				int iz = lz - sdfZ0;
				if (ix >= 0 && ix < sdfW && iz >= 0 && iz < sdfH) {
					sdfDist[ix * sdfH + iz] = 0f;
				}
			}
			// Forward pass
			for (int ix = 0; ix < sdfW; ix++) {
				for (int iz = 0; iz < sdfH; iz++) {
					int idx = ix * sdfH + iz;
					float v = sdfDist[idx];
					if (ix > 0) {
						v = Math.min(v, sdfDist[(ix - 1) * sdfH + iz] + 1.0f);
						if (iz > 0) v = Math.min(v, sdfDist[(ix - 1) * sdfH + (iz - 1)] + 1.414f);
						if (iz + 1 < sdfH) v = Math.min(v, sdfDist[(ix - 1) * sdfH + (iz + 1)] + 1.414f);
					}
					if (iz > 0) {
						v = Math.min(v, sdfDist[ix * sdfH + (iz - 1)] + 1.0f);
					}
					sdfDist[idx] = v;
				}
			}
			// Backward pass
			for (int ix = sdfW - 1; ix >= 0; ix--) {
				for (int iz = sdfH - 1; iz >= 0; iz--) {
					int idx = ix * sdfH + iz;
					float v = sdfDist[idx];
					if (ix + 1 < sdfW) {
						v = Math.min(v, sdfDist[(ix + 1) * sdfH + iz] + 1.0f);
						if (iz > 0) v = Math.min(v, sdfDist[(ix + 1) * sdfH + (iz - 1)] + 1.414f);
						if (iz + 1 < sdfH) v = Math.min(v, sdfDist[(ix + 1) * sdfH + (iz + 1)] + 1.414f);
					}
					if (iz + 1 < sdfH) {
						v = Math.min(v, sdfDist[ix * sdfH + (iz + 1)] + 1.0f);
					}
					sdfDist[idx] = v;
				}
			}
		}

		private boolean detectWaterNearFootprint() {
			int sea = world.getSeaLevel();
			int x0 = cx + surfBounds[0] - 6, x1 = cx + surfBounds[3] + 6, xm = (x0 + x1) / 2;
			int z0 = cz + surfBounds[2] - 6, z1 = cz + surfBounds[5] + 6, zm = (z0 + z1) / 2;
			int[][] pts = {{xm, zm}, {x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}, {xm, z0}, {xm, z1}, {x0, zm}, {x1, zm}};
			int wet = 0;
			for (int[] p : pts) {
				if (solidGroundY(world, p[0], p[1]) < sea) {
					wet++;
				}
			}
			return wet >= 2;
		}

		private int detectHillAbove(int refY) {
			int x0 = cx + surfBounds[0] - 8, x1 = cx + surfBounds[3] + 8, xm = (x0 + x1) / 2;
			int z0 = cz + surfBounds[2] - 8, z1 = cz + surfBounds[5] + 8, zm = (z0 + z1) / 2;
			int[][] pts = {{x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}, {xm, z0}, {xm, z1}, {x0, zm}, {x1, zm}};
			int maxAbove = 0;
			for (int[] p : pts) {
				maxAbove = Math.max(maxAbove, solidGroundY(world, p[0], p[1]) - refY);
			}
			return maxAbove;
		}

		/** Median solid ground height around the structure, clamped safely above sea level and near anchor Y. */
		private int computeBaseY() {
			if (!piece.snapToTerrain() && !isAnchor) {
				return site.y;
			}
			int[] samples = new int[9];
			int n = 0;
			if (bp.blendMode == Blueprint.BlendMode.CRATER) {
				samples[n++] = solidGroundY(world, cx, cz);
				for (int i = 0; i < 8; i++) {
					double a = i * Math.PI / 4.0;
					samples[n++] = solidGroundY(world, cx + (int) Math.round(Math.cos(a) * 16), cz + (int) Math.round(Math.sin(a) * 16));
				}
			} else {
				int x0 = cx + surfBounds[0], x1 = cx + surfBounds[3], xm = (x0 + x1) / 2;
				int z0 = cz + surfBounds[2], z1 = cz + surfBounds[5], zm = (z0 + z1) / 2;
				int[][] pts = {{xm, zm}, {x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}, {xm, z0}, {xm, z1}, {x0, zm}, {x1, zm}};
				for (int[] p : pts) {
					samples[n++] = solidGroundY(world, p[0], p[1]);
				}
			}
			Arrays.sort(samples, 0, n);
			int median = samples[n / 2] + 1;
			int seaMin = world.getSeaLevel() + 2;
			int y = Math.max(seaMin, Math.min(148, median));
			if (bp.blendMode == Blueprint.BlendMode.CRATER) {
				// Keep the underground eastern Prismarine Bunker (Floor 1 roof at dy=-18) buried without carving a mountain pit!
				int eastMin = Math.min(solidGroundY(world, cx + 26, cz),
						Math.min(solidGroundY(world, cx + 46, cz), solidGroundY(world, cx + 38, cz - 14)));
				int safeCap = Math.max(seaMin, eastMin + 14);
				y = Math.min(y, Math.max(y - 8, safeCap));
			}
			if (!isAnchor) {
				y = Math.max(site.y - 11, Math.min(site.y + 11, y));
				y = Math.max(seaMin, y);
			}
			return y;
		}

		/** Sample surrounding undisturbed dry terrain so blended slopes match the biome's natural soil. */
		private void detectLocalSoil() {
			int sx = cx + surfBounds[3] + blendRadius + 3;
			int sz = cz + (surfBounds[2] + surfBounds[5]) / 2;
			int[][] probes = {
					{sx, sz},
					{cx + surfBounds[0] - blendRadius - 3, sz},
					{cx, cz + surfBounds[5] + blendRadius + 3},
					{cx, cz + surfBounds[2] - blendRadius - 3},
					{site.x + 24, site.z}, {site.x - 24, site.z}, {site.x, site.z + 24}, {site.x, site.z - 24}
			};
			for (int[] p : probes) {
				int gy = solidGroundY(world, p[0], p[1]);
				if (gy < world.getSeaLevel()) {
					continue;
				}
				BlockState top = world.getBlockState(new BlockPos(p[0], gy, p[1]));
				if (top.isOf(Blocks.SAND)) {
					biomeTopSoil = Blocks.SAND.getDefaultState();
					biomeSubSoil = Blocks.SANDSTONE.getDefaultState();
					return;
				}
				if (top.isOf(Blocks.RED_SAND)) {
					biomeTopSoil = Blocks.RED_SAND.getDefaultState();
					biomeSubSoil = Blocks.TERRACOTTA.getDefaultState();
					return;
				}
				if (top.isOf(Blocks.SNOW_BLOCK) || top.isOf(Blocks.POWDER_SNOW)
						|| world.getBlockState(new BlockPos(p[0], gy + 1, p[1])).isOf(Blocks.SNOW)) {
					biomeTopSoil = Blocks.SNOW_BLOCK.getDefaultState();
					biomeSubSoil = Blocks.DIRT.getDefaultState();
					return;
				}
				if (top.isOf(Blocks.PODZOL)) {
					biomeTopSoil = Blocks.PODZOL.getDefaultState();
					biomeSubSoil = Blocks.DIRT.getDefaultState();
					return;
				}
				if (top.isOf(Blocks.MYCELIUM)) {
					biomeTopSoil = Blocks.MYCELIUM.getDefaultState();
					biomeSubSoil = Blocks.DIRT.getDefaultState();
					return;
				}
				if (top.isIn(BlockTags.TERRACOTTA)) {
					biomeTopSoil = top;
					biomeSubSoil = Blocks.TERRACOTTA.getDefaultState();
					return;
				}
				if (top.isOf(Blocks.GRASS_BLOCK) || top.isOf(Blocks.DIRT)) {
					biomeTopSoil = Blocks.GRASS_BLOCK.getDefaultState();
					biomeSubSoil = Blocks.DIRT.getDefaultState();
					return;
				}
			}
			biomeTopSoil = Blocks.GRASS_BLOCK.getDefaultState();
			biomeSubSoil = Blocks.DIRT.getDefaultState();
		}

		private void applyBlendColumn(int lx, int lz, BlockPos.Mutable m) {
			int wx = cx + lx;
			int wz = cz + lz;
			int groundY = solidGroundY(world, wx, wz);
			int surfY = world.getTopY(Heightmap.Type.WORLD_SURFACE_WG, wx, wz) - 1;
			boolean isWetCol = groundY < world.getSeaLevel();
			double jitter = smoothHash(wx, wz) * (isWetCol ? 2.6 : 1.7);

			if (bp.blendMode == Blueprint.BlendMode.CRATER) {
				double dist = Math.hypot(lx, lz);
				double rimR = 16.0;
				double effOuter = rimR + blendRadius + jitter;
				if (dist > effOuter) {
					return;
				}
				if (dist <= rimR) {
					int rimTarget = baseY - 1;
					if (dist >= 12.0 && groundY < rimTarget) {
						for (int y = groundY; y <= rimTarget; y++) {
							BlockState fill = y == rimTarget ? biomeTopSoil
									: (y >= rimTarget - 3 ? bp.foundationBlock : Blocks.STONE.getDefaultState());
							world.setBlockState(m.set(wx, y, wz), fill, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
						}
					}
					int clearTop = Math.max(surfY, baseY + 12) + 2;
					for (int y = baseY; y <= clearTop; y++) {
						BlockState s = world.getBlockState(m.set(wx, y, wz));
						if (!s.isAir()) {
							world.setBlockState(m, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
						}
					}
				} else {
					double u = (dist - rimR) / Math.max(1.0, effOuter - rimR);
					double t = 1.0 - smoothstep(u);
					int targetY = (int) Math.round(groundY + (baseY - 1 - groundY) * t);
					blendColumnHeight(wx, wz, groundY, surfY, targetY, false, dist < rimR + 2.5, isWetCol, m);
				}
				return;
			}

			// Organic SDF distance to actual building silhouette!
			float sdf = sdfDist[(lx - sdfX0) * sdfH + (lz - sdfZ0)];
			double dist = Math.max(0.0, sdf - bp.clearPad);
			// Extra organic apron around water peninsulas so buildings sit on wide natural promontories!
			double effR = blendRadius + jitter;
			if (dist > effR) {
				return;
			}
			boolean insideApron = (sdf <= bp.clearPad + 0.5f);
			boolean underStructure = footprintCols.contains(colKey(lx, lz));
			int targetY;
			if (insideApron) {
				targetY = baseY - 1;
			} else if (isWetCol) {
				// Gentle curved coastal promontory: flat grassy shoulder -> sandy beach -> gradual submerged shelf!
				double u = Math.max(0.0, Math.min(1.0, dist / Math.max(1.0, effR)));
				// Shoulder stays above sea level out to u ~ 0.42, then tapers organically into the seabed
				double shelf = u < 0.35 ? 1.0 - smoothstep(u / 0.35) * 0.12 : 0.88 * (1.0 - smoothstep((u - 0.35) / 0.65));
				targetY = (int) Math.round(groundY + (baseY - 1 - groundY) * shelf);
			} else {
				double u = Math.max(0.0, Math.min(1.0, dist / Math.max(1.0, effR)));
				double t = 1.0 - smoothstep(u);
				targetY = (int) Math.round(groundY + (baseY - 1 - groundY) * t);
			}
			boolean clearAbove = insideApron || (dist <= 2.2 && !isWetCol);
			blendColumnHeight(wx, wz, groundY, surfY, targetY, underStructure, clearAbove, isWetCol, m);
		}

		private void blendColumnHeight(int wx, int wz, int groundY, int surfY, int targetY,
									   boolean underStructure, boolean clearAbove, boolean isWetCol, BlockPos.Mutable m) {
			int maxStructTop = baseY + Math.max(8, surfBounds[4]) + 3;
			int sea = world.getSeaLevel();

			if (targetY > groundY) {
				for (int y = Math.max(world.getBottomY() + 2, groundY); y <= targetY; y++) {
					BlockState fill;
					if (underStructure) {
						fill = (y >= targetY - 2) ? bp.foundationBlock
								: (y >= targetY - 5 ? biomeSubSoil : Blocks.STONE.getDefaultState());
					} else if (y == targetY) {
						if (y <= sea) {
							fill = ((wx + wz) & 3) == 0 ? Blocks.GRAVEL.getDefaultState() : Blocks.SAND.getDefaultState();
						} else if (isWetCol && y == sea + 1 && biomeTopSoil.isOf(Blocks.GRASS_BLOCK)) {
							fill = Blocks.SAND.getDefaultState();
						} else {
							fill = biomeTopSoil;
						}
					} else if (y >= targetY - 3) {
						fill = (y <= sea && biomeSubSoil.isOf(Blocks.DIRT)) ? Blocks.SANDSTONE.getDefaultState() : biomeSubSoil;
					} else {
						fill = Blocks.STONE.getDefaultState();
					}
					world.setBlockState(m.set(wx, y, wz), fill, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
				}
			} else if (targetY < groundY) {
				int clearTop = Math.max(surfY, maxStructTop);
				for (int y = targetY + 1; y <= clearTop; y++) {
					BlockState s = world.getBlockState(m.set(wx, y, wz));
					if (!s.isAir()) {
						world.setBlockState(m, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
					}
				}
				BlockState cap = underStructure ? bp.foundationBlock : biomeTopSoil;
				world.setBlockState(m.set(wx, targetY, wz), cap, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
				if (!underStructure && targetY - 1 > world.getBottomY() + 2) {
					world.setBlockState(m.set(wx, targetY - 1, wz), biomeSubSoil, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
				}
			} else if (underStructure) {
				world.setBlockState(m.set(wx, targetY, wz), bp.foundationBlock, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			}

			if (clearAbove) {
				int clearTop = Math.max(surfY, maxStructTop);
				for (int y = targetY + 1; y <= clearTop; y++) {
					BlockState s = world.getBlockState(m.set(wx, y, wz));
					if (!s.isAir()) {
						world.setBlockState(m, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
					}
				}
			} else if (targetY > groundY) {
				int clearTop = Math.max(surfY, targetY + 6);
				for (int y = Math.max(targetY + 1, sea); y <= clearTop; y++) {
					BlockState s = world.getBlockState(m.set(wx, y, wz));
					if (!s.isAir() && (!s.getFluidState().isEmpty() || s.isIn(BlockTags.LOGS) || s.isIn(BlockTags.LEAVES) || s.isReplaceable())) {
						world.setBlockState(m, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
					}
				}
			}
		}

		private void finish() {
			for (Blueprint.Chest chest : bp.chests) {
				BlockPos pos = origin.add(chest.pos());
				BlockEntity be = world.getBlockEntity(pos);
				if (!(be instanceof ChestBlockEntity box)) {
					continue;
				}
				int slot = 0;
				for (String extra : chest.extras()) {
					ItemStack stack = extra(extra);
					if (!stack.isEmpty()) {
						box.setStack(slot, stack);
						slot += 9 + world.random.nextInt(3);
					}
				}
				box.setLootTable(RegistryKey.of(RegistryKeys.LOOT_TABLE, Identifier.of(AmethystMod.MOD_ID, "chests/" + chest.lootTable())),
						world.random.nextLong());
			}
			for (Blueprint.Marker marker : bp.markers) {
				BlockPos pos = origin.add(marker.pos());
				String kind = marker.kind();
				if (kind.equals("note")) {
					if (world.getBlockEntity(pos) instanceof LecternBlockEntity lectern) {
						lectern.setBook(note(world));
						BlockState cur = world.getBlockState(pos);
						if (cur.isOf(Blocks.LECTERN)) {
							world.setBlockState(pos, cur.with(net.minecraft.block.LecternBlock.HAS_BOOK, true), Block.NOTIFY_LISTENERS);
						}
					}
				} else if (kind.equals("ricardo")) {
					com.amethystmod.entity.RicardoEntity.spawnAt(world, pos);
				} else if (kind.startsWith("guard:")) {
					EntityType<?> type = Registries.ENTITY_TYPE.get(Identifier.of(kind.substring(6)));
					Entity entity = type.create(world);
					if (entity instanceof MobEntity mob) {
						mob.refreshPositionAndAngles(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, world.random.nextFloat() * 360, 0);
						mob.initialize(world, world.getLocalDifficulty(pos), SpawnReason.STRUCTURE, null);
						mob.setPersistent();
						world.spawnEntity(mob);
					}
				}
			}
			forceChunks(false);
		}

		private void forceChunks(boolean force) {
			for (int x = chunkMinX; x <= chunkMaxX; x++) {
				for (int z = chunkMinZ; z <= chunkMaxZ; z++) {
					world.setChunkForced(x, z, force);
					if (force) {
						world.getChunk(x, z);
					}
				}
			}
		}
	}

	// ---- final native overgrowth, bushes, weathered trees & broken connecting paths ----------------

	private final class DecorJob {
		private final boolean isRuin = site.kind != WorldSites.Kind.HOUSE;
		private final int radius;
		private final int chunkMinX, chunkMaxX, chunkMinZ, chunkMaxZ;
		private final List<int[]> columns = new ArrayList<>();
		private final List<int[]> bushCandidates = new ArrayList<>();
		private final List<int[]> treeCandidates = new ArrayList<>();
		private int stage; // 0 = init + broken paths, 1 = foliage/moss scatter, 2 = bushes & trees + release chunks
		private int cursor;

		DecorJob() {
			int r = 20;
			for (Blueprint.SitePiece p : pieces) {
				int[] sb = p.blueprint().bounds(true);
				int dist = Math.max(Math.abs(p.dx() + sb[0]), Math.abs(p.dx() + sb[3]));
				int distZ = Math.max(Math.abs(p.dz() + sb[2]), Math.abs(p.dz() + sb[5]));
				r = Math.max(r, Math.max(dist, distZ) + 14);
			}
			this.radius = Math.min(82, r);
			this.chunkMinX = (site.x - radius) >> 4;
			this.chunkMaxX = (site.x + radius) >> 4;
			this.chunkMinZ = (site.z - radius) >> 4;
			this.chunkMaxZ = (site.z + radius) >> 4;
		}

		boolean tick() {
			switch (stage) {
				case 0 -> {
					forceChunks(true);
					if (pieces.size() > 1 && isRuin) {
						layBrokenConnectingPaths();
					}
					for (int dx = -radius; dx <= radius; dx++) {
						for (int dz = -radius; dz <= radius; dz++) {
							if (dx * dx + dz * dz <= radius * radius) {
								columns.add(new int[]{site.x + dx, site.z + dz});
							}
						}
					}
					stage = 1;
					cursor = 0;
				}
				case 1 -> {
					int end = Math.min(columns.size(), cursor + DECOR_COLS_PER_TICK);
					BlockPos.Mutable m = new BlockPos.Mutable();
					for (; cursor < end; cursor++) {
						int[] c = columns.get(cursor);
						decorateColumn(c[0], c[1], m);
					}
					if (cursor >= columns.size()) {
						stage = 2;
					}
				}
				default -> {
					placeBushesAndTrees();
					forceChunks(false);
					return true;
				}
			}
			return false;
		}

		/** Subtle half-overgrown weathered paths connecting anchor plaza/pit to each ruin building. */
		private void layBrokenConnectingPaths() {
			BlockPos.Mutable m = new BlockPos.Mutable();
			int sea = world.getSeaLevel();
			double startR = site.kind == WorldSites.Kind.CRATER ? 17.5 : 10.5;
			for (int i = 1; i < pieces.size(); i++) {
				Blueprint.SitePiece p = pieces.get(i);
				double len = Math.hypot(p.dx(), p.dz());
				if (len <= startR + 4) {
					continue;
				}
				double ux = p.dx() / len;
				double uz = p.dz() / len;
				double px = -uz;
				double pz = ux;
				int steps = (int) Math.ceil(len);
				for (int s = (int) startR; s <= steps - 4; s++) {
					double frac = (s - startR) / Math.max(1.0, len - startR);
					double sway = Math.sin(frac * Math.PI * 2.0 + i * 1.7) * 2.3;
					int cx = site.x + (int) Math.round(ux * s + px * sway);
					int cz = site.z + (int) Math.round(uz * s + pz * sway);
					for (int ox = -1; ox <= 1; ox++) {
						for (int oz = -1; oz <= 1; oz++) {
							int wx = cx + ox;
							int wz = cz + oz;
							int h = posHash(wx, wz, 91);
							// Weathered broken path: ~58% coverage on center, ~30% on edges so grass reclaims it!
							boolean center = (ox == 0 && oz == 0);
							if ((h % 100) >= (center ? 58 : 30)) {
								continue;
							}
							int gy = liveGroundY(world, wx, wz);
							if (gy < sea + 1) {
								continue;
							}
							BlockState top = world.getBlockState(m.set(wx, gy, wz));
							BlockState above = world.getBlockState(m.set(wx, gy + 1, wz));
							if (!above.isAir() && !above.isReplaceable()) {
								continue;
							}
							if (top.isOf(Blocks.GRASS_BLOCK) || top.isOf(Blocks.DIRT) || top.isOf(Blocks.PODZOL) || top.isOf(Blocks.SAND)) {
								int roll = (h >>> 8) % 100;
								BlockState pathState;
								if (top.isOf(Blocks.SAND)) {
									pathState = roll < 50 ? Blocks.SANDSTONE.getDefaultState() : Blocks.GRAVEL.getDefaultState();
								} else if (roll < 36) {
									pathState = Blocks.DIRT_PATH.getDefaultState();
								} else if (roll < 62) {
									pathState = Blocks.COARSE_DIRT.getDefaultState();
								} else if (roll < 78) {
									pathState = Blocks.GRAVEL.getDefaultState();
								} else if (roll < 90) {
									pathState = Blocks.MOSSY_COBBLESTONE.getDefaultState();
								} else {
									pathState = Blocks.COBBLESTONE.getDefaultState();
								}
								world.setBlockState(m.set(wx, gy, wz), pathState, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
								if (!above.isAir()) {
									world.setBlockState(m.set(wx, gy + 1, wz), Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
								}
							}
						}
					}
				}
			}
		}

		private void decorateColumn(int wx, int wz, BlockPos.Mutable m) {
			int gy = liveGroundY(world, wx, wz);
			if (gy < world.getSeaLevel() + 1) {
				return;
			}
			// Keep Filan's crater pit interior neat around altar & Ricardo
			if (site.kind == WorldSites.Kind.CRATER) {
				long ddx = wx - site.x;
				long ddz = wz - site.z;
				if (ddx * ddx + ddz * ddz < 16 * 16) {
					return;
				}
			}
			BlockState top = world.getBlockState(m.set(wx, gy, wz));
			BlockState above = world.getBlockState(m.set(wx, gy + 1, wz));
			if (!above.isAir()) {
				return;
			}

			int h = posHash(wx, wz, 37);
			boolean isGrass = top.isOf(Blocks.GRASS_BLOCK) || top.isOf(Blocks.PODZOL) || top.isOf(Blocks.MOSS_BLOCK);
			boolean isSand = top.isOf(Blocks.SAND) || top.isOf(Blocks.RED_SAND);

			if (isSand) {
				if (h % 100 < (isRuin ? 6 : 3)) {
					world.setBlockState(m.set(wx, gy + 1, wz), Blocks.DEAD_BUSH.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
				}
				return;
			}
			if (!isGrass) {
				return;
			}

			// Subtle weathered moss & coarse-dirt soil patches around ruins
			if (isRuin && top.isOf(Blocks.GRASS_BLOCK)) {
				double patch = smoothHash(wx * 2, wz * 2);
				if (patch > 0.45 && (h % 100) < 34) {
					BlockState soil = ((h >>> 7) % 3 == 0) ? Blocks.COARSE_DIRT.getDefaultState() : Blocks.MOSS_BLOCK.getDefaultState();
					world.setBlockState(m.set(wx, gy, wz), soil, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
					top = soil;
				}
			}

			// Collect well-spaced bush & custom tree candidates
			if ((wx & 3) == 0 && (wz & 3) == 0) {
				int r2 = (h >>> 12) % 100;
				if (r2 < (isRuin ? 18 : 7)) {
					bushCandidates.add(new int[]{wx, gy, wz});
				} else if (r2 < (isRuin ? 27 : 11)) {
					treeCandidates.add(new int[]{wx, gy, wz});
				}
			}

			// Rich native grass, ferns, tall grass, moss carpets & wildflowers!
			int density = isRuin ? 36 : 20;
			if ((h % 100) >= density) {
				return;
			}
			int kind = (h >>> 8) % 100;
			if (kind < 44) {
				world.setBlockState(m.set(wx, gy + 1, wz), Blocks.SHORT_GRASS.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			} else if (kind < 62) {
				world.setBlockState(m.set(wx, gy + 1, wz), Blocks.FERN.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			} else if (kind < 76 && world.getBlockState(m.set(wx, gy + 2, wz)).isAir()) {
				world.setBlockState(m.set(wx, gy + 1, wz),
						Blocks.TALL_GRASS.getDefaultState().with(TallPlantBlock.HALF, DoubleBlockHalf.LOWER),
						Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
				world.setBlockState(m.set(wx, gy + 2, wz),
						Blocks.TALL_GRASS.getDefaultState().with(TallPlantBlock.HALF, DoubleBlockHalf.UPPER),
						Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			} else if (isRuin && kind < 86) {
				world.setBlockState(m.set(wx, gy + 1, wz), Blocks.MOSS_CARPET.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			} else {
				BlockState flower = switch ((h >>> 16) % 5) {
					case 0 -> Blocks.DANDELION.getDefaultState();
					case 1 -> Blocks.POPPY.getDefaultState();
					case 2 -> Blocks.OXEYE_DAISY.getDefaultState();
					case 3 -> Blocks.CORNFLOWER.getDefaultState();
					default -> Blocks.AZURE_BLUET.getDefaultState();
				};
				world.setBlockState(m.set(wx, gy + 1, wz), flower, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			}
		}

		private void placeBushesAndTrees() {
			List<int[]> placed = new ArrayList<>();
			int maxTrees = isRuin ? 9 : 3;
			int maxBushes = isRuin ? 22 : 5;
			int treesDone = 0;
			int bushesDone = 0;

			// Trees first (strictly clear 5x5x6 volume so they NEVER clip into ruin roofs/walls or house!)
			for (int[] c : treeCandidates) {
				if (treesDone >= maxTrees) {
					break;
				}
				if (tooClose(c, placed, 11)) {
					continue;
				}
				if (!site.kind.equals(WorldSites.Kind.HOUSE) || Math.hypot(c[0] - site.x, c[2] - site.z) > 13) {
					if (hasClearVolume(c[0], c[1] + 1, c[2], 2, 6)) {
						growCustomTree(c[0], c[1], c[2]);
						placed.add(c);
						treesDone++;
					}
				}
			}

			// Custom organic bushes (compact 2-block domes of oak/azalea leaves over moss/log!)
			for (int[] c : bushCandidates) {
				if (bushesDone >= maxBushes) {
					break;
				}
				if (tooClose(c, placed, 6)) {
					continue;
				}
				if (!site.kind.equals(WorldSites.Kind.HOUSE) || Math.hypot(c[0] - site.x, c[2] - site.z) > 10) {
					if (hasClearVolume(c[0], c[1] + 1, c[2], 1, 3)) {
						growCustomBush(c[0], c[1], c[2]);
						placed.add(c);
						bushesDone++;
					}
				}
			}
		}

		private boolean tooClose(int[] c, List<int[]> placed, int minDist) {
			for (int[] p : placed) {
				long dx = c[0] - p[0];
				long dz = c[2] - p[2];
				if (dx * dx + dz * dz < (long) minDist * minDist) {
					return true;
				}
			}
			return false;
		}

		private boolean hasClearVolume(int wx, int y0, int wz, int r, int height) {
			BlockPos.Mutable m = new BlockPos.Mutable();
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					for (int dy = 0; dy < height; dy++) {
						BlockState s = world.getBlockState(m.set(wx + dx, y0 + dy, wz + dz));
						if (!s.isAir() && !s.isReplaceable() && !s.isOf(Blocks.SHORT_GRASS) && !s.isOf(Blocks.FERN) && !s.isOf(Blocks.MOSS_CARPET)) {
							return false;
						}
					}
				}
			}
			return true;
		}

		private void growCustomBush(int wx, int gy, int wz) {
			int h = posHash(wx, wz, 131);
			BlockPos.Mutable m = new BlockPos.Mutable();
			BlockState leafA = ((h & 1) == 0 ? Blocks.OAK_LEAVES : Blocks.AZALEA_LEAVES)
					.getDefaultState().with(LeavesBlock.PERSISTENT, true);
			BlockState leafB = ((h & 3) == 0 ? Blocks.FLOWERING_AZALEA_LEAVES : Blocks.OAK_LEAVES)
					.getDefaultState().with(LeavesBlock.PERSISTENT, true);
			world.setBlockState(m.set(wx, gy + 1, wz), Blocks.OAK_LOG.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					for (int dy = 1; dy <= 2; dy++) {
						if (dx == 0 && dz == 0 && dy == 1) {
							continue;
						}
						if (dy == 2 && Math.abs(dx) + Math.abs(dz) > 1) {
							continue;
						}
						if (Math.abs(dx) == 1 && Math.abs(dz) == 1 && ((h + dx * 3 + dz * 5) & 1) == 0) {
							continue;
						}
						BlockState cur = world.getBlockState(m.set(wx + dx, gy + dy, wz + dz));
						if (cur.isAir() || cur.isReplaceable()) {
							BlockState leaf = ((dx + dz + dy + h) & 3) == 0 ? leafB : leafA;
							world.setBlockState(m, leaf, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
						}
					}
				}
			}
		}

		private void growCustomTree(int wx, int gy, int wz) {
			int h = posHash(wx, wz, 257);
			BlockPos.Mutable m = new BlockPos.Mutable();
			BlockState ground = world.getBlockState(m.set(wx, gy, wz));
			boolean spruce = ground.isOf(Blocks.PODZOL) || ground.isOf(Blocks.SNOW_BLOCK);
			BlockState log = (spruce ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG).getDefaultState();
			BlockState leaves = (spruce ? Blocks.SPRUCE_LEAVES : Blocks.OAK_LEAVES)
					.getDefaultState().with(LeavesBlock.PERSISTENT, true);
			int trunkH = 4 + (h % 3);
			for (int dy = 1; dy <= trunkH; dy++) {
				world.setBlockState(m.set(wx, gy + dy, wz), log, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
			}
			int top = gy + trunkH;
			for (int dy = -1; dy <= 2; dy++) {
				int r = dy == 2 ? 1 : (dy == 1 ? 1 : 2);
				for (int dx = -r; dx <= r; dx++) {
					for (int dz = -r; dz <= r; dz++) {
						if (dx == 0 && dz == 0 && dy <= 0) {
							continue;
						}
						if (Math.abs(dx) == r && Math.abs(dz) == r && (dy >= 1 || ((dx * 7 + dz * 11 + h) & 1) == 0)) {
							continue;
						}
						BlockState cur = world.getBlockState(m.set(wx + dx, top + dy, wz + dz));
						if (cur.isAir() || cur.isReplaceable()) {
							world.setBlockState(m, leaves, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
							// Hang occasional vines from outer leaves of ruin trees!
							if (isRuin && !spruce && dy == -1 && (Math.abs(dx) == 2 || Math.abs(dz) == 2) && ((h + dx + dz) % 4 == 0)) {
								BlockState vine = dx == 2 ? Blocks.VINE.getDefaultState().with(VineBlock.WEST, true)
										: dx == -2 ? Blocks.VINE.getDefaultState().with(VineBlock.EAST, true)
										: dz == 2 ? Blocks.VINE.getDefaultState().with(VineBlock.NORTH, true)
										: Blocks.VINE.getDefaultState().with(VineBlock.SOUTH, true);
								for (int vy = 1; vy <= 2; vy++) {
									if (world.getBlockState(m.set(wx + dx, top + dy - vy, wz + dz)).isAir()) {
										world.setBlockState(m, vine, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
									}
								}
							}
						}
					}
				}
			}
		}

		private void forceChunks(boolean force) {
			for (int x = chunkMinX; x <= chunkMaxX; x++) {
				for (int z = chunkMinZ; z <= chunkMaxZ; z++) {
					world.setChunkForced(x, z, force);
					if (force) {
						world.getChunk(x, z);
					}
				}
			}
		}
	}

	/** Top solid live terrain Y (including newly blended peninsulas & slopes, ignoring leaves/logs/plants). */
	private static int liveGroundY(ServerWorld world, int wx, int wz) {
		int y = world.getTopY(Heightmap.Type.WORLD_SURFACE, wx, wz) - 1;
		BlockPos.Mutable m = new BlockPos.Mutable(wx, y, wz);
		for (int i = 0; i < 32 && y > world.getBottomY() + 4; i++) {
			BlockState s = world.getBlockState(m.set(wx, y, wz));
			if (!s.isAir() && s.getFluidState().isEmpty()
					&& !s.isIn(BlockTags.LEAVES) && !s.isIn(BlockTags.LOGS)
					&& !s.isReplaceable()) {
				return y;
			}
			y--;
		}
		return y;
	}

	/** Top solid natural terrain Y (ignoring trees, leaves, flowers and water). */
	private static int solidGroundY(ServerWorld world, int wx, int wz) {
		int y = world.getTopY(Heightmap.Type.OCEAN_FLOOR_WG, wx, wz) - 1;
		BlockPos.Mutable m = new BlockPos.Mutable(wx, y, wz);
		for (int i = 0; i < 24 && y > world.getBottomY() + 4; i++) {
			BlockState s = world.getBlockState(m.set(wx, y, wz));
			if (!s.isAir() && s.getFluidState().isEmpty()
					&& !s.isIn(BlockTags.LEAVES) && !s.isIn(BlockTags.LOGS)
					&& !s.isReplaceable()) {
				return y;
			}
			y--;
		}
		return y;
	}

	private static int posHash(int x, int z, int salt) {
		int h = x * 73856093 ^ z * 19349663 ^ salt * 83492791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return h & 0x7fffffff;
	}

	private static long colKey(int x, int z) {
		return ((long) x << 32) ^ (z & 0xffffffffL);
	}

	private static double smoothstep(double u) {
		double c = Math.max(0.0, Math.min(1.0, u));
		return c * c * (3.0 - 2.0 * c);
	}

	/** Smooth deterministic [-1..+1] noise for natural irregular terrain-blend edges. */
	private static double smoothHash(int x, int z) {
		return (Math.sin(x * 0.21 + z * 0.16) + Math.cos(x * 0.11 - z * 0.27)) * 0.5;
	}

	private static ItemStack extra(String spec) {
		String[] p = spec.split(":");
		return switch (p[0]) {
			case "artifact" -> new ItemStack(Registries.ITEM.get(Identifier.of(AmethystMod.MOD_ID, p[1])));
			case "lore" -> LoreItem.create(p[1]);
			case "item" -> new ItemStack(Registries.ITEM.get(Identifier.of(p[1], p[2])), Integer.parseInt(p[3]));
			default -> ItemStack.EMPTY;
		};
	}

	/** The note in the starting house: it says where the three ruins are. */
	public static ItemStack note(ServerWorld world) {
		WorldSites.Site ruins = WorldSites.site(world.getServer(), WorldSites.Kind.RUINS);
		WorldSites.Site crater = WorldSites.site(world.getServer(), WorldSites.Kind.CRATER);
		WorldSites.Site castle = WorldSites.site(world.getServer(), WorldSites.Kind.CASTLE);
		ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
		List<RawFilteredPair<Text>> pages = new ArrayList<>();
		pages.add(RawFilteredPair.of(Text.translatable("note.amethystmod.page1")));
		pages.add(RawFilteredPair.of(Text.translatable("note.amethystmod.page2",
				ruins.x, ruins.z, crater.x, crater.z, castle.x, castle.z)));
		pages.add(RawFilteredPair.of(Text.translatable("note.amethystmod.page3")));
		book.set(DataComponentTypes.WRITTEN_BOOK_CONTENT,
				new WrittenBookContentComponent(RawFilteredPair.of("Note"), "?", 0, pages, true));
		book.set(DataComponentTypes.CUSTOM_NAME, Text.translatable("note.amethystmod.title"));
		return book;
	}
}
