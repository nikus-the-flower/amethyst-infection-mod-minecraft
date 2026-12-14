package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import com.amethystmod.client.GeoDef;
import com.google.gson.Gson;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Vector3f;
import net.minecraft.util.math.RotationAxis;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Absolute local transforms at 20 Hz. Seeking never depends on the previous frame. */
final class FinaleActor implements CutsceneActorRenderer {
	private record Track(ModelPart part, float[] frames) {
		void sample(float progress) {
			float t = progress * (frames.length / 6 - 1);
			int i = Math.min((int)t, frames.length / 6 - 2);
			float f = t - i;
			i *= 6;
			part.setPivot(at(i, f), at(i+1, f), at(i+2, f));
			part.setAngles(at(i+3, f), at(i+4, f), at(i+5, f));
		}

		private float at(int i, float f) {
			return frames[i] + (frames[i+6] - frames[i]) * f;
		}
	}

	private final String name;
	private final float scale;
	private final boolean giant;
	private final boolean heart;
	private final Identifier solid;
	private final Identifier glow;
	private final Map<String, Track[]> clips = new HashMap<>();
	private final Map<String, ModelPart> nodes = new HashMap<>();
	private ModelPart root;
	private ModelPart[] parts;
	private final java.util.List<ModelPart> torso = new java.util.ArrayList<>();
	private static final String[] DORSAL={"facet_91","facet_92","facet_118","facet_119","facet_103","facet_104","facet_106"};

	static void register() {
		CutsceneActors.register("heart", null, new FinaleActor("scene_heart_v", 4, false));
		CutsceneActors.register("giant", "apotheosis", new FinaleActor("scene_apotheosis", 9, true));
		CutsceneActors.register("ricardo", null, new FinaleActor("scene_ricardo_1", .5f, false));
	}

	private FinaleActor(String name, float scale, boolean giant) {
		this.name = name;
		this.scale = scale;
		this.giant = giant;
		this.heart = name.equals("scene_heart_v");
		String path = "textures/entity/" + name;
		solid = Identifier.of(AmethystMod.MOD_ID, path + ".png");
		glow = Identifier.of(AmethystMod.MOD_ID, path + "_glow.png");
	}

	private void load() {
		GeoDef def = GeoDef.load(name);
		ModelPart model = def.toModelData().createModel();
		parts = def.resolve(model);
		for (int i = 0; i < parts.length; i++) {
			var part=def.parts.get(i);
			nodes.put(part.name(),parts[i]);
			if (giant && "mantle".equals(part.parent()) && !part.name().startsWith("arm_")) torso.add(parts[i]);
		}
		if (heart) {
			root = model;
			return;
		}
		String path = "/assets/amethystmod/anim/" + name + ".json";
		try (var reader = new InputStreamReader(Objects.requireNonNull(
				FinaleActor.class.getResourceAsStream(path), path), StandardCharsets.UTF_8)) {
			var type = new com.google.gson.reflect.TypeToken<Map<String, Map<String, float[]>>>() {};
			Map<String, Map<String, float[]>> data = new Gson().fromJson(reader, type.getType());
			data.forEach((clip, curves) -> clips.put(clip, curves.entrySet().stream()
					.map(e -> new Track(Objects.requireNonNull(nodes.get(e.getKey()), e.getKey()), e.getValue()))
					.toArray(Track[]::new)));
		} catch (IOException e) {
			throw new IllegalStateException(path, e);
		}
		root = model;
	}

	private void pose(ActorFrame a) {
		if (root == null) load();
		for (ModelPart p : parts) {
			p.resetTransform();
			p.xScale = p.yScale = p.zScale = 1;
			p.visible=true;
			p.hidden=false;
		}
		if (heart) {
			double t = FinaleClock.score(a.localTime);
			nodes.get("facet_46").yaw += (float)(t*.014 + .8*smooth((t-47)/25));
			return;
		}
		Track[] tracks = clips.getOrDefault(a.clip, clips.get("idle"));
		double film=a.localTime+260;
		boolean rising=giant && a.clip.equals("emerge") && film<670;
		float progress=rising?blend(.62,a.progress,FinaleClock.ease(film,540,666)):a.progress;
		for (Track track : tracks) track.sample(progress);
		if(rising) awaken(film);
	}

	private static void grow(ModelPart part, double u) {
		part.visible = u > .001;
		part.xScale = part.yScale = part.zScale = (float)Math.max(.001,u);
	}

	private static float blend(double start, double end, double f) {
		return (float)(start + (end-start)*f);
	}

	private void awaken(double t) {
		double lift=FinaleClock.ease(t,530,664), release=FinaleClock.ease(t,550,667);
		double push=FinaleClock.ease(t,541,620), strain=FinaleClock.ease(t,509,540);
		ModelPart mantle=nodes.get("mantle"), base=nodes.get("root");
		base.pivotY=blend(24,base.pivotY,lift);
		double form=FinaleClock.ease(t,260,327);
		mantle.pivotY=blend(-27-33*form+3*strain*(1-push),mantle.pivotY,lift);
		mantle.pitch=blend(.48,mantle.pitch,FinaleClock.ease(t,554,665));
		mantle.yaw*=release;
		mantle.roll*=release;
		// The Heart rises from y=15 and becomes the centre of the rib cage.
		double size=.08+.73*FinaleClock.ease(t,260,322)+.19*lift;
		grow(mantle,size);
		for (ModelPart p: torso) grow(p,FinaleClock.ease(t,268,345));
		grow(nodes.get("heart"),(.28+.53*form+.19*lift)/size);
		grow(nodes.get("eclipse"),FinaleClock.ease(t,480,555));
		for(int side : new int[]{1,-1}) {
			double impact=side==1?321:408;
			double punch=FinaleClock.ease(t,impact-5,impact+7);
			double settle=FinaleClock.ease(t,impact+9,impact+26);
			ModelPart arm=nodes.get("arm_"+side);
			ModelPart elbow=nodes.get(side==1?"facet_105":"facet_81");
			// Opposed punches lock against the wall until the chest rises.
			double extension=FinaleClock.ease(t,impact-44,impact+6);
			double reach=10*extension+5*punch-2.2*settle+2*strain+4*push;
			arm.pivotX=blend(side*reach*16/(9*size),arm.pivotX,release);
			arm.pivotY=blend(2.4*settle-1.6*Math.exp(-Math.pow((t-impact-7)/4,2)),arm.pivotY,release);
			arm.pitch*=release;
			arm.yaw*=release;
			arm.roll=blend(-side*Math.toRadians(90+6*punch-10*settle-12*strain+45*push),arm.roll,release);
			elbow.pitch*=release;
			elbow.yaw*=release;
			elbow.roll*=release;
			grow(arm,(.51*extension+.33*punch+.16*push)/size);
			grow(nodes.get("crescent_"+side),.65*FinaleClock.ease(t,460,533)+.35*FinaleClock.ease(t,533,614));
			grow(nodes.get("fan_"+side),FinaleClock.ease(t,589+side*3,658+side*3));
		}
		for (String name : DORSAL) grow(nodes.get(name),FinaleClock.ease(t,586,655));

	}

	private static double smooth(double t) {
		t = Math.clamp(t, 0, 1);
		return t*t*(3-2*t);
	}

	private void transform(MatrixStack m, ActorFrame a) {
		if (heart) {
			double t = FinaleClock.score(a.localTime), power = smooth((t-47)/25);
			double kick = smooth((t-2)/2)*Math.exp(-Math.max(0,t-4)*.17);
			float pulse = (float)(1+.055*Math.pow(Math.sin(t*.19),10)+.074*kick+.13*power);
			m.translate(-.15*power*Math.sin(t*2),6.5+.25*Math.sin(t*.17)+power*.6,0);
			m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float)(6*power-kick*10*Math.sin(t))));
			m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float)(12*Math.sin(t*.09))));
			m.multiply(RotationAxis.POSITIVE_X.rotationDegrees((float)(-3*Math.sin(t*.32))));
			m.scale(pulse,pulse,pulse);
			m.translate(0,-6.5,0);
		}
		m.translate(0, 1.5f * scale, 0);
		m.scale(scale, -scale, -scale);
	}

	private void point(ActorFrame a, String key, float y, String... chain) {
		MatrixStack m = new MatrixStack();
		transform(m,a);
		nodes.get("root").rotate(m);
		for (String part : chain) nodes.get(part).rotate(m);
		Vector3f p = m.peek().getPositionMatrix().transformPosition(0, y / 16, 0, new Vector3f());
		a.point(key, p.x, p.y, p.z);
	}

	@Override
	public void update(ActorFrame a) {
		if (!a.visible) return;
		pose(a);
		if (heart) {
			double t = FinaleClock.score(a.localTime);
			a.point("core", -.15*smooth((t-47)/25)*Math.sin(t*2),6.5+.25*Math.sin(t*.17)+smooth((t-47)/25)*.6,0);
			return;
		}
		if (giant) {
			point(a, "core", 0, "mantle", "heart");
			point(a, "eye", 0, "mantle", "eclipse", "pupil");
			point(a, "hand_l", 23, "mantle", "arm_1", "facet_105");
			point(a, "hand_r", 23, "mantle", "arm_-1", "facet_81");
		} else {
			point(a, "hand", 2, "coat", "arm_-1", "facet_6", "hand_-1");
			point(a, "hand_r", 2, "coat", "arm_-1", "facet_6", "hand_-1");
			point(a, "hand_l", 2, "coat", "arm_1", "facet_11", "hand_1");
		}
	}

	@Override
	public void render(ActorFrame a, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
		pose(a);
		transform(matrices,a);
		root.render(matrices, buffers.getBuffer(RenderLayer.getEntityCutoutNoCull(solid)), LightmapTextureManager.MAX_LIGHT_COORDINATE, OverlayTexture.DEFAULT_UV);
		root.render(matrices, buffers.getBuffer(RenderLayer.getEyes(glow)), LightmapTextureManager.MAX_LIGHT_COORDINATE, OverlayTexture.DEFAULT_UV);
	}
}
