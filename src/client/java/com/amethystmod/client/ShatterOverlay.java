package com.amethystmod.client;

import com.amethystmod.ModNetworking;
import com.amethystmod.entity.BeamEffectEntity;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.DownloadingTerrainScreen;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;

/**
 * Passing through Amitariel's mirror (into his reflection and back out). The cracks themselves are in the
 * world ({@link MirrorCrack}); this is the light behind them. It fills the view as the mirror breaks, holds
 * while the other world loads, in place of the loading screen
 * ({@link com.amethystmod.mixin.DownloadingTerrainScreenMixin}), and fades on the other side. There, the
 * shards of the mirror burst away around the player.
 */
public final class ShatterOverlay {
	private static int rise;
	private static int fade;
	private static int age = -1;
	/** The world was swapped while it was white: burst the mirror around them when it is done. */
	private static boolean crossed;

	private ShatterOverlay() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.MirrorShatter.ID, (payload, context) ->
				start(payload.rise(), payload.fade()));
		ClientTickEvents.END_CLIENT_TICK.register(ShatterOverlay::tick);
		HudRenderCallback.EVENT.register((context, tickCounter) -> draw(context, tickCounter.getTickDelta(false)));
	}

	/** True while the light covers the view: the loading screen stays hidden then. */
	public static boolean masking() {
		return age >= 0;
	}

	private static boolean loading(MinecraftClient client) {
		return client.world == null || client.currentScreen instanceof DownloadingTerrainScreen;
	}

	private static void start(int riseTicks, int fadeTicks) {
		fade = Math.max(1, fadeTicks);
		if (age >= 0 && level(age) > 0.9f) {
			// already white: it just fades from here
			return;
		}
		rise = Math.max(1, riseTicks);
		age = 0;
		crossed = false;
	}

	private static void tick(MinecraftClient client) {
		if (age < 0) {
			return;
		}
		if (loading(client)) {
			// the light holds while the other side loads
			crossed = true;
			return;
		}
		if (crossed) {
			crossed = false;
			age = Math.max(age, rise);
			burst(client);
		}
		if (++age > rise + fade) {
			age = -1;
		}
	}

	/** The mirror breaks around them on the other side. */
	private static void burst(MinecraftClient client) {
		if (client.world == null || client.player == null) {
			return;
		}
		BeamEffectEntity e = BeamEffectEntity.local(client.world, client.player.getPos(), BeamEffectEntity.MIRROR, 60);
		if (e != null) {
			e.setLength(9);
			e.setDelay(0);
			e.setSpeed(client.world.random.nextFloat() * 1000);
		}
		ClientFx.add(client.world, e);
		client.world.playSound(client.player, client.player.getBlockPos(), SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.HOSTILE, 1.0f, 0.6f);
		client.world.playSound(client.player, client.player.getBlockPos(), SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, SoundCategory.HOSTILE, 1.0f, 0.5f);
	}

	/** How white the view is at this age. */
	private static float level(float t) {
		if (t < rise) {
			float x = t / rise;
			return x * x * (3 - 2 * x);
		}
		float x = 1 - MathHelper.clamp((t - rise) / fade, 0, 1);
		return x * x * (3 - 2 * x);
	}

	private static void draw(DrawContext context, float tickDelta) {
		if (age < 0) {
			return;
		}
		float white = loading(MinecraftClient.getInstance()) ? 1 : level(age + tickDelta);
		fill(context, white);
	}

	/** Covers the loading screen with the light (called by the mixin in its place). */
	public static void drawMask(DrawContext context) {
		fill(context, 1);
	}

	private static void fill(DrawContext context, float white) {
		int a = Math.round(MathHelper.clamp(white, 0, 1) * 255);
		if (a > 0) {
			context.fill(0, 0, context.getScaledWindowWidth(), context.getScaledWindowHeight(), a << 24 | 0xFFF6FF);
		}
	}
}
