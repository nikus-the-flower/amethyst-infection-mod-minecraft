package com.amethystmod.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.math.Direction;
import org.jetbrains.annotations.Nullable;
import net.minecraft.client.model.ModelData;
import net.minecraft.client.model.ModelPartBuilder;
import net.minecraft.client.model.ModelPartData;
import net.minecraft.client.model.ModelTransform;
import net.minecraft.client.model.TexturedModelData;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A cuboid model description loaded from assets/amethystmod/geo/NAME.json (exported by tools/geo.py). */
public final class GeoDef {
	public record Cube(float ox, float oy, float oz, int w, int h, int d, int u, int v) {
	}

	public record Part(String name, String parent, float px, float py, float pz,
					   float rx, float ry, float rz, List<Cube> cubes) {
	}

	public final String name;
	public final int texW;
	public final int texH;
	public final String anim;
	public final List<Part> parts;
	public final Map<String, Part> byName = new HashMap<>();

	private GeoDef(String name, int texW, int texH, String anim, List<Part> parts) {
		this.name = name;
		this.texW = texW;
		this.texH = texH;
		this.anim = anim;
		this.parts = parts;
		for (Part p : parts) {
			byName.put(p.name(), p);
		}
	}

	public static GeoDef load(String name) {
		String path = "/assets/amethystmod/geo/" + name + ".json";
		try (InputStream in = GeoDef.class.getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Missing model " + path);
			}
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonArray tex = root.getAsJsonArray("texture");
			List<Part> parts = new ArrayList<>();
			for (JsonElement pe : root.getAsJsonArray("parts")) {
				JsonObject p = pe.getAsJsonObject();
				float[] pivot = floats(p.getAsJsonArray("pivot"));
				float[] rot = floats(p.getAsJsonArray("rot"));
				List<Cube> cubes = new ArrayList<>();
				for (JsonElement ce : p.getAsJsonArray("cubes")) {
					JsonObject c = ce.getAsJsonObject();
					float[] o = floats(c.getAsJsonArray("o"));
					float[] s = floats(c.getAsJsonArray("s"));
					float[] uv = floats(c.getAsJsonArray("uv"));
					cubes.add(new Cube(o[0], o[1], o[2], (int) s[0], (int) s[1], (int) s[2], (int) uv[0], (int) uv[1]));
				}
				String parent = p.get("parent").isJsonNull() ? null : p.get("parent").getAsString();
				parts.add(new Part(p.get("name").getAsString(), parent, pivot[0], pivot[1], pivot[2],
						(float) Math.toRadians(rot[0]), (float) Math.toRadians(rot[1]), (float) Math.toRadians(rot[2]), cubes));
			}
			return new GeoDef(name, tex.get(0).getAsInt(), tex.get(1).getAsInt(), root.get("anim").getAsString(), parts);
		} catch (IOException e) {
			throw new IllegalStateException("Cannot read model " + path, e);
		}
	}

	private static float[] floats(JsonArray array) {
		float[] out = new float[array.size()];
		for (int i = 0; i < out.length; i++) {
			out[i] = array.get(i).getAsFloat();
		}
		return out;
	}

	/**
	 * The model, without the faces that can never be seen: a face pressed against (or buried in) another
	 * cube of the same part. Parts move apart in animations, so only cubes of one part hide each other.
	 */
	public TexturedModelData toModelData() {
		return build(null);
	}

	/**
	 * The glow layer of the model: as {@link #toModelData()}, and also without the faces whose patch of the
	 * glow texture is fully transparent (they would be drawn a second time for nothing).
	 */
	public TexturedModelData toGlowModelData(NativeImage glow) {
		return build(glow);
	}

	/**
	 * Parts that cast no shadow, by model: light and small floating pieces whose shadow nobody would miss.
	 * A model listed here gets a shadow model ({@link #toShadowModelData()}).
	 */
	private static final Map<String, java.util.regex.Pattern> SHADOWLESS = Map.of(
			"amethyst_heart", java.util.regex.Pattern.compile("^(rune_|ring_shard_|ring2_shard_|node_\\d|weak2_\\d|weak3_\\d).*"),
			// Amitariel's forms are 150-230 cubes: the shards circling him, the ribbon and the halo cast none
			"amitariel", java.util.regex.Pattern.compile("^(orbit|tassel).*"),
			"amitariel_p2", java.util.regex.Pattern.compile("^(orbit|tassel|halo).*"));
	/** Cubes thinner than this (in pixels) are seams and lines of light: no shadow. */
	private static final float SHADOW_MIN = 1.5f;

	public boolean hasShadowModel() {
		return SHADOWLESS.containsKey(name);
	}

	/**
	 * A coarse copy of the model for a shader pack's shadow map, with the same parts (so it takes the same
	 * pose): no light or small floating pieces, no thin cubes, and each row of the body's segments merged
	 * into one block. The shadow map is far coarser than the screen, so the shadow looks the same.
	 */
	public TexturedModelData toShadowModelData() {
		java.util.regex.Pattern drop = SHADOWLESS.get(name);
		ModelData data = new ModelData();
		Map<String, ModelPartData> built = new HashMap<>();
		for (Part p : parts) {
			ModelPartData parent = p.parent() == null ? data.getRoot() : built.get(p.parent());
			ModelPartBuilder builder = ModelPartBuilder.create();
			if (drop == null || !drop.matcher(p.name()).matches()) {
				for (Cube c : merged(p.cubes())) {
					builder.uv(c.u(), c.v()).cuboid(c.ox(), c.oy(), c.oz(), c.w(), c.h(), c.d(), new Dilation(0.0f));
				}
			}
			built.put(p.name(), parent.addChild(p.name(), builder,
					ModelTransform.of(p.px(), p.py(), p.pz(), p.rx(), p.ry(), p.rz())));
		}
		return TexturedModelData.of(data, texW, texH);
	}

	/** Thick cubes, those of one height that touch side by side (along x) joined into one. */
	private static List<Cube> merged(List<Cube> cubes) {
		List<Cube> thick = new ArrayList<>();
		for (Cube c : cubes) {
			if (Math.min(c.w(), Math.min(c.h(), c.d())) >= SHADOW_MIN) {
				thick.add(c);
			}
		}
		thick.sort((a, b) -> a.oy() != b.oy() ? Float.compare(a.oy(), b.oy())
				: a.h() != b.h() ? Integer.compare(a.h(), b.h()) : Float.compare(a.ox(), b.ox()));
		List<Cube> out = new ArrayList<>();
		Cube run = null;
		for (Cube c : thick) {
			if (run != null && run.oy() == c.oy() && run.h() == c.h() && Math.abs(run.ox() + run.w() - c.ox()) < EPS) {
				float z0 = Math.min(run.oz(), c.oz());
				float z1 = Math.max(run.oz() + run.d(), c.oz() + c.d());
				run = new Cube(run.ox(), run.oy(), z0, run.w() + c.w(), run.h(), Math.round(z1 - z0), run.u(), run.v());
			} else {
				if (run != null) {
					out.add(run);
				}
				run = c;
			}
		}
		if (run != null) {
			out.add(run);
		}
		return out;
	}

	/** The parts of a model built from this definition, in the order of {@link #parts}. */
	public ModelPart[] resolve(ModelPart root) {
		ModelPart[] out = new ModelPart[parts.size()];
		for (int i = 0; i < out.length; i++) {
			java.util.ArrayDeque<String> chain = new java.util.ArrayDeque<>();
			for (Part cur = parts.get(i); cur != null; cur = cur.parent() == null ? null : byName.get(cur.parent())) {
				chain.addFirst(cur.name());
			}
			ModelPart found = root;
			for (String n : chain) {
				found = found.getChild(n);
			}
			out[i] = found;
		}
		return out;
	}

	private TexturedModelData build(@Nullable NativeImage glow) {
		ModelData data = new ModelData();
		Map<String, ModelPartData> built = new HashMap<>();
		for (Part p : parts) {
			ModelPartData parent = p.parent() == null ? data.getRoot() : built.get(p.parent());
			ModelPartBuilder builder = ModelPartBuilder.create();
			for (Cube c : p.cubes()) {
				EnumSet<Direction> faces = EnumSet.noneOf(Direction.class);
				for (Direction dir : DIRECTIONS) {
					if (!hidden(p, c, dir) && (glow == null || glows(c, dir, glow))) {
						faces.add(dir);
					}
				}
				if (faces.size() == 6) {
					builder.uv(c.u(), c.v()).cuboid(c.ox(), c.oy(), c.oz(), c.w(), c.h(), c.d(), new Dilation(0.0f));
				} else if (!faces.isEmpty()) {
					builder.uv(c.u(), c.v()).cuboid(c.ox(), c.oy(), c.oz(), c.w(), c.h(), c.d(), faces);
				}
			}
			built.put(p.name(), parent.addChild(p.name(), builder,
					ModelTransform.of(p.px(), p.py(), p.pz(), p.rx(), p.ry(), p.rz())));
		}
		return TexturedModelData.of(data, texW, texH);
	}

	private static final Direction[] DIRECTIONS = Direction.values();
	private static final float EPS = 1.0e-4f;

	private static float[] min(Cube c) {
		return new float[]{c.ox(), c.oy(), c.oz()};
	}

	private static float[] max(Cube c) {
		return new float[]{c.ox() + c.w(), c.oy() + c.h(), c.oz() + c.d()};
	}

	private static boolean flat(Cube c) {
		return c.w() <= 0 || c.h() <= 0 || c.d() <= 0;
	}

	/**
	 * Whether the face is fully covered by other cubes of the part (cubes that reach past the face's plane,
	 * so there is solid crystal right in front of it). Flat cubes neither hide nor get hidden.
	 */
	private static boolean hidden(Part part, Cube cube, Direction dir) {
		if (flat(cube)) {
			return false;
		}
		int a = dir.getAxis().ordinal();
		int b = (a + 1) % 3;
		int c = (a + 2) % 3;
		boolean positive = dir.getDirection() == Direction.AxisDirection.POSITIVE;
		float[] lo = min(cube);
		float[] hi = max(cube);
		float plane = positive ? hi[a] : lo[a];
		List<float[]> cover = new ArrayList<>();
		for (Cube other : part.cubes()) {
			if (other == cube || flat(other)) {
				continue;
			}
			float[] olo = min(other);
			float[] ohi = max(other);
			boolean across = positive ? olo[a] <= plane + EPS && ohi[a] > plane + EPS
					: olo[a] < plane - EPS && ohi[a] >= plane - EPS;
			if (!across) {
				continue;
			}
			float b0 = Math.max(lo[b], olo[b]);
			float b1 = Math.min(hi[b], ohi[b]);
			float c0 = Math.max(lo[c], olo[c]);
			float c1 = Math.min(hi[c], ohi[c]);
			if (b1 - b0 > EPS && c1 - c0 > EPS) {
				cover.add(new float[]{b0, b1, c0, c1});
			}
		}
		return !cover.isEmpty() && covered(lo[b], hi[b], lo[c], hi[c], cover);
	}

	/** Whether the rectangles together cover the whole face (checked on the grid their edges make). */
	private static boolean covered(float b0, float b1, float c0, float c1, List<float[]> rects) {
		float[] bs = edges(b0, b1, rects, 0);
		float[] cs = edges(c0, c1, rects, 2);
		for (int i = 0; i + 1 < bs.length; i++) {
			if (bs[i + 1] - bs[i] <= EPS) {
				continue;
			}
			float mb = (bs[i] + bs[i + 1]) * 0.5f;
			for (int j = 0; j + 1 < cs.length; j++) {
				if (cs[j + 1] - cs[j] <= EPS) {
					continue;
				}
				float mc = (cs[j] + cs[j + 1]) * 0.5f;
				boolean in = false;
				for (float[] r : rects) {
					if (mb > r[0] && mb < r[1] && mc > r[2] && mc < r[3]) {
						in = true;
						break;
					}
				}
				if (!in) {
					return false;
				}
			}
		}
		return true;
	}

	private static float[] edges(float from, float to, List<float[]> rects, int index) {
		float[] out = new float[2 + rects.size() * 2];
		int n = 0;
		out[n++] = from;
		out[n++] = to;
		for (float[] r : rects) {
			out[n++] = r[index];
			out[n++] = r[index + 1];
		}
		Arrays.sort(out);
		return out;
	}

	/** Whether any pixel of the face's patch of the glow texture is not fully transparent. */
	private boolean glows(Cube cube, Direction dir, NativeImage glow) {
		float u = cube.u();
		float v = cube.v();
		float w = cube.w();
		float h = cube.h();
		float d = cube.d();
		// the layout of ModelPart.Cuboid: a strip of side faces under the top and bottom faces
		float l = u;
		float m = u + d;
		float n = u + d + w;
		float o = u + d + w + w;
		float p = u + d + w + d;
		float q = u + d + w + d + w;
		float r = v;
		float s = v + d;
		float t = v + d + h;
		float[] box = switch (dir) {
			case DOWN -> new float[]{m, n, r, s};
			case UP -> new float[]{n, o, r, s};
			case WEST -> new float[]{l, m, s, t};
			case NORTH -> new float[]{m, n, s, t};
			case EAST -> new float[]{n, p, s, t};
			case SOUTH -> new float[]{p, q, s, t};
		};
		float sx = glow.getWidth() / (float) texW;
		float sy = glow.getHeight() / (float) texH;
		int x0 = Math.max(0, (int) Math.floor(box[0] * sx + EPS));
		int x1 = Math.min(glow.getWidth(), (int) Math.ceil(box[1] * sx - EPS));
		int y0 = Math.max(0, (int) Math.floor(box[2] * sy + EPS));
		int y1 = Math.min(glow.getHeight(), (int) Math.ceil(box[3] * sy - EPS));
		for (int y = y0; y < y1; y++) {
			for (int x = x0; x < x1; x++) {
				if ((glow.getColor(x, y) >>> 24) != 0) {
					return true;
				}
			}
		}
		return false;
	}
}
