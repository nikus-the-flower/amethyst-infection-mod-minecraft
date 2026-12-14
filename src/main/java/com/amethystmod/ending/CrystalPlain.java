package com.amethystmod.ending;

import com.amethystmod.block.ModBlocks;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.TempleDesign;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.Heightmap;
import java.util.LinkedHashSet;

import static java.lang.Math.*;

/** Shape only loaded chunks. A saved bit per chunk prevents rebuilding mined crystals. */
final class CrystalPlain {
	private static final LinkedHashSet<ChunkPos> pending = new LinkedHashSet<>();
	private static int index(ChunkPos p) { return (p.x + 9) * 18 + p.z + 9; }

	static void register() {
		ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
			ChunkPos p = chunk.getPos();
			if (world.getRegistryKey() == AmethystWorld.WORLD && p.x >= -9 && p.x < 9 && p.z >= -9 && p.z < 9)
				pending.add(p);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> pending.clear());
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (pending.isEmpty()) return;
			ServerWorld world = server.getWorld(AmethystWorld.WORLD);
			if (world == null) return;
			EndingState state = EndingState.get(server);
			for (int n=0; n<2 && !pending.isEmpty();) {
				ChunkPos p = pending.removeFirst();
				if (state.plains.get(index(p)) || !world.isChunkLoaded(p.x,p.z)) continue;
				// Leave previously inhabited chunks alone rather than reshaping existing bases.
				if (world.getChunk(p.x,p.z).getInhabitedTime() < 200) shape(world,p);
				state.plains.set(index(p));
				state.markDirty();
				n++;
			}
		});
	}

	static int spike(int x,int z,long seed) {
		double side=abs(EndingSite.localX(x,z)), forward=EndingSite.localZ(x,z);
		if (side<13 && forward>-15 || forward<25 && side<65) return 0;
		int salt=(int)(seed^(seed>>>32));
		int gx=Math.floorDiv(x,15), gz=Math.floorDiv(z,15);
		int h=EndingSite.hash(gx,salt,gz);
		if (h%5==0) return 0;
		double dx=Math.abs(x-15*gx-4-h%7), dz=Math.abs(z-15*gz-4-(h/7)%7);
		double peak=1-Math.hypot(dx,dz)/2.8;
		double satellite=1-Math.hypot(dx-2,dz-1)/1.6;
		return (int)max(0,max(peak*(5+h%9),satellite*(2+h%5)));
	}

	private static void shape(ServerWorld w,ChunkPos p) {
		BlockPos.Mutable at=new BlockPos.Mutable();
		for(int x=p.getStartX();x<=p.getEndX();x++) for(int z=p.getStartZ();z<=p.getEndZ();z++){
			double r=hypot(x,z);
			if(r<=TempleDesign.ISLAND_RADIUS || r>=138)continue;
			double side=abs(EndingSite.localX(x,z)),forward=EndingSite.localZ(x,z);
			boolean lane=side<13 && forward>-14 || side<65 && forward<25;
			int top=w.getTopY(Heightmap.Type.WORLD_SURFACE,x,z)-1;
			double blend=clamp((r-114)/24,0,1);
			double roll=lane?0:1.55*sin(x*.13)*cos(z*.095)+.6*sin((z-x)*.19);
			int floor=(int)round(100+roll+(max(50,top)-100-roll)*blend*blend*(3-2*blend));
			int spike=r<114?spike(x,z,w.getSeed()):0;
			int bottom=min(floor-4,max(floor-13,top)), cap=max(top,floor+spike);
			if(cap>165)continue;
			boolean protectedColumn=false;
			for(int y=cap;y>=bottom;y--){
				var state=w.getBlockState(at.set(x,y,z));
				if(!EndingSite.natural(w,at,state) && EndingSite.stateAt(x,y,z)==null){
					protectedColumn=true;
					break;
				}
			}
			if(protectedColumn)continue;
			for(int y=cap;y>=bottom;y--){
				if(EndingSite.stateAt(x,y,z)!=null)continue;
				int dy=y-floor;
				Block b=dy>spike?Blocks.AIR:dy>0?(dy==spike?ModBlocks.BRILLIANT_AMETHYST:ModBlocks.AMETHYST_CRYSTAL_BLOCK):
						dy==0&&EndingSite.hash(x,7,z)%9!=0?ModBlocks.INFECTED_GRASS_BLOCK:ModBlocks.CRYSTALLIZED_STONE;
				if(!w.getBlockState(at.set(x,y,z)).isOf(b))
					w.setBlockState(at,b.getDefaultState(),Block.NOTIFY_LISTENERS|Block.FORCE_STATE);
			}
		}
	}
}
