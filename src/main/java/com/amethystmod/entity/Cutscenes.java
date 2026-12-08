package com.amethystmod.entity;

import com.amethystmod.ModNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Short staged scenes played by the server: the players are held in place, their view turns smoothly
 * toward the boss and a big title appears. Also camera shake for heavy blows (drawn by the client).
 */
public final class Cutscenes {
	private static final class State {
		Vec3d anchor;
		Entity focus;
		int ticks;
	}

	private static final Map<UUID, State> STATES = new HashMap<>();

	private Cutscenes() {
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Cutscenes::tick);
	}

	private static State state(ServerPlayerEntity player) {
		return STATES.computeIfAbsent(player.getUuid(), id -> new State());
	}

	/** Holds the players for {@code ticks}, turning their view toward {@code focus}, with a title. */
	public static void play(List<ServerPlayerEntity> players, Entity focus, int ticks, Text title, Text subtitle) {
		for (ServerPlayerEntity player : players) {
			if (player.networkHandler == null || player.getClass() != ServerPlayerEntity.class) {
				continue;
			}
			State s = state(player);
			s.anchor = player.getPos();
			s.focus = focus;
			s.ticks = ticks;
			player.addStatusEffect(new StatusEffectInstance(StatusEffects.RESISTANCE, ticks + 10, 4, false, false, false));
			if (title != null) {
				player.networkHandler.sendPacket(new TitleFadeS2CPacket(10, Math.max(20, ticks - 30), 20));
				player.networkHandler.sendPacket(new SubtitleS2CPacket(subtitle == null ? Text.empty()
						: subtitle.copy().formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC)));
				player.networkHandler.sendPacket(new TitleS2CPacket(title.copy().formatted(Formatting.DARK_PURPLE, Formatting.BOLD)));
			}
		}
	}

	/**
	 * Shakes the view of every player within {@code radius} of {@code center}. The client trembles the
	 * camera itself, smoothly at any frame rate; the aim of the player does not move.
	 */
	public static void shake(ServerWorld world, Vec3d center, double radius, float strength, int ticks) {
		for (ServerPlayerEntity player : world.getPlayers(p -> p.squaredDistanceTo(center) <= radius * radius)) {
			if (!(player instanceof net.fabricmc.fabric.api.entity.FakePlayer)
					&& ServerPlayNetworking.canSend(player, ModNetworking.CameraShake.ID)) {
				ServerPlayNetworking.send(player, new ModNetworking.CameraShake(strength, ticks));
			}
		}
	}

	private static void tick(MinecraftServer server) {
		Iterator<Map.Entry<UUID, State>> it = STATES.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, State> entry = it.next();
			State s = entry.getValue();
			ServerPlayerEntity player = server.getPlayerManager().getPlayer(entry.getKey());
			if (player == null || !player.isAlive() || s.ticks <= 0 || s.focus == null || !s.focus.isAlive()) {
				it.remove();
				continue;
			}
			s.ticks--;
			Vec3d eye = player.getEyePos();
			Vec3d look = s.focus.getPos().add(0, s.focus.getHeight() * 0.6, 0).subtract(eye);
			float wantYaw = (float) (MathHelper.atan2(look.z, look.x) * 57.2957795) - 90.0f;
			float wantPitch = (float) -(MathHelper.atan2(look.y, Math.sqrt(look.x * look.x + look.z * look.z)) * 57.2957795);
			float yaw = player.getYaw() + MathHelper.wrapDegrees(wantYaw - player.getYaw()) * 0.18f;
			float pitch = player.getPitch() + (wantPitch - player.getPitch()) * 0.18f;
			player.networkHandler.requestTeleport(s.anchor.x, s.anchor.y, s.anchor.z, yaw, pitch);
			player.setVelocity(Vec3d.ZERO);
		}
	}
}
