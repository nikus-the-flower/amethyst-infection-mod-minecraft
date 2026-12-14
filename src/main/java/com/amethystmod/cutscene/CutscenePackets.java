package com.amethystmod.cutscene;

import com.amethystmod.AmethystMod;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The packets of the cutscene system. The server only says which scene runs, from which tick, where its
 * points are and when it ends; the client computes the camera and everything on screen every frame.
 */
public final class CutscenePackets {
	/** A named point of a scene: fixed in the world, or following an entity (its position plus {@code offset}). */
	public record AnchorData(String name, boolean entity, int entityId, double x, double y, double z, float yaw) {
		public static final PacketCodec<RegistryByteBuf, AnchorData> CODEC = PacketCodec.of((a, buf) -> {
			buf.writeString(a.name, 64);
			buf.writeBoolean(a.entity);
			buf.writeVarInt(a.entityId);
			buf.writeDouble(a.x);
			buf.writeDouble(a.y);
			buf.writeDouble(a.z);
			buf.writeFloat(a.yaw);
		}, buf -> new AnchorData(buf.readString(64), buf.readBoolean(), buf.readVarInt(), buf.readDouble(), buf.readDouble(),
				buf.readDouble(), buf.readFloat()));
	}

	/** Server to client: a scene starts (or the client joins it at {@code elapsed}). */
	public record Start(int session, Identifier scene, int duration, int elapsed, boolean paused, boolean skippable, boolean debug,
						List<AnchorData> anchors, Map<String, String> params) implements CustomPayload {
		public static final Id<Start> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_start"));
		public static final PacketCodec<RegistryByteBuf, Start> CODEC = PacketCodec.of((p, buf) -> {
			buf.writeVarInt(p.session);
			buf.writeIdentifier(p.scene);
			buf.writeVarInt(p.duration);
			buf.writeVarInt(p.elapsed);
			buf.writeBoolean(p.paused);
			buf.writeBoolean(p.skippable);
			buf.writeBoolean(p.debug);
			buf.writeVarInt(p.anchors.size());
			for (AnchorData a : p.anchors) {
				AnchorData.CODEC.encode(buf, a);
			}
			buf.writeVarInt(p.params.size());
			for (Map.Entry<String, String> e : p.params.entrySet()) {
				buf.writeString(e.getKey(), 64);
				buf.writeString(e.getValue(), 256);
			}
		}, buf -> {
			int session = buf.readVarInt();
			Identifier scene = buf.readIdentifier();
			int duration = buf.readVarInt();
			int elapsed = buf.readVarInt();
			boolean paused = buf.readBoolean();
			boolean skippable = buf.readBoolean();
			boolean debug = buf.readBoolean();
			int n = Math.min(buf.readVarInt(), 64);
			List<AnchorData> anchors = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				anchors.add(AnchorData.CODEC.decode(buf));
			}
			int m = Math.min(buf.readVarInt(), 64);
			Map<String, String> params = new LinkedHashMap<>();
			for (int i = 0; i < m; i++) {
				params.put(buf.readString(64), buf.readString(256));
			}
			return new Start(session, scene, duration, elapsed, paused, skippable, debug, anchors, params);
		});

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/**
	 * Server to client, twice a second: where the scene's clock stands. {@code seek} marks a jump made on
	 * purpose (a developer rewind): the client moves at once instead of catching up gently.
	 */
	public record Sync(int session, int elapsed, boolean paused, boolean seek) implements CustomPayload {
		public static final Id<Sync> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_sync"));
		public static final PacketCodec<RegistryByteBuf, Sync> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, Sync::session, PacketCodecs.VAR_INT, Sync::elapsed, PacketCodecs.BOOL, Sync::paused,
				PacketCodecs.BOOL, Sync::seek, Sync::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Server to client: a point of the running scene moved or froze (its entity is gone). */
	public record Anchor(int session, AnchorData anchor) implements CustomPayload {
		public static final Id<Anchor> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_anchor"));
		public static final PacketCodec<RegistryByteBuf, Anchor> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, Anchor::session, AnchorData.CODEC, Anchor::anchor, Anchor::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Server to client: the scene ended for this player ({@link Cutscene.Outcome} ordinal). */
	public record End(int session, int outcome) implements CustomPayload {
		public static final Id<End> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_end"));
		public static final PacketCodec<RegistryByteBuf, End> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, End::session, PacketCodecs.VAR_INT, End::outcome, End::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Server to client: how many of the watching players asked to skip, of how many needed. */
	public record SkipStatus(int session, int votes, int needed, boolean mine) implements CustomPayload {
		public static final Id<SkipStatus> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_skip_status"));
		public static final PacketCodec<RegistryByteBuf, SkipStatus> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, SkipStatus::session, PacketCodecs.VAR_INT, SkipStatus::votes, PacketCodecs.VAR_INT,
				SkipStatus::needed, PacketCodecs.BOOL, SkipStatus::mine, SkipStatus::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Client to server: this player held the skip key through. */
	public record SkipVote(int session) implements CustomPayload {
		public static final Id<SkipVote> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_skip"));
		public static final PacketCodec<RegistryByteBuf, SkipVote> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, SkipVote::session, SkipVote::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Client to server: the client cannot play this scene (file missing or broken): release the player. */
	public record Abort(int session, String reason) implements CustomPayload {
		public static final Id<Abort> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "cutscene_abort"));
		public static final PacketCodec<RegistryByteBuf, Abort> CODEC = PacketCodec.tuple(
				PacketCodecs.VAR_INT, Abort::session, PacketCodecs.string(512), Abort::reason, Abort::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	private CutscenePackets() {
	}

	static void register() {
		PayloadTypeRegistry.playS2C().register(Start.ID, Start.CODEC);
		PayloadTypeRegistry.playS2C().register(Sync.ID, Sync.CODEC);
		PayloadTypeRegistry.playS2C().register(Anchor.ID, Anchor.CODEC);
		PayloadTypeRegistry.playS2C().register(End.ID, End.CODEC);
		PayloadTypeRegistry.playS2C().register(SkipStatus.ID, SkipStatus.CODEC);
		PayloadTypeRegistry.playC2S().register(SkipVote.ID, SkipVote.CODEC);
		PayloadTypeRegistry.playC2S().register(Abort.ID, Abort.CODEC);
	}
}
