package com.amethystmod;

import com.amethystmod.entity.RicardoEntity;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * The mod's own packets: visual effects and camera shake drawn by the client, and the talk with Ricardo
 * (the server opens the dialogue, the client sends what was chosen).
 */
public final class ModNetworking {
	/** Server to client: open the dialogue with Ricardo (entity id), and where the story stands. */
	public record RicardoDialog(int entityId, boolean altarAwake, boolean gifted) implements CustomPayload {
		public static final Id<RicardoDialog> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "ricardo_dialog"));
		public static final PacketCodec<RegistryByteBuf, RicardoDialog> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, RicardoDialog::entityId, PacketCodecs.BOOL, RicardoDialog::altarAwake,
				PacketCodecs.BOOL, RicardoDialog::gifted, RicardoDialog::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Client to server: an action chosen in the dialogue ("trade", "gift"). */
	public record RicardoAction(int entityId, String action) implements CustomPayload {
		public static final Id<RicardoAction> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "ricardo_action"));
		public static final PacketCodec<RegistryByteBuf, RicardoAction> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, RicardoAction::entityId, PacketCodecs.STRING, RicardoAction::action, RicardoAction::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** One visual command of {@link VisualFx}: what to draw ({@code kind}), where, its numbers, and maybe a particle. */
	public record FxCmd(int kind, double x, double y, double z, float[] args, @org.jetbrains.annotations.Nullable ParticleEffect particle) {
		public float arg(int i) {
			return i < args.length ? args[i] : 0.0f;
		}

		public int intArg(int i) {
			return Math.round(arg(i));
		}

		public static final PacketCodec<RegistryByteBuf, FxCmd> CODEC = PacketCodec.of((cmd, buf) -> {
			buf.writeVarInt(cmd.kind);
			buf.writeDouble(cmd.x);
			buf.writeDouble(cmd.y);
			buf.writeDouble(cmd.z);
			buf.writeVarInt(cmd.args.length);
			for (float f : cmd.args) {
				buf.writeFloat(f);
			}
			buf.writeBoolean(cmd.particle != null);
			if (cmd.particle != null) {
				ParticleTypes.PACKET_CODEC.encode(buf, cmd.particle);
			}
		}, buf -> {
			int kind = buf.readVarInt();
			double x = buf.readDouble();
			double y = buf.readDouble();
			double z = buf.readDouble();
			float[] args = new float[Math.min(buf.readVarInt(), 32)];
			for (int i = 0; i < args.length; i++) {
				args[i] = buf.readFloat();
			}
			ParticleEffect particle = buf.readBoolean() ? ParticleTypes.PACKET_CODEC.decode(buf) : null;
			return new FxCmd(kind, x, y, z, args, particle);
		});
	}

	/** Server to client: every visual command of one tick near this player (see {@link VisualFx}). */
	public record FxBatch(List<FxCmd> cmds) implements CustomPayload {
		public static final Id<FxBatch> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "fx"));
		public static final PacketCodec<RegistryByteBuf, FxBatch> CODEC = PacketCodec.of((batch, buf) -> {
			buf.writeVarInt(batch.cmds.size());
			for (FxCmd cmd : batch.cmds) {
				FxCmd.CODEC.encode(buf, cmd);
			}
		}, buf -> {
			int n = Math.min(buf.readVarInt(), 4096);
			List<FxCmd> list = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				list.add(FxCmd.CODEC.decode(buf));
			}
			return new FxBatch(list);
		});

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Server to client: shake the camera with {@code strength} degrees for {@code ticks}, fading out. */
	public record CameraShake(float strength, int ticks) implements CustomPayload {
		public static final Id<CameraShake> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "camera_shake"));
		public static final PacketCodec<RegistryByteBuf, CameraShake> CODEC = PacketCodec.tuple(
				PacketCodecs.FLOAT, CameraShake::strength, PacketCodecs.VAR_INT, CameraShake::ticks, CameraShake::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/**
	 * Server to client: the light behind Amitariel's breaking mirror fills the view over {@code rise} ticks, holds
	 * while the other world loads (in place of the loading screen), then fades over {@code fade} ticks.
	 */
	public record MirrorShatter(int rise, int fade) implements CustomPayload {
		public static final Id<MirrorShatter> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "mirror_shatter"));
		public static final PacketCodec<RegistryByteBuf, MirrorShatter> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, MirrorShatter::rise, PacketCodecs.VAR_INT, MirrorShatter::fade, MirrorShatter::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	private ModNetworking() {
	}

	public static void register() {
		PayloadTypeRegistry.playS2C().register(FxBatch.ID, FxBatch.CODEC);
		PayloadTypeRegistry.playS2C().register(CameraShake.ID, CameraShake.CODEC);
		PayloadTypeRegistry.playS2C().register(MirrorShatter.ID, MirrorShatter.CODEC);
		PayloadTypeRegistry.playS2C().register(RicardoDialog.ID, RicardoDialog.CODEC);
		PayloadTypeRegistry.playC2S().register(RicardoAction.ID, RicardoAction.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(RicardoAction.ID, (payload, context) -> {
			if (context.player().getWorld().getEntityById(payload.entityId()) instanceof RicardoEntity ricardo) {
				ricardo.act(context.player(), payload.action());
			}
		});
	}
}
