package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** The ending's packets: debris to draw, the final screen, the player's choice on it. */
public final class EndingPackets {
	private EndingPackets() {
	}

	/** Server to client: blocks of the temple that just broke (packed positions and block state ids), to throw as debris. */
	public record Debris(List<Long> positions, List<Integer> states) implements CustomPayload {
		public static final Id<Debris> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "ending_debris"));
		public static final PacketCodec<RegistryByteBuf, Debris> CODEC = PacketCodec.tuple(
				PacketCodecs.collection(ArrayList::new, PacketCodecs.VAR_LONG, 256), Debris::positions,
				PacketCodecs.collection(ArrayList::new, PacketCodecs.VAR_INT, 256), Debris::states,
				Debris::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Server to client: open the final screen; {@code demo}: a developer preview whose buttons change nothing. */
	public record Screen(boolean demo) implements CustomPayload {
		public static final Id<Screen> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "ending_screen"));
		public static final PacketCodec<RegistryByteBuf, Screen> CODEC = PacketCodec.tuple(PacketCodecs.BOOL, Screen::demo, Screen::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	/** Client to server: the button pressed on the final screen. */
	public record Choice(int choice) implements CustomPayload {
		public static final int LEAVE = 0;
		public static final int STAY = 1;
		public static final Id<Choice> ID = new Id<>(Identifier.of(AmethystMod.MOD_ID, "ending_choice"));
		public static final PacketCodec<RegistryByteBuf, Choice> CODEC = PacketCodec.tuple(PacketCodecs.VAR_INT, Choice::choice, Choice::new);

		@Override
		public Id<? extends CustomPayload> getId() {
			return ID;
		}
	}

	static void register() {
		PayloadTypeRegistry.playS2C().register(Debris.ID, Debris.CODEC);
		PayloadTypeRegistry.playS2C().register(Screen.ID, Screen.CODEC);
		PayloadTypeRegistry.playC2S().register(Choice.ID, Choice.CODEC);
	}
}
