package com.amethystmod.client;

import com.amethystmod.entity.AmethystMob;
import com.amethystmod.entity.HeartEntity;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.entity.model.SinglePartEntityModel;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.MathHelper;

import java.util.HashMap;
import java.util.Map;

/**
 * A model built from a {@link GeoDef}. Part names decide how it animates: legs, arms, head,
 * tail, wings, tentacles and spinning/pulsing parts are posed procedurally for the model's
 * animation family ("quadruped", "biped", "raptor", "spider", "flyer", "heart", "amitariel" — the last two keyframed, see HeartAnimator and AmitarielAnimator).
 * The creatures of the Amethyst play baked clips instead (see MobAnimator); the procedural poses remain for the rest.
 */
public class GeoModel<T extends MobEntity> extends SinglePartEntityModel<T> {
	private final ModelPart root;
	private final String anim;
	private final Map<String, ModelPart> parts = new HashMap<>();
	/** Every part of the model, collected once (traversing the tree made a new stream every frame). */
	private final ModelPart[] all;
	/** The parts in the order of the definition (for the glow layer to copy the pose). */
	private final ModelPart[] ordered;
	/** A coarse copy for a shader pack's shadow map (only some models have one), and its parts. */
	@org.jetbrains.annotations.Nullable
	private final ModelPart shadowRoot;
	private final ModelPart[] shadowParts;
	/** Amitariel's keyframe animation (anim family "amitariel"), null for other models. */
	@org.jetbrains.annotations.Nullable
	private final AmitarielAnimator amitariel;
	/** The Heart's keyframe animation (anim family "heart"), null for other models. */
	@org.jetbrains.annotations.Nullable
	private final HeartAnimator heart;
	/** The creatures' baked clips, null for models posed procedurally. */
	@org.jetbrains.annotations.Nullable
	private final MobAnimator mob;
	/** How bright the glow layer is drawn for the entity posed last (0..1); the Heart's pulses with its beat. */
	private float glow = 1.0f;

	public GeoModel(ModelPart root, GeoDef def) {
		this.root = root;
		this.anim = def.anim;
		for (GeoDef.Part part : def.parts) {
			java.util.ArrayDeque<String> chain = new java.util.ArrayDeque<>();
			for (GeoDef.Part cur = part; cur != null; cur = cur.parent() == null ? null : def.byName.get(cur.parent())) {
				chain.addFirst(cur.name());
			}
			ModelPart found = root;
			for (String name : chain) {
				found = found.getChild(name);
			}
			parts.put(part.name(), found);
		}
		this.all = root.traverse().toArray(ModelPart[]::new);
		this.ordered = def.resolve(root);
		this.amitariel = anim.equals("amitariel") ? new AmitarielAnimator(parts) : null;
		this.heart = anim.equals("heart") ? new HeartAnimator(parts) : null;
		this.mob = MobAnimator.create(def.name, parts);
		if (def.hasShadowModel()) {
			this.shadowRoot = def.toShadowModelData().createModel();
			this.shadowParts = def.resolve(shadowRoot);
		} else {
			this.shadowRoot = null;
			this.shadowParts = null;
		}
	}

	public ModelPart[] ordered() {
		return ordered;
	}

	public float glow() {
		return glow;
	}

	public boolean hasShadowModel() {
		return shadowRoot != null;
	}

	@Override
	public void render(net.minecraft.client.util.math.MatrixStack matrices, net.minecraft.client.render.VertexConsumer vertices,
					   int light, int overlay, int color) {
		if (shadowRoot != null && ShaderCompat.shadowPass()) {
			// the shadow map gets the coarse copy, in the same pose
			GlowModels.copyPose(root, ordered, shadowRoot, shadowParts);
			shadowRoot.render(matrices, vertices, light, overlay, color);
			return;
		}
		super.render(matrices, vertices, light, overlay, color);
	}

	@Override
	public ModelPart getPart() {
		return root;
	}

	private ModelPart p(String name) {
		return parts.get(name);
	}

	private void show(String name, boolean visible) {
		ModelPart part = parts.get(name);
		if (part != null) {
			part.visible = visible;
		}
	}

	private void rot(String name, float pitch, float yaw, float roll) {
		ModelPart part = parts.get(name);
		if (part != null) {
			part.pitch += pitch;
			part.yaw += yaw;
			part.roll += roll;
		}
	}

	/** Ability poses of humanoids (Amitariel, walkers, colossi); {@code left} = ticks remaining. */
	private void pose(int anim, int left, float age) {
		float shake = MathHelper.sin(age * 1.4f) * 0.06f;
		ModelPart torso = p("torso");
		switch (anim) {
			case AmethystMob.ANIM_THRUST -> {
				// spear drawn back, then driven forward
				boolean strike = left < 10;
				rot("arm_r", strike ? -1.7f : 0.6f, strike ? -0.2f : 0.3f, 0);
				rot("arm_r_low", strike ? 0.0f : -1.2f, 0, 0);
				rot("arm_l", strike ? 0.6f : -0.8f, 0, -0.3f);
				rot("torso", strike ? 0.35f : -0.15f, strike ? -0.3f : 0.25f, 0);
			}
			case AmethystMob.ANIM_CAST -> {
				rot("arm_r", -1.5f + shake, -0.15f, 0);
				rot("arm_r_low", -0.1f, 0, 0);
				rot("arm_l", -0.6f, 0, -0.5f);
				rot("head", -0.1f, 0, 0);
			}
			case AmethystMob.ANIM_SLAM -> {
				// arms raised high, then brought down onto the floor
				boolean down = left < 8;
				rot("arm_l", down ? -0.4f : -2.8f + shake, 0, 0.15f);
				rot("arm_r", down ? -0.4f : -2.8f - shake, 0, -0.15f);
				rot("torso", down ? 0.45f : -0.2f, 0, 0);
				rot("head", down ? 0.3f : -0.35f, 0, 0);
			}
			case AmethystMob.ANIM_SPREAD -> {
				// arms spread wide, rising into the air
				rot("arm_l", -0.3f, 0, -1.3f + shake);
				rot("arm_r", -0.3f, 0, 1.3f - shake);
				rot("head", -0.4f, 0, 0);
				if (torso != null) {
					torso.pivotY -= 4 + MathHelper.sin(age * 0.15f) * 1.5f;
				}
				rot("leg_l", 0.25f, 0, -0.1f);
				rot("leg_r", 0.15f, 0, 0.1f);
			}
			case AmethystMob.ANIM_CROUCH -> {
				if (torso != null) {
					torso.pivotY += 4;
				}
				rot("torso", 0.5f, 0, 0);
				rot("leg_l", -0.9f, 0, 0);
				rot("leg_r", -0.9f, 0, 0);
				rot("arm_r", -0.9f, 0, 0.4f);
			}
			case AmethystMob.ANIM_SPIN -> {
				// the spear held out to the side while he whirls (the whole body turns on the server)
				rot("arm_r", -0.2f, 0, 1.35f);
				rot("arm_r_low", -0.2f, 0, 0);
				rot("arm_l", -0.2f, 0, -1.2f);
				rot("torso", 0.12f, 0, 0);
				rot("head", -0.15f, 0, 0);
			}
			case AmethystMob.ANIM_KNEEL -> {
				if (torso != null) {
					torso.pivotY += 9;
				}
				rot("leg_l", -1.5f, 0, -0.1f);
				rot("leg_r", 0.2f, 0, 0.1f);
				rot("torso", 0.45f, 0, 0);
				rot("head", 0.7f, 0, 0);
				rot("arm_l", 0.2f, 0, -0.2f);
				rot("arm_r", -0.5f, 0, 0.1f);
			}
			default -> {
				rot("arm_l", -2.4f + shake, 0, 0.2f);
				rot("arm_r", -2.4f - shake, 0, -0.2f);
				rot("head", -0.25f, 0, 0);
			}
		}
	}

	@Override
	public void setAngles(T entity, float limbAngle, float limbDistance, float age, float headYaw, float headPitch) {
		for (ModelPart part : all) {
			part.resetTransform();
		}
		glow = 1.0f;
		float yaw = headYaw * 0.017453292f;
		float pitch = headPitch * 0.017453292f;
		float swing = MathHelper.cos(limbAngle * 0.6662f) * limbDistance;
		float action = entity instanceof AmethystMob mob && mob.getAction() > 0 ? 1.0f : 0.0f;
		float attack = entity.handSwingProgress;
		float chop = -MathHelper.sin(MathHelper.sqrt(attack) * (float) Math.PI);

		if (mob != null) {
			mob.apply(entity, limbAngle, limbDistance, age);
			rot("head", pitch * 0.5f, yaw * 0.7f, 0);
			return;
		}
		switch (anim) {
			case "quadruped" -> {
				rot("leg_fl", 1.2f * swing, 0, 0);
				rot("leg_br", 1.2f * swing, 0, 0);
				rot("leg_fr", -1.2f * swing, 0, 0);
				rot("leg_bl", -1.2f * swing, 0, 0);
				rot("head", pitch + (entity.isAttacking() ? 0.35f : 0) + chop * 0.6f, yaw * 0.8f, 0);
				rot("tail", 0, MathHelper.sin(age * 0.1f) * 0.12f + swing * 0.3f, 0);
				rot("body", chop * -0.15f, 0, 0);
			}
			case "biped", "raptor" -> {
				float legs = anim.equals("raptor") ? 1.6f : 1.3f;
				rot("leg_l", -legs * swing, 0, 0);
				rot("leg_r", legs * swing, 0, 0);
				rot("head", pitch, yaw * 0.8f, 0);
				float armSwing = anim.equals("raptor") ? 0.6f : 1.0f;
				rot("arm_l", armSwing * swing, 0, -0.05f);
				rot("arm_r", -armSwing * swing, 0, 0.05f);
				rot("arm_l_low", -0.2f - Math.abs(swing) * 0.4f, 0, 0);
				rot("arm_r_low", -0.2f - Math.abs(swing) * 0.4f, 0, 0);
				// melee swing
				rot("arm_r", chop * 1.7f, 0, 0);
				rot("arm_l", chop * 1.1f, 0, 0);
				rot("arm_r_low", chop * 0.9f, 0, 0);
				if (action > 0 && entity instanceof AmethystMob mob) {
					pose(mob.getAnim(), mob.getAction(), age);
				}
				rot("tail", 0, MathHelper.sin(age * 0.12f) * 0.15f + swing * 0.3f, 0);
				rot("tail_b", 0, MathHelper.sin(age * 0.12f - 1.0f) * 0.25f, 0);
				rot("torso", anim.equals("raptor") ? MathHelper.abs(swing) * -0.08f : 0, 0, 0);
			}
			case "amitariel" -> {
				if (amitariel != null && entity instanceof com.amethystmod.entity.AmitarielEntity boss) {
					amitariel.apply(boss, limbAngle, limbDistance, age, yaw, pitch);
				}
			}
			case "spider" -> {
				rot("head", pitch * 0.5f, yaw * 0.6f, 0);
				float[] offsets = {0.0f, (float) Math.PI, (float) Math.PI / 2, 3.0f * (float) Math.PI / 2};
				for (int i = 0; i < 4; i++) {
					float swayYaw = -(MathHelper.cos(limbAngle * 1.3324f + offsets[i]) * 0.4f) * limbDistance;
					float lift = Math.abs(MathHelper.sin(limbAngle * 0.6662f + offsets[i])) * 0.4f * limbDistance;
					rot("leg_l" + i, 0, swayYaw, lift);
					rot("leg_r" + i, 0, -swayYaw, -lift);
					rot("leg_l" + i + "_b", 0, 0, lift * 0.5f);
					rot("leg_r" + i + "_b", 0, 0, -lift * 0.5f);
				}
				rot("abdomen", MathHelper.sin(age * 0.1f) * 0.04f - 0.04f, 0, 0);
			}
			case "flyer" -> {
				ModelPart body = p("body");
				float bob = MathHelper.sin(age * 0.12f) * 2.0f;
				if (body != null) {
					body.pivotY += bob;
					body.pitch += 0.15f + (action > 0 ? -0.35f : 0);
				}
				rot("head", pitch * 0.6f - 0.15f, yaw * 0.6f, 0);
				for (int i = 0; i < 6; i++) {
					float flap = MathHelper.sin(age * 0.45f - i * 0.18f) * (action > 0 ? 0.25f : 0.5f) - (action > 0 ? 0.6f : 0f);
					rot("wing_l_" + i, 0, 0, -flap);
					rot("wing_r_" + i, 0, 0, flap);
				}
				for (int i = 0; i < 7; i++) {
					float sway = MathHelper.sin(age * 0.1f + i * 1.3f) * 0.22f;
					rot("tentacle_" + i, sway, 0, MathHelper.cos(age * 0.09f + i) * 0.18f);
					rot("tentacle_" + i + "_b", sway * 1.4f, 0, MathHelper.cos(age * 0.11f + i) * 0.22f);
				}
			}
			case "heart" -> {
				if (heart != null && entity instanceof HeartEntity boss) {
					glow = heart.apply(boss, age);
				}
			}
			case "core" -> {
				// one model holds all three phases; only the current one is shown
				int phase = entity instanceof com.amethystmod.entity.InfectionCoreEntity core ? core.getPhase() : 1;
				for (int i = 1; i <= 3; i++) {
					show("p" + i, i == phase);
				}
				ModelPart heart = p("p" + phase + "_heart");
				if (heart != null) {
					heart.pivotY += MathHelper.sin(age * 0.07f) * (0.4f + phase * 0.3f);
					heart.yaw += age * 0.012f;
				}
				rot("p" + phase + "_ring", 0, age * (action > 0 ? 0.12f : 0.035f), 0);
			}
			case "crystal" -> {
				ModelPart bob = p("bob");
				if (bob != null) {
					bob.pivotY += MathHelper.sin(age * 0.08f) * 1.5f;
					bob.yaw += age * 0.01f;
				}
				rot("spin_ring", 0, age * (action > 0 ? 0.15f : 0.05f), 0);
			}
			default -> {
			}
		}
	}
}
