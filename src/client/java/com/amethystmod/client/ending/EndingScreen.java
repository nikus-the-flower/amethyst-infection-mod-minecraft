package com.amethystmod.client.ending;

import com.amethystmod.ending.EndingPackets;
import com.amethystmod.client.cutscene.Chronomancy;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import org.joml.Matrix4f;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;

/**
 * The last screen of the story, inside the tunnel: "Amethyst", "The end of part one", "To be continued…",
 * and two buttons, each player for themselves: leave the game (to the title screen) or stay in the world.
 * It cannot be closed any other way; the game does not pause behind it.
 */
public final class EndingScreen extends Screen {
	private static final int FADE = 30;
	private final boolean demo;
	private final Chronomancy tunnel = new Chronomancy(this::streak);
	private VertexConsumer vertices;
	private Matrix4f matrix;
	private double focal;
	private float brightness;
	private ButtonWidget leave;
	private ButtonWidget stay;
	private int age;
	private boolean chosen;
	private int leaveIn = -1;

	public EndingScreen(boolean demo) {
		super(Text.translatable("ending.amethystmod.title"));
		this.demo = demo;
	}

	@Override
	protected void init() {
		int y = Math.min(height - 40, Math.max((int) (height * 0.70), (int) (height * 0.30) + 91));
		leave = addDrawableChild(ButtonWidget.builder(Text.translatable("ending.amethystmod.leave"), b -> choose(EndingPackets.Choice.LEAVE))
				.dimensions(width / 2 - 155, y, 150, 20).build());
		stay = addDrawableChild(ButtonWidget.builder(Text.translatable("ending.amethystmod.stay"), b -> choose(EndingPackets.Choice.STAY))
				.dimensions(width / 2 + 5, y, 150, 20).build());
		updateButtons();
	}

	private void updateButtons() {
		boolean on = age >= FADE * 2 && !chosen;
		leave.visible = stay.visible = age >= FADE * 2;
		leave.active = stay.active = on;
	}

	@Override
	public void tick() {
		age++;
		updateButtons();
		if (leaveIn > 0 && --leaveIn == 0) {
			quit();
		}
	}

	private void choose(int choice) {
		if (chosen) {
			return;
		}
		chosen = true;
		updateButtons();
		MinecraftClient client = MinecraftClient.getInstance();
		if (demo) {
			if (client.player != null) {
				client.player.sendMessage(Text.translatable("ending.amethystmod.demo_choice",
						Text.translatable(choice == EndingPackets.Choice.LEAVE ? "ending.amethystmod.leave" : "ending.amethystmod.stay")).formatted(Formatting.GRAY), false);
			}
			// a rehearsal brings the player back on this; otherwise the server ignores it (they are not a participant)
			ClientPlayNetworking.send(new EndingPackets.Choice(choice));
			close();
			return;
		}
		ClientPlayNetworking.send(new EndingPackets.Choice(choice));
		if (choice == EndingPackets.Choice.LEAVE) {
			// a moment for the choice to reach the server before the connection closes
			leaveIn = 10;
		} else {
			close();
		}
	}

	private void quit() {
		MinecraftClient client = MinecraftClient.getInstance();
		boolean singleplayer = client.isInSingleplayer();
		if (client.world != null) {
			client.world.disconnect();
		}
		if (singleplayer) {
			client.disconnect(new MessageScreen(Text.translatable("menu.savingLevel")));
		} else {
			client.disconnect();
		}
		client.setScreen(new TitleScreen());
	}

	@Override
	public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
		context.fill(0, 0, width, height, 0xff080519);
		// Match the last 74-degree shot, then let the motion slow under the text.
		double t = age + delta;
		focal = height * .5 / Math.tan(Math.toRadians(37));
		brightness = (float) (.42 + .48 * Math.exp(-t / 24));
		matrix = context.getMatrices().peek().getPositionMatrix();
		vertices = context.getVertexConsumers().getBuffer(RenderLayer.getGui());
		try {
			tunnel.tunnel(100 + .26*t + 22.2*(1 - Math.exp(-t/30)));
		} finally {
			vertices = null;
			matrix = null;
		}
		context.draw();
	}

	// Project the same 3D strokes in GUI space, independent of world and camera state.
	private void streak(double x, double y, double z, double u, double v, double w,
						double size, int rgb, double opacity) {
		if (z < .2 || w < .2) return;
		double x0 = -focal*x/z, y0 = -focal*y/z, x1 = -focal*u/w, y1 = -focal*v/w;
		double dx = x1-x0, dy = y1-y0, length = Math.hypot(dx, dy);
		if (length < .001) return;
		double r = Math.max(.39, size*focal/(z+w)) / length;
		double light = Math.min(1, (x0*x0+y0*y0)/(height*height*.22));
		int alpha = (int) (255*opacity*brightness*(.1+.9*light));
		if (alpha < 2) return;
		int color = (alpha << 24) | rgb;
		corner(x0-dy*r, y0+dx*r, color);
		corner(x1-dy*r, y1+dx*r, color);
		corner(x1+dy*r, y1-dx*r, color);
		corner(x0+dy*r, y0-dx*r, color);
	}

	private void corner(double x, double y, int color) {
		vertices.vertex(matrix, (float) (width*.5+x), (float) (height*.5+y), 0).color(color);
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float delta) {
		super.render(context, mouseX, mouseY, delta);
		float t = age + delta;
		drawLine(context, Text.translatable("ending.amethystmod.title"), height * 0.30f, 4.0f, 0xC68CFF, alpha(t, FADE * 0.5f));
		drawLine(context, Text.translatable("ending.amethystmod.part"), height * 0.30f + 46, 1.6f, 0xE8E0F0, alpha(t, FADE * 1.2f));
		drawLine(context, Text.translatable("ending.amethystmod.continued").formatted(Formatting.ITALIC), height * 0.30f + 70, 1.2f, 0xA898B8, alpha(t, FADE * 1.7f));
		if (demo) {
			drawLine(context, Text.translatable("ending.amethystmod.demo"), height - 16, 1.0f, 0x808080, 255);
		}
	}

	private static int alpha(float t, float from) {
		return (int) (MathHelper.clamp((t - from) / 20.0f, 0, 1) * 255);
	}

	private void drawLine(DrawContext context, Text text, float y, float scale, int rgb, int alpha) {
		if (alpha < 5) {
			return;
		}
		context.getMatrices().push();
		context.getMatrices().translate(width / 2.0f, y, 0);
		context.getMatrices().scale(scale, scale, 1);
		context.drawCenteredTextWithShadow(textRenderer, text, 0, 0, (alpha << 24) | rgb);
		context.getMatrices().pop();
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	@Override
	public boolean shouldPause() {
		return false;
	}
}
