package com.amethystmod.entity;

import com.amethystmod.ModNetworking;
import com.amethystmod.cutscene.Cutscene;
import com.amethystmod.cutscene.CutsceneDirector;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * The short held scenes of the bosses and the camera shake. Staged scenes with a camera of their own are
 * {@link Cutscene}s (see {@code docs/cutscenes.md}); {@link #play} is the simple kind kept for the older
 * calls: the players are held and safe, and their own client turns their view smoothly toward the target.
 */
public final class Cutscenes {
	private Cutscenes() {
	}

	public static void register() {
		CutsceneDirector.register();
	}

	/**
	 * Holds the players for {@code ticks}, turning their view toward {@code focus}, with a title. Ends early if
	 * the focus disappears or nobody is left watching.
	 */
	public static Cutscene play(List<ServerPlayerEntity> players, Entity focus, int ticks, Text title, Text subtitle) {
		if (!(focus.getWorld() instanceof ServerWorld world) || ticks <= 0) {
			return null;
		}
		Cutscene scene = Cutscene.builder(CutsceneDirector.LOOK_AT, ticks).world(world)
				.follow("focus", focus, new Vec3d(0, focus.getHeight() * 0.6, 0), 0.0f, true)
				.viewers(players).skippable(false).endWhenEmpty().start();
		if (title != null) {
			for (ServerPlayerEntity player : scene.viewers()) {
				player.networkHandler.sendPacket(new TitleFadeS2CPacket(10, Math.max(20, ticks - 30), 20));
				player.networkHandler.sendPacket(new SubtitleS2CPacket(subtitle == null ? Text.empty()
						: subtitle.copy().formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC)));
				player.networkHandler.sendPacket(new TitleS2CPacket(title.copy().formatted(Formatting.DARK_PURPLE, Formatting.BOLD)));
			}
		}
		return scene;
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
}
