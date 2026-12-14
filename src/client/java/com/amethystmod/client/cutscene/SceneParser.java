package com.amethystmod.client.cutscene;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads a scene file strictly: every number must be finite, every time inside the scene, every point declared,
 * every field known. A mistake is reported with the file and the field ({@code camera[2].look_at}).
 */
final class SceneParser {
	/** A broken scene file: where and what. */
	static final class SceneException extends Exception {
		final String file;
		final String field;

		SceneException(String file, String field, String message) {
			super(file + ": " + (field.isEmpty() ? "" : field + ": ") + message);
			this.file = file;
			this.field = field;
		}
	}

	/** Points the client knows without the server: the watching player's own eyes. */
	static final String PLAYER_EYE = "player_eye";

	private final String file;
	private int duration;
	private final Set<String> anchors = new LinkedHashSet<>();

	private SceneParser(String file) {
		this.file = file;
	}

	static SceneDef parse(Identifier id, String file, JsonElement root) throws SceneException {
		return new SceneParser(file).read(id, root);
	}

	private SceneException fail(String field, String message) {
		return new SceneException(file, field, message);
	}

	private SceneDef read(Identifier id, JsonElement rootElement) throws SceneException {
		if (rootElement == null || !rootElement.isJsonObject()) {
			throw fail("", "the file must hold one JSON object");
		}
		JsonObject root = rootElement.getAsJsonObject();
		known(root, "", "duration", "anchors", "camera", "view", "hud", "letterbox", "fades", "flashes", "titles", "subtitles", "sounds",
				"shakes", "actors", "events", "skip_hint", "comment");
		double d = number(root, "duration", "duration", null);
		if (d < 1 || d != Math.floor(d)) {
			throw fail("duration", "must be a whole number of ticks, at least 1");
		}
		duration = (int) d;
		JsonArray anchorList = array(root, "anchors", "anchors", true);
		if (anchorList == null) {
			anchors.add("arena");
		} else {
			for (int i = 0; i < anchorList.size(); i++) {
				anchors.add(string(anchorList.get(i), "anchors[" + i + "]"));
			}
			if (anchors.isEmpty()) {
				throw fail("anchors", "name at least one point (e.g. \"arena\")");
			}
		}

		List<SceneDef.CamKey> camera = camera(array(root, "camera", "camera", true));
		List<SceneDef.ViewRange> view = new ArrayList<>();
		forEach(root, "view", (o, p) -> {
			known(o, p, "from", "to", "body", "hand");
			view.add(new SceneDef.ViewRange(time(o, "from", p, null), time(o, "to", p, null), bool(o, "body", p), bool(o, "hand", p)));
		});
		List<SceneDef.Range> hud = new ArrayList<>();
		if (!root.has("hud")) {
			hud.add(new SceneDef.Range(0, duration));
		}
		forEach(root, "hud", (o, p) -> {
			known(o, p, "from", "to");
			hud.add(new SceneDef.Range(time(o, "from", p, null), time(o, "to", p, null)));
		});
		List<SceneDef.Letterbox> letterbox = new ArrayList<>();
		forEach(root, "letterbox", (o, p) -> {
			known(o, p, "from", "to", "size", "in", "out");
			float size = (float) number(o, "size", p + ".size", 0.12);
			if (size < 0 || size > 0.45) {
				throw fail(p + ".size", "must be between 0 and 0.45 (a share of the screen height)");
			}
			letterbox.add(new SceneDef.Letterbox(time(o, "from", p, null), time(o, "to", p, null), size, span(o, "in", p, 10),
					span(o, "out", p, 10)));
		});
		List<SceneDef.Fade> fades = new ArrayList<>();
		forEach(root, "fades", (o, p) -> {
			known(o, p, "from", "to", "color", "alpha", "in", "out");
			fades.add(new SceneDef.Fade(time(o, "from", p, null), time(o, "to", p, null), color(o, "color", p, 0xFF000000),
					unit(o, "alpha", p, 1), span(o, "in", p, 0), span(o, "out", p, 0)));
		});
		List<SceneDef.Flash> flashes = new ArrayList<>();
		forEach(root, "flashes", (o, p) -> {
			known(o, p, "at", "color", "alpha", "in", "out");
			flashes.add(new SceneDef.Flash(time(o, "at", p, null), color(o, "color", p, 0xFFFFFFFF), unit(o, "alpha", p, 1),
					span(o, "in", p, 1), span(o, "out", p, 12)));
		});
		List<SceneDef.Title> titles = new ArrayList<>();
		forEach(root, "titles", (o, p) -> {
			known(o, p, "from", "to", "title", "subtitle", "in", "out", "color", "subtitle_color", "scale");
			titles.add(new SceneDef.Title(time(o, "from", p, null), time(o, "to", p, null), text(o, "title", p, true),
					text(o, "subtitle", p, false), span(o, "in", p, 10), span(o, "out", p, 20), color(o, "color", p, 0xFFAA00AA),
					color(o, "subtitle_color", p, 0xFFFF55FF), (float) number(o, "scale", p + ".scale", 4.0)));
		});
		List<SceneDef.Subtitle> subtitles = new ArrayList<>();
		forEach(root, "subtitles", (o, p) -> {
			known(o, p, "from", "to", "speaker", "text", "rate", "color", "speaker_color", "style", "out");
			String style = o.has("style") ? string(o.get("style"), p + ".style") : "plain";
			if (!style.equals("plain") && !style.equals("tremble")) {
				throw fail(p + ".style", "plain or tremble");
			}
			float rate = (float) number(o, "rate", p + ".rate", 1.0);
			if (rate <= 0) {
				throw fail(p + ".rate", "letters per tick, above 0");
			}
			subtitles.add(new SceneDef.Subtitle(time(o, "from", p, null), time(o, "to", p, null), text(o, "speaker", p, false),
					text(o, "text", p, true), rate, color(o, "color", p, 0xFFFFFFFF), color(o, "speaker_color", p, 0xFFFFAA00),
					style.equals("tremble"), span(o, "out", p, 8)));
		});
		List<SceneDef.SoundCue> sounds = new ArrayList<>();
		forEach(root, "sounds", (o, p) -> {
			known(o, p, "at", "sound", "volume", "pitch", "anchor", "offset", "category");
			Identifier sound = Identifier.tryParse(string(need(o, "sound", p), p + ".sound"));
			if (sound == null) {
				throw fail(p + ".sound", "not a valid sound id");
			}
			String anchor = o.has("anchor") ? point(string(o.get("anchor"), p + ".anchor"), p + ".anchor") : null;
			SoundCategory category = SoundCategory.MASTER;
			if (o.has("category")) {
				String name = string(o.get("category"), p + ".category");
				category = null;
				for (SoundCategory c : SoundCategory.values()) {
					if (c.getName().equals(name)) {
						category = c;
					}
				}
				if (category == null) {
					throw fail(p + ".category", "unknown sound category '" + name + "'");
				}
			}
			sounds.add(new SceneDef.SoundCue(time(o, "at", p, null), sound, (float) number(o, "volume", p + ".volume", 1.0),
					(float) number(o, "pitch", p + ".pitch", 1.0), anchor, vec(o, "offset", p, Vec3d.ZERO), category));
		});
		List<SceneDef.ShakeCue> shakes = new ArrayList<>();
		forEach(root, "shakes", (o, p) -> {
			known(o, p, "at", "strength", "ticks");
			shakes.add(new SceneDef.ShakeCue(time(o, "at", p, null), (float) number(o, "strength", p + ".strength", null),
					(int) span(o, "ticks", p, 8)));
		});
		List<SceneDef.ActorTrack> actors = new ArrayList<>();
		forEach(root, "actors", (o, p) -> actors.add(actor(o, p)));
		List<SceneDef.EventCue> events = new ArrayList<>();
		forEach(root, "events", (o, p) -> {
			known(o, p, "id", "at", "to", "anchor", "offset", "yaw", "params");
			float at = time(o, "at", p, null);
			float to = o.has("to") ? time(o, "to", p, null) : at;
			if (to < at) {
				throw fail(p + ".to", "ends before it starts");
			}
			JsonObject params = o.has("params") ? object(o.get("params"), p + ".params") : new JsonObject();
			events.add(new SceneDef.EventCue(string(need(o, "id", p), p + ".id"), at, to,
					point(o.has("anchor") ? string(o.get("anchor"), p + ".anchor") : first(), p + ".anchor"), vec(o, "offset", p, Vec3d.ZERO),
					(float) number(o, "yaw", p + ".yaw", 0.0), params));
		});
		boolean skipHint = !root.has("skip_hint") || Boolean.TRUE.equals(bool(root, "skip_hint", ""));
		return new SceneDef(id, file, duration, Set.copyOf(anchors), camera, view, hud, letterbox, fades, flashes, titles, subtitles, sounds,
				shakes, actors, events, skipHint);
	}

	private List<SceneDef.CamKey> camera(@Nullable JsonArray keys) throws SceneException {
		List<SceneDef.CamKey> list = new ArrayList<>();
		if (keys == null) {
			return list;
		}
		String anchor = first();
		float last = -1;
		for (int i = 0; i < keys.size(); i++) {
			String p = "camera[" + i + "]";
			JsonObject o = object(keys.get(i), p);
			known(o, p, "t", "anchor", "pos", "height", "look_at", "look_anchor", "rot", "fov", "roll", "curve", "ease", "cut", "player");
			float t = time(o, "t", p, null);
			if (t < last) {
				throw fail(p + ".t", "keys must go in time order (" + t + " comes after " + last + ")");
			}
			last = t;
			boolean player = Boolean.TRUE.equals(bool(o, "player", p));
			if (o.has("anchor")) {
				anchor = point(string(o.get("anchor"), p + ".anchor"), p + ".anchor");
			}
			Vec3d pos = Vec3d.ZERO;
			boolean look = false;
			Vec3d lookAt = Vec3d.ZERO;
			String lookAnchor = anchor;
			float yaw = 0, pitch = 0;
			if (!player) {
				pos = vec(o, "pos", p, null);
				if (o.has("look_at") == o.has("rot")) {
					throw fail(p, "give either look_at [x, y, z] or rot [yaw, pitch]");
				}
				if (o.has("look_at")) {
					look = true;
					lookAt = vec(o, "look_at", p, null);
					if (o.has("look_anchor")) {
						lookAnchor = point(string(o.get("look_anchor"), p + ".look_anchor"), p + ".look_anchor");
					}
				} else {
					double[] rot = numbers(o.get("rot"), p + ".rot", 2);
					yaw = (float) rot[0];
					pitch = (float) rot[1];
					if (pitch < -90 || pitch > 90) {
						throw fail(p + ".rot", "pitch must be between -90 (up) and 90 (down)");
					}
				}
			} else if (o.has("pos") || o.has("look_at") || o.has("rot")) {
				throw fail(p, "a player key takes the player's own view: no pos, look_at or rot");
			}
			Float fov = null;
			if (o.has("fov")) {
				double f = number(o, "fov", p + ".fov", null);
				if (f < 5 || f > 170) {
					throw fail(p + ".fov", "between 5 and 170 degrees");
				}
				fov = (float) f;
			}
			SceneDef.Curve curve = SceneDef.Curve.SMOOTH;
			if (o.has("curve")) {
				curve = switch (string(o.get("curve"), p + ".curve")) {
					case "smooth" -> SceneDef.Curve.SMOOTH;
					case "linear" -> SceneDef.Curve.LINEAR;
					case "hold" -> SceneDef.Curve.HOLD;
					default -> throw fail(p + ".curve", "smooth, linear or hold");
				};
			}
			SceneDef.Ease ease = SceneDef.Ease.NONE;
			if (o.has("ease")) {
				ease = switch (string(o.get("ease"), p + ".ease")) {
					case "none" -> SceneDef.Ease.NONE;
					case "in" -> SceneDef.Ease.IN;
					case "out" -> SceneDef.Ease.OUT;
					case "in_out" -> SceneDef.Ease.IN_OUT;
					default -> throw fail(p + ".ease", "none, in, out or in_out");
				};
			}
			list.add(new SceneDef.CamKey(t, anchor, pos, (float) number(o, "height", p + ".height", 0.0), look, lookAt, lookAnchor, yaw,
					pitch, fov, (float) number(o, "roll", p + ".roll", 0.0), curve, ease, Boolean.TRUE.equals(bool(o, "cut", p)), player));
		}
		return list;
	}

	private SceneDef.ActorTrack actor(JsonObject o, String p) throws SceneException {
		known(o, p, "id", "actor", "variant", "clip", "anchor", "from", "to", "offset", "yaw", "scale", "loop", "keys");
		String role = string(need(o, "actor", p), p + ".actor");
		String id = o.has("id") ? string(o.get("id"), p + ".id") : role;
		if (id.contains(".")) {
			throw fail(p + ".id", "no dots in an actor id (its points are named <id>.<point>)");
		}
		float from = time(o, "from", p, null);
		float to = time(o, "to", p, null);
		if (to < from) {
			throw fail(p + ".to", "ends before it starts");
		}
		float scale = (float) number(o, "scale", p + ".scale", 1.0);
		if (scale <= 0) {
			throw fail(p + ".scale", "must be above 0");
		}
		List<SceneDef.ActorKey> keys = new ArrayList<>();
		JsonArray list = array(o, "keys", p + ".keys", true);
		if (list != null) {
			float last = -1;
			for (int i = 0; i < list.size(); i++) {
				String kp = p + ".keys[" + i + "]";
				JsonObject k = object(list.get(i), kp);
				known(k, kp, "t", "offset", "yaw");
				float t = (float) number(k, "t", kp + ".t", null);
				if (t < 0 || t > to - from) {
					throw fail(kp + ".t", "ticks from the track's start, between 0 and " + (to - from));
				}
				if (t < last) {
					throw fail(kp + ".t", "keys must go in time order");
				}
				last = t;
				keys.add(new SceneDef.ActorKey(t, vec(k, "offset", kp, null), (float) number(k, "yaw", kp + ".yaw", 0.0)));
			}
		}
		return new SceneDef.ActorTrack(id, role, o.has("variant") ? string(o.get("variant"), p + ".variant") : "",
				o.has("clip") ? string(o.get("clip"), p + ".clip") : "", point(o.has("anchor") ? string(o.get("anchor"), p + ".anchor") : first(),
				p + ".anchor"), from, to, vec(o, "offset", p, Vec3d.ZERO), (float) number(o, "yaw", p + ".yaw", 0.0), scale,
				Boolean.TRUE.equals(bool(o, "loop", p)), keys);
	}

	// ---- small readers ----------------------------------------------------------------------------

	@FunctionalInterface
	private interface Each {
		void accept(JsonObject o, String path) throws SceneException;
	}

	private void forEach(JsonObject root, String key, Each each) throws SceneException {
		JsonArray list = array(root, key, key, true);
		if (list == null) {
			return;
		}
		for (int i = 0; i < list.size(); i++) {
			String p = key + "[" + i + "]";
			each.accept(object(list.get(i), p), p);
		}
	}

	private String first() {
		return anchors.iterator().next();
	}

	/** A point name: declared, the player's eyes, or an actor's point ({@code ricardo.hand}). */
	private String point(String name, String field) throws SceneException {
		if (anchors.contains(name) || name.equals(PLAYER_EYE) || name.indexOf('.') > 0) {
			return name;
		}
		throw fail(field, "unknown point '" + name + "': declare it in \"anchors\" " + anchors
				+ ", or use player_eye or an actor point like ricardo.hand");
	}

	private void known(JsonObject o, String path, String... keys) throws SceneException {
		outer:
		for (Map.Entry<String, JsonElement> e : o.entrySet()) {
			for (String k : keys) {
				if (k.equals(e.getKey())) {
					continue outer;
				}
			}
			throw fail(path.isEmpty() ? e.getKey() : path + "." + e.getKey(), "unknown field (known: " + String.join(", ", keys) + ")");
		}
	}

	private JsonElement need(JsonObject o, String key, String path) throws SceneException {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull()) {
			throw fail(path + "." + key, "missing");
		}
		return e;
	}

	private JsonObject object(JsonElement e, String path) throws SceneException {
		if (e == null || !e.isJsonObject()) {
			throw fail(path, "expected an object { ... }");
		}
		return e.getAsJsonObject();
	}

	@Nullable
	private JsonArray array(JsonObject o, String key, String path, boolean optional) throws SceneException {
		JsonElement e = o.get(key);
		if (e == null && optional) {
			return null;
		}
		if (e == null || !e.isJsonArray()) {
			throw fail(path, "expected a list [ ... ]");
		}
		return e.getAsJsonArray();
	}

	private String string(JsonElement e, String path) throws SceneException {
		if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
			throw fail(path, "expected text in quotes");
		}
		return e.getAsString();
	}

	@Nullable
	private Boolean bool(JsonObject o, String key, String path) throws SceneException {
		JsonElement e = o.get(key);
		if (e == null) {
			return null;
		}
		if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) {
			throw fail(path.isEmpty() ? key : path + "." + key, "expected true or false");
		}
		return e.getAsBoolean();
	}

	private double number(JsonObject o, String key, String path, @Nullable Double fallback) throws SceneException {
		JsonElement e = o.get(key);
		if (e == null) {
			if (fallback == null) {
				throw fail(path, "missing");
			}
			return fallback;
		}
		return number(e, path);
	}

	private double number(JsonElement e, String path) throws SceneException {
		if (!(e instanceof JsonPrimitive prim) || !prim.isNumber()) {
			throw fail(path, "expected a number");
		}
		double v = prim.getAsDouble();
		if (!Double.isFinite(v)) {
			throw fail(path, "not a finite number");
		}
		return v;
	}

	private double[] numbers(JsonElement e, String path, int count) throws SceneException {
		if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() != count) {
			throw fail(path, "expected " + count + " numbers in [ ]");
		}
		double[] out = new double[count];
		for (int i = 0; i < count; i++) {
			out[i] = number(e.getAsJsonArray().get(i), path + "[" + i + "]");
		}
		return out;
	}

	private Vec3d vec(JsonObject o, String key, String path, @Nullable Vec3d fallback) throws SceneException {
		JsonElement e = o.get(key);
		if (e == null) {
			if (fallback == null) {
				throw fail(path + "." + key, "missing");
			}
			return fallback;
		}
		double[] v = numbers(e, path + "." + key, 3);
		return new Vec3d(v[0], v[1], v[2]);
	}

	/** A tick inside the scene (0 to duration). */
	private float time(JsonObject o, String key, String path, @Nullable Double fallback) throws SceneException {
		double t = number(o, key, path + "." + key, fallback);
		if (t < 0 || t > duration) {
			throw fail(path + "." + key, "tick " + t + " is outside the scene (0 to " + duration + ")");
		}
		return (float) t;
	}

	/** A length in ticks, 0 or more. */
	private float span(JsonObject o, String key, String path, double fallback) throws SceneException {
		double t = number(o, key, path + "." + key, fallback);
		if (t < 0) {
			throw fail(path + "." + key, "cannot be negative");
		}
		return (float) t;
	}

	private float unit(JsonObject o, String key, String path, double fallback) throws SceneException {
		double v = number(o, key, path + "." + key, fallback);
		if (v < 0 || v > 1) {
			throw fail(path + "." + key, "between 0 and 1");
		}
		return (float) v;
	}

	/** A translation key (or plain text, shown as is when the key has no translation). */
	@Nullable
	private String text(JsonObject o, String key, String path, boolean required) throws SceneException {
		if (!o.has(key)) {
			if (required) {
				throw fail(path + "." + key, "missing");
			}
			return null;
		}
		return string(o.get(key), path + "." + key);
	}

	private int color(JsonObject o, String key, String path, int fallback) throws SceneException {
		if (!o.has(key)) {
			return fallback;
		}
		String s = string(o.get(key), path + "." + key);
		Integer c = parseColor(s);
		if (c == null) {
			throw fail(path + "." + key, "expected \"#RRGGBB\" or \"#AARRGGBB\"");
		}
		return c;
	}

	/** "#RRGGBB" (opaque) or "#AARRGGBB" as ARGB, or null. */
	@Nullable
	static Integer parseColor(String s) {
		if (s == null || !s.startsWith("#") || (s.length() != 7 && s.length() != 9)) {
			return null;
		}
		try {
			long v = Long.parseLong(s.substring(1).toLowerCase(Locale.ROOT), 16);
			return s.length() == 7 ? (int) (0xFF000000L | v) : (int) v;
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
