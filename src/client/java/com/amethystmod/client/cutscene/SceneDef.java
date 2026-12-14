package com.amethystmod.client.cutscene;

import com.google.gson.JsonObject;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Set;

/**
 * A scene file, read and checked ({@link SceneParser}). Times are ticks (fractions allowed), positions blocks,
 * angles degrees. The format is described in {@code docs/cutscenes.md}.
 */
final class SceneDef {
	enum Curve {SMOOTH, LINEAR, HOLD}

	enum Ease {
		NONE, IN, OUT, IN_OUT;

		float apply(float u) {
			return switch (this) {
				case NONE -> u;
				case IN -> u * u * u;
				case OUT -> 1 - (1 - u) * (1 - u) * (1 - u);
				case IN_OUT -> u * u * (3 - 2 * u);
			};
		}
	}

	/** One camera key. Either {@code lookAt} (a point to look at) or {@code yaw}/{@code pitch} is used. */
	record CamKey(float t, String anchor, Vec3d pos, float height, boolean look, Vec3d lookAt, String lookAnchor, float yaw,
				  float pitch, Float fov, float roll, Curve curve, Ease ease, boolean cut, boolean player) {
	}

	record ViewRange(float from, float to, Boolean body, Boolean hand) {
	}

	record Range(float from, float to) {
	}

	record Letterbox(float from, float to, float size, float in, float out) {
	}

	record Fade(float from, float to, int color, float alpha, float in, float out) {
	}

	record Flash(float at, int color, float alpha, float in, float out) {
	}

	record Title(float from, float to, String title, String subtitle, float in, float out, int color, int subColor, float scale) {
	}

	record Subtitle(float from, float to, String speaker, String text, float rate, int color, int speakerColor, boolean tremble,
					float out) {
	}

	record SoundCue(float at, Identifier sound, float volume, float pitch, String anchor, Vec3d offset, SoundCategory category) {
	}

	record ShakeCue(float at, float strength, int ticks) {
	}

	record ActorKey(float t, Vec3d offset, float yaw) {
	}

	record ActorTrack(String id, String role, String variant, String clip, String anchor, float from, float to, Vec3d offset,
					  float yaw, float scale, boolean loop, List<ActorKey> keys) {
	}

	record EventCue(String id, float at, float to, String anchor, Vec3d offset, float yaw, JsonObject params) {
	}

	final Identifier id;
	final String file;
	final int duration;
	/** The session points the scene needs (the server must send them all). */
	final Set<String> anchors;
	final List<CamKey> camera;
	final List<ViewRange> view;
	/** Ranges with the HUD hidden. */
	final List<Range> hideHud;
	final List<Letterbox> letterbox;
	final List<Fade> fades;
	final List<Flash> flashes;
	final List<Title> titles;
	final List<Subtitle> subtitles;
	final List<SoundCue> sounds;
	final List<ShakeCue> shakes;
	final List<ActorTrack> actors;
	final List<EventCue> events;
	final boolean skipHint;

	SceneDef(Identifier id, String file, int duration, Set<String> anchors, List<CamKey> camera, List<ViewRange> view, List<Range> hideHud,
			 List<Letterbox> letterbox, List<Fade> fades, List<Flash> flashes, List<Title> titles, List<Subtitle> subtitles,
			 List<SoundCue> sounds, List<ShakeCue> shakes, List<ActorTrack> actors, List<EventCue> events, boolean skipHint) {
		this.id = id;
		this.file = file;
		this.duration = duration;
		this.anchors = anchors;
		this.camera = camera;
		this.view = view;
		this.hideHud = hideHud;
		this.letterbox = letterbox;
		this.fades = fades;
		this.flashes = flashes;
		this.titles = titles;
		this.subtitles = subtitles;
		this.sounds = sounds;
		this.shakes = shakes;
		this.actors = actors;
		this.events = events;
		this.skipHint = skipHint;
	}
}
