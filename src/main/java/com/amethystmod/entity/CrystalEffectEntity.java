package com.amethystmod.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * A short-lived 3D visual: a crystal spike bursting out of the floor (CRYSTAL_SPIKE), a glowing
 * rune circle warning of an attack (RUNE_CIRCLE), or a crystal falling from the sky that lands
 * {@link #FALL_TICKS} after it appears (FALLING_CRYSTAL). No hitbox, no physics, not saved.
 *
 * <p>These exist only on the client: the server asks for one with {@code VisualFx.spike / rune / falling}
 * and the client makes it with {@link #local}, so a boss attack with dozens of crystals costs no server
 * entities and one small packet.
 */
public class CrystalEffectEntity extends Entity {
	public static final int FALL_TICKS = 12;
	private static final TrackedData<Float> SIZE = DataTracker.registerData(CrystalEffectEntity.class, TrackedDataHandlerRegistry.FLOAT);
	private static final TrackedData<Integer> LIFE = DataTracker.registerData(CrystalEffectEntity.class, TrackedDataHandlerRegistry.INTEGER);

	public CrystalEffectEntity(EntityType<?> type, World world) {
		super(type, world);
		noClip = true;
	}

	/** A client-only effect (the caller adds it to the client world). */
	public static CrystalEffectEntity local(World world, EntityType<CrystalEffectEntity> type, Vec3d pos, float yaw, float size, int life) {
		CrystalEffectEntity e = type.create(world);
		if (e == null) {
			return null;
		}
		e.refreshPositionAndAngles(pos.x, pos.y, pos.z, yaw, 0);
		e.dataTracker.set(SIZE, size);
		e.dataTracker.set(LIFE, life);
		return e;
	}

	public float getSize() {
		return dataTracker.get(SIZE);
	}

	public int getLife() {
		return dataTracker.get(LIFE);
	}

	@Override
	protected void initDataTracker(DataTracker.Builder builder) {
		builder.add(SIZE, 1.0f);
		builder.add(LIFE, 20);
	}

	@Override
	public void tick() {
		// nothing moves: only the age (counted by the world) matters, the renderer animates from it
		if (age >= getLife()) {
			discard();
		}
	}

	@Override
	public boolean shouldRender(double distance) {
		return distance < 128 * 128;
	}

	@Override
	public boolean damage(DamageSource source, float amount) {
		return false;
	}

	@Override
	public boolean shouldSave() {
		return false;
	}

	@Override
	protected void readCustomDataFromNbt(NbtCompound nbt) {
	}

	@Override
	protected void writeCustomDataToNbt(NbtCompound nbt) {
	}
}
