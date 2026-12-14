package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import com.amethystmod.cutscene.CutsceneDirector;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;

/**
 * The client side of the cutscene system: scene files, the skip key, the settings, the player and two client
 * commands, {@code /cutscenekey} (the current view as a ready camera key) and {@code /amethystcutscene}
 * (shake and flash strength).
 */
public final class CutsceneClient {
	private CutsceneClient() {
	}

	public static void register() {
		CutsceneSettings.load();
		SceneLibrary.register();
		CutsceneInput.register();
		CutscenePlayer.register();
		FinaleActor.register();
		CutsceneActors.register("hero", null, new HeroActor());
		CutsceneActors.register("player_hand", null, new HeroArm());
		TimeRite rite = new TimeRite();
		CutsceneEffects.register("finale_set", new FinaleSet());
		CutsceneEffects.register("temple_ruin", new FinaleRuin());
		CutsceneEffects.register("time_rite", rite);
		CutsceneEffects.register("time_tunnel", rite);
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
			dispatcher.register(ClientCommandManager.literal("cutscenekey")
					.executes(ctx -> key(ctx, "arena", null, 0))
					.then(ClientCommandManager.literal("at")
							.then(ClientCommandManager.argument("x", DoubleArgumentType.doubleArg())
									.then(ClientCommandManager.argument("y", DoubleArgumentType.doubleArg())
											.then(ClientCommandManager.argument("z", DoubleArgumentType.doubleArg())
													.executes(ctx -> key(ctx, "at", coords(ctx), 0))
													.then(ClientCommandManager.argument("yaw", FloatArgumentType.floatArg())
															.executes(ctx -> key(ctx, "at", coords(ctx), FloatArgumentType.getFloat(ctx, "yaw"))))))))
					.then(ClientCommandManager.argument("point", StringArgumentType.word())
							.executes(ctx -> key(ctx, StringArgumentType.getString(ctx, "point"), null, 0))));
			dispatcher.register(ClientCommandManager.literal("amethystcutscene")
					.executes(ctx -> {
						ctx.getSource().sendFeedback(Text.literal(String.format(Locale.ROOT, "Cutscene shake %.2f, flash %.2f",
								CutsceneSettings.shakeSetting(), CutsceneSettings.flashSetting())));
						return 1;
					})
					.then(ClientCommandManager.literal("shake")
							.then(ClientCommandManager.argument("strength", FloatArgumentType.floatArg(0, 1)).executes(ctx -> {
								CutsceneSettings.setShake(FloatArgumentType.getFloat(ctx, "strength"));
								ctx.getSource().sendFeedback(Text.literal("Cutscene shake: " + CutsceneSettings.shakeSetting()));
								return 1;
							})))
					.then(ClientCommandManager.literal("flash")
							.then(ClientCommandManager.argument("strength", FloatArgumentType.floatArg(0, 1)).executes(ctx -> {
								CutsceneSettings.setFlash(FloatArgumentType.getFloat(ctx, "strength"));
								ctx.getSource().sendFeedback(Text.literal("Cutscene flash: " + CutsceneSettings.flashSetting()));
								return 1;
							}))));
		});
	}

	private static Vec3d coords(CommandContext<FabricClientCommandSource> ctx) {
		return new Vec3d(DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "y"), DoubleArgumentType.getDouble(ctx, "z"));
	}

	/**
	 * Prints where the camera is now as a camera key relative to a point: of the running scene, else of the last
	 * one played, else given as coordinates. Click it to copy.
	 */
	private static int key(CommandContext<FabricClientCommandSource> ctx, String point, Vec3d at, float atYaw) {
		MinecraftClient client = MinecraftClient.getInstance();
		Camera camera = client.gameRenderer.getCamera();
		Vec3d base = at;
		float baseYaw = atYaw;
		float t = 0;
		CutscenePlayer.Session s = CutscenePlayer.session() != null ? CutscenePlayer.session() : CutscenePlayer.last();
		if (at == null) {
			if (s == null || s.point(point) == null) {
				ctx.getSource().sendError(Text.literal("No point '" + point + "' known: play a scene first, or use /cutscenekey at <x> <y> <z> [yaw]"));
				return 0;
			}
			base = s.point(point);
			baseYaw = s.pointYaw(point);
			if (CutscenePlayer.session() != null) {
				t = s.frameTime;
			}
		}
		Vec3d local = CutsceneDirector.rotate(camera.getPos().subtract(base), -baseYaw);
		float yaw = MathHelper.wrapDegrees(camera.getYaw() - baseYaw);
		double fov = client.options.getFov().getValue();
		String json = String.format(Locale.ROOT, "{\"t\": %.1f, \"anchor\": \"%s\", \"pos\": [%.2f, %.2f, %.2f], \"rot\": [%.1f, %.1f], \"fov\": %.0f}",
				t, at == null ? point : "at", local.x, local.y, local.z, yaw, camera.getPitch(), fov);
		AmethystMod.LOGGER.info("Camera key: {}", json);
		ctx.getSource().sendFeedback(Text.literal(json).formatted(Formatting.AQUA).styled(style -> style
				.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, json))
				.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Text.literal("Click to copy")))));
		return 1;
	}
}
