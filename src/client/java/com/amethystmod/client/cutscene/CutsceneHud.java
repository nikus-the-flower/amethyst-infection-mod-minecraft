package com.amethystmod.client.cutscene;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.StringVisitable;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * The screen tracks of a scene, drawn over the game (in GUI scale): cinema bars, fades, flashes, titles,
 * subtitles typed out letter by letter, and the skip hint. Also the short black fade that covers a skip.
 */
public final class CutsceneHud {
	private static final PortalPassage PASSAGE = new PortalPassage();

	private CutsceneHud() {
	}

	public static void render(DrawContext context) {
		MinecraftClient client = MinecraftClient.getInstance();
		int w = context.getScaledWindowWidth();
		int h = context.getScaledWindowHeight();
		CutscenePlayer.Session s = CutscenePlayer.session();
		if (s != null && s.def != null) {
			float t = s.frameTime;
			SceneDef def = s.def;
			for (SceneDef.EventCue event : def.events) {
				if ("time_tunnel".equals(event.id())) PASSAGE.render(context, w, h, FinaleClock.passageAge(t, event.at()));
			}
			int bar = 0;
			for (SceneDef.Letterbox l : def.letterbox) {
				bar = Math.max(bar, Math.round(l.size() * h * ramp(t, l.from(), l.to(), l.in(), l.out())));
			}
			if (bar > 0) {
				context.fill(0, 0, w, bar, 0xFF000000);
				context.fill(0, h - bar, w, h, 0xFF000000);
			}
			for (SceneDef.Fade f : def.fades) {
				fill(context, w, h, f.color(), f.alpha() * ramp(t, f.from(), f.to(), f.in(), f.out()));
			}
			for (SceneDef.Title title : def.titles) {
				float a = ramp(t, title.from(), title.to(), title.in(), title.out());
				if (a > 0.02f) {
					title(context, client.textRenderer, w, h, title, a);
				}
			}
			int bottom = h - bar - 8;
			for (SceneDef.Subtitle sub : def.subtitles) {
				float a = ramp(t, sub.from(), sub.to(), 3, sub.out());
				if (a > 0.02f) {
					bottom = subtitle(context, client.textRenderer, w, bottom, sub, t, a) - 6;
				}
			}
			float flash = CutsceneSettings.flashScale();
			for (SceneDef.Flash f : def.flashes) {
				float a;
				if (t < f.at() || t > f.at() + f.in() + f.out()) {
					continue;
				}
				a = t < f.at() + f.in() ? (f.in() <= 0 ? 1 : (t - f.at()) / f.in()) : 1 - (t - f.at() - f.in()) / Math.max(f.out(), 0.001f);
				fill(context, w, h, f.color(), f.alpha() * flash * MathHelper.clamp(a, 0, 1));
			}
			skipHint(context, client.textRenderer, w, h - bar, s);
		}
		int after = CutscenePlayer.afterFade();
		if (after > 0) {
			fill(context, w, h, 0xFF000000, Math.min(1.0f, after / 8.0f));
		}
	}

	/** 0 outside [from, to), rising over {@code in} ticks, falling over the last {@code out} ticks. */
	static float ramp(float t, float from, float to, float in, float out) {
		if (t < from || t >= to) {
			return 0;
		}
		float a = in > 0 ? (t - from) / in : 1;
		float b = out > 0 ? (to - t) / out : 1;
		return MathHelper.clamp(Math.min(a, b), 0, 1);
	}

	private static void fill(DrawContext context, int w, int h, int argb, float alpha) {
		int a = Math.round(((argb >>> 24) & 0xFF) * MathHelper.clamp(alpha, 0, 1));
		if (a > 0) {
			context.fill(0, 0, w, h, (a << 24) | (argb & 0xFFFFFF));
		}
	}

	/** A colour with its alpha times {@code alpha}, never below the text renderer's "opaque" threshold. */
	private static int fade(int argb, float alpha) {
		int a = Math.max(5, Math.round(((argb >>> 24) & 0xFF) * MathHelper.clamp(alpha, 0, 1)));
		return (a << 24) | (argb & 0xFFFFFF);
	}

	private static void title(DrawContext context, TextRenderer font, int w, int h, SceneDef.Title title, float alpha) {
		float scale = title.scale();
		context.getMatrices().push();
		context.getMatrices().translate(w / 2.0f, h / 2.0f, 0);
		context.getMatrices().push();
		context.getMatrices().scale(scale, scale, scale);
		Text main = Text.translatable(title.title());
		context.drawTextWithShadow(font, main, -font.getWidth(main) / 2, -10, fade(title.color(), alpha));
		context.getMatrices().pop();
		if (title.subtitle() != null) {
			float sub = scale / 2.0f;
			context.getMatrices().push();
			context.getMatrices().translate(0, 5 * scale / 2.0f, 0);
			context.getMatrices().scale(sub, sub, sub);
			Text second = Text.translatable(title.subtitle());
			context.drawTextWithShadow(font, second, -font.getWidth(second) / 2, 0, fade(title.subColor(), alpha));
			context.getMatrices().pop();
		}
		context.getMatrices().pop();
	}

	/** Draws one subtitle so its last line ends at {@code bottom}; returns the top of its box. */
	private static int subtitle(DrawContext context, TextRenderer font, int w, int bottom, SceneDef.Subtitle sub, float t, float alpha) {
		String full = Text.translatable(sub.text()).getString();
		int width = Math.min(w - 40, Math.max(160, w * 6 / 10));
		List<String> lines = new ArrayList<>();
		for (StringVisitable line : font.getTextHandler().wrapLines(full, width, Style.EMPTY)) {
			lines.add(line.getString());
		}
		int shown = (int) Math.floor((t - sub.from()) * sub.rate());
		int lineHeight = font.fontHeight + 2;
		boolean speaker = sub.speaker() != null;
		int boxHeight = lines.size() * lineHeight + (speaker ? lineHeight : 0) + 6;
		int top = bottom - boxHeight;
		int boxWidth = 0;
		for (String line : lines) {
			boxWidth = Math.max(boxWidth, font.getWidth(line));
		}
		Text name = speaker ? Text.translatable(sub.speaker()) : null;
		if (name != null) {
			boxWidth = Math.max(boxWidth, font.getWidth(name));
		}
		int left = (w - boxWidth) / 2;
		context.fill(left - 6, top, left + boxWidth + 6, bottom, fade(0x90000000, alpha));
		int y = top + 4;
		if (name != null) {
			context.drawTextWithShadow(font, name, (w - font.getWidth(name)) / 2, y, fade(sub.speakerColor(), alpha));
			y += lineHeight;
		}
		int color = fade(sub.color(), alpha);
		int left0 = shown;
		for (String line : lines) {
			if (left0 <= 0) {
				break;
			}
			int x = (w - font.getWidth(line)) / 2;
			int count = Math.min(left0, line.length());
			if (sub.tremble()) {
				// every letter shivers on its own
				float x0 = x;
				for (int i = 0; i < count; i++) {
					String ch = line.substring(i, i + 1);
					float jx = MathHelper.sin(t * 1.9f + i * 1.7f) * 0.7f;
					float jy = MathHelper.cos(t * 2.3f + i * 2.9f) * 0.7f;
					context.getMatrices().push();
					context.getMatrices().translate(x0 + jx, y + jy, 0);
					context.drawTextWithShadow(font, ch, 0, 0, color);
					context.getMatrices().pop();
					x0 += font.getWidth(ch);
				}
			} else {
				context.drawTextWithShadow(font, line.substring(0, count), x, y, color);
			}
			left0 -= line.length();
			y += lineHeight;
		}
		return top;
	}

	private static void skipHint(DrawContext context, TextRenderer font, int w, int bottom, CutscenePlayer.Session s) {
		if (!s.skippable) {
			return;
		}
		Text text;
		if (s.voted) {
			if (s.needed <= 1) {
				return;
			}
			text = Text.translatable("cutscene.amethystmod.skip_votes", s.votes, s.needed);
		} else if (s.hintTicks > 0 || s.skipHold > 0) {
			text = Text.translatable("cutscene.amethystmod.skip_hint", CutsceneInput.skipKeyName());
		} else {
			return;
		}
		float alpha = s.voted || s.skipHold > 0 ? 1 : Math.min(1, s.hintTicks / 20.0f);
		int x = w - font.getWidth(text) - 10;
		int y = bottom - font.fontHeight - 10;
		context.drawTextWithShadow(font, text, x, y, fade(0xFFDDDDDD, alpha));
		if (s.skipHold > 0 && !s.voted) {
			int full = font.getWidth(text);
			int done = Math.round(full * Math.min(1, s.skipHold / (float) CutscenePlayer.SKIP_HOLD));
			context.fill(x, y + font.fontHeight + 2, x + full, y + font.fontHeight + 3, 0x60FFFFFF);
			context.fill(x, y + font.fontHeight + 2, x + done, y + font.fontHeight + 3, 0xFFE0B0FF);
		}
	}
}
