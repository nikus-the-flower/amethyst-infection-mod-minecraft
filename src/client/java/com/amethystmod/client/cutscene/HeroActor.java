package com.amethystmod.client.cutscene;

import com.amethystmod.AmethystMod;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityPose;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;

/**
 * The watching player as the ending's hero, drawn with their own skin and armour ({@link HeroPuppet}): the final
 * blow, the shockwave that throws them through the breach into the story crystal, lying on the platform, and
 * standing behind Ricardo until the rift takes them. Everything is a pure function of the scene time, so a seek
 * shows the right pose at once.
 *
 * <p>The track is anchored to {@code stage} (the impact site, local +Z towards the arena) with no offset and no
 * turn, so this actor's local space is the stage's. It names {@code hero.chest} and {@code hero.head} for the
 * camera. It is not drawn while the camera is inside or right next to its head (the first-person shots).
 */
final class HeroActor implements CutsceneActorRenderer {
	private static final int HEAD = 0, BODY = 1, RIGHT_ARM = 2, LEFT_ARM = 3, RIGHT_LEG = 4, LEFT_LEG = 5;
	/** Where the hero stands while striking the Heart (feet, stage-local): 10 blocks in front of it. */
	static final double STRIKE_Z = 86.2;

	/** The body's centre (stage-local) through the flight: scene tick, x, y, z. */
	private static final double[][] FLIGHT = {
			{72, 0.5, 0.9, STRIKE_Z},
			{76, 0.4, 6, 74}, {80, 0.4, 9.5, 62}, {86, 0.5, 11.6, 44},
			{92, 0.9, 10.1, 25}, {97, 2.2, 6.7, 9},
			{101, 3.2, 3.1, -1.65}, {102, 3.0, 2.45, -1.05},
			{103, 2.73, 1.3, -.65}, {104, 2.65, .51, -.43},
			{105, 2.65, .54, -.43},
	};
	/** The tumble (degrees about the body's side axis; negative: head first backwards): scene tick, angle. */
	private static final double[][] TUMBLE = {
			{72, 0}, {75, -20}, {80, -95}, {87, -200}, {90, -245}, {95, -330}, {99, -392}, {101, -388},
			{103, -382}, {104, -377}, {105, -377},
	};

	private HeroPuppet puppet;
	private ClientWorld puppetWorld;
	/** The body this frame: centre (stage-local), facing, tumble, roll, all in degrees. */
	private double cx, cy, cz, facing, tumble, roll;

	// ---- the motion ------------------------------------------------------------------------------------------

	private static double smooth(double t) {
		t = MathHelper.clamp(t, 0, 1);
		return t * t * (3 - 2 * t);
	}

	/** Catmull-Rom through keys (uniform in time between keys), column {@code c}. */
	private static double curve(double[][] keys, double t, int c) {
		if (t <= keys[0][0]) {
			return keys[0][c];
		}
		int n = keys.length;
		if (t >= keys[n - 1][0]) {
			return keys[n - 1][c];
		}
		int i = 0;
		while (keys[i + 1][0] < t) {
			i++;
		}
		double[] k0 = keys[Math.max(0, i - 1)], k1 = keys[i], k2 = keys[i + 1], k3 = keys[Math.min(n - 1, i + 2)];
		double u = (t - k1[0]) / (k2[0] - k1[0]);
		// tangents scaled for uneven key spacing, so the speed does not jump at a key
		double m1 = (k2[c] - k0[c]) / Math.max(1e-6, k2[0] - k0[0]) * (k2[0] - k1[0]);
		double m2 = (k3[c] - k1[c]) / Math.max(1e-6, k3[0] - k1[0]) * (k2[0] - k1[0]);
		double u2 = u * u, u3 = u2 * u;
		return (2 * u3 - 3 * u2 + 1) * k1[c] + (u3 - 2 * u2 + u) * m1 + (-2 * u3 + 3 * u2) * k2[c] + (u3 - u2) * m2;
	}

	/** Works out the body and the limbs for scene tick {@code t}. */
	private void move(double t, HeroPuppet p) {
		roll = 0;
		facing = 0;
		if (t < 72) {
			// the final blow, then braced against the Heart's scream
			double brace = smooth((t - 6) / 10), shiver = smooth((t - 40) / 30);
			cx = 0.5;
			cy = 0.9;
			cz = STRIKE_Z - 0.35 * smooth((t - 60) / 12);
			tumble = 8 * brace + 6 * smooth((t - 60) / 12);
			double swing = smooth(t / 4);
			double jitter = 0.05 * shiver * Math.sin(t * 2.7);
			if (p != null) {
				p.set(HEAD, (float) (0.25 * brace), 0, 0);
				p.set(BODY, 0, (float) (-0.2 * (1 - brace)), 0);
				p.set(RIGHT_ARM, (float) MathHelper.lerp(brace, -2.3 + 2.0 * swing, -1.75 + jitter), (float) (-0.4 * brace), (float) (0.05 + jitter));
				p.set(LEFT_ARM, (float) MathHelper.lerp(brace, -0.3, -1.65 - jitter), (float) (0.45 * brace), (float) (-0.05));
				p.set(RIGHT_LEG, (float) (0.28 * brace), 0, 0.05f);
				p.set(LEFT_LEG, (float) (-0.32 * brace), 0, -0.05f);
			}
		} else if (t < 104) {
			// thrown: the shockwave carries them backwards, tumbling, through the breach into the crystal
			cx = curve(FLIGHT, t, 1);
			cy = curve(FLIGHT, t, 2);
			cz = curve(FLIGHT, t, 3);
			tumble = curve(TUMBLE, t, 1);
			double fly = 1 - smooth((t - 99) / 4);
			facing = 9 * Math.sin((t - 72) * 0.31) * fly;
			roll = 11 * Math.sin((t - 72) * 0.47) * fly;
			double limp = smooth((t - 101) / 3), lie = limp;
			double flail = (1 - limp) * smooth((t - 72) / 3);
			if (p != null) {
				p.set(HEAD, (float) (-0.55 * flail), (float) (0.2 * Math.sin(t * 0.9) * flail), 0);
				p.set(RIGHT_ARM, (float) (-2.6 * flail + 0.6 * Math.sin(t * 0.93) * flail + 0.15 * limp * (1 - lie)),
						(float) (0.3 * flail), (float) (0.9 * flail + 0.3 * Math.sin(t * 0.71) * flail + 0.45 * limp));
				p.set(LEFT_ARM, (float) (-2.4 * flail + 0.6 * Math.sin(t * 0.81 + 1.0) * flail + 0.1 * limp * (1 - lie)),
						(float) (-0.3 * flail), (float) (-0.9 * flail - 0.3 * Math.sin(t * 0.66) * flail - 0.4 * limp));
				p.set(RIGHT_LEG, (float) (0.65 * Math.sin(t * 0.61) * flail - 1.45 * limp), 0, (float) (0.3 * flail + 0.1 * limp));
				p.set(LEFT_LEG, (float) (-0.55 * Math.sin(t * 0.57 + 0.6) * flail - 1.5 * limp), 0, (float) (-0.3 * flail - 0.1 * limp));
				p.set(BODY, 0, 0, 0);
			}
		} else if (t < 262) {
			double turn=FinaleClock.ease(t,199,202);
			double breath=.018*Math.sin((t-105)*.8);
			cx=2.65*(1-turn);
			cy=.54+breath;
			cz=-.43*(1-turn);
			tumble=-17;
			if(p!=null) {
				p.set(HEAD,(float)(.86-.65*FinaleClock.ease(t,108,111)+breath),.1f,0);
				p.set(BODY,0,0,0);
				p.set(RIGHT_ARM,.2f,0,.28f);
				p.set(LEFT_ARM,-.4f,0,-.34f);
				p.set(RIGHT_LEG,-1.45f,0,.16f);
				p.set(LEFT_LEG,-1.50f,0,-.19f);
			}
		} else {
			// up again (262 to 290: the camera rises with them), then standing behind Ricardo facing the giant
			double up = smooth((t - 262) / 26);
			double sink = smooth((t - 568) / 30);
			cx = 0;
			cy = MathHelper.lerp(up, 0.15, 0.9) - 2.6 * sink;
			cz = MathHelper.lerp(up, 0.75, 0);
			tumble = -90 * (1 - up);
			double brace = smooth((t - 292) / 10) * (1 - smooth((t - 440) / 20));
			double look = smooth((t - 470) / 30);
			double reach = smooth((t - 566) / 10);
			if (p != null) {
				p.set(HEAD, (float) (-0.15 * brace - 0.55 * look + 0.4 * reach), 0, 0);
				p.set(BODY, 0, 0, 0);
				p.set(RIGHT_ARM, (float) (-0.55 * brace - 2.7 * reach), (float) (-0.25 * brace), (float) (0.12 + 0.2 * reach));
				p.set(LEFT_ARM, (float) (-0.5 * brace - 2.5 * reach), (float) (0.3 * brace), (float) (-0.12 - 0.2 * reach));
				p.set(RIGHT_LEG, (float) (0.12 * brace), 0, 0.03f);
				p.set(LEFT_LEG, (float) (-0.18 * brace), 0, -0.03f);
			}
		}
	}

	// ---- the actor --------------------------------------------------------------------------------------------

	/** Where the eyes are (stage-local) for the current body: 0.72 above the centre along the body's up axis. */
	private Vec3d headLocal() {
		double a = Math.toRadians(tumble);
		return new Vec3d(cx, cy + 0.72 * Math.cos(a), cz + 0.72 * Math.sin(a));
	}

	@Override
	public void update(ActorFrame a) {
		move(FinaleClock.score(a.localTime), null);
		a.point("chest", cx, cy + 0.2, cz);
		Vec3d head = headLocal();
		a.point("head", head.x, head.y, head.z);
	}

	@Override
	public void render(ActorFrame a, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
		if (a.localTime >= 674 && a.localTime < 902) return;
		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity player = client.player;
		if (player == null || client.world == null) {
			return;
		}
		HeroPuppet p = puppet(client.world, player);
		move(FinaleClock.score(a.localTime), p);
		// never through the camera: hidden while the view is in or next to the head (the first-person shots)
		Vec3d head = headLocal();
		if (a.toWorld(head.x, head.y, head.z).squaredDistanceTo(a.scene.cameraPos()) < 1.3 * 1.3) {
			return;
		}
		int age = (int) a.localTime;
		p.age = age;
		p.setPose(EntityPose.STANDING);
		p.setYaw(0);
		p.prevYaw = 0;
		p.bodyYaw = p.prevBodyYaw = 0;
		p.headYaw = p.prevHeadYaw = 0;
		p.setPitch(0);
		p.prevPitch = 0;
		p.handSwingProgress = p.lastHandSwingProgress = 0;
		p.limbAnimator.setSpeed(0);
		capeWind(p, FinaleClock.score(a.localTime));
		matrices.push();
		matrices.translate(cx, cy, cz);
		matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) -facing));
		matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees((float) tumble));
		matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) roll));
		matrices.translate(0, -0.9, 0);
		try {
			EntityRenderer<? super HeroPuppet> renderer = client.getEntityRenderDispatcher().getRenderer(p);
			// lit where the body is now, not where the track is anchored (the flight crosses the whole arena)
			int lit = WorldRenderer.getLightmapCoordinates(client.world, BlockPos.ofFloored(a.toWorld(cx, cy, cz)));
			renderer.render(p, 0, a.scene.tickDelta(), matrices, buffers, Math.max(light, lit));
		} catch (RuntimeException e) {
			AmethystMod.LOGGER.error("Cutscene hero failed to draw", e);
		} finally {
			matrices.pop();
		}
	}

	/** The cape streams while flying and hangs while lying or standing (the game reads it from these fields). */
	private static void capeWind(HeroPuppet p, double t) {
		double lift = t >= 72 && t < 104 ? 0.9 + 0.35 * Math.sin(t * 1.3) : 0.08 + 0.04 * Math.sin(t * 0.2);
		p.prevX = p.getX();
		p.prevY = p.getY();
		p.prevZ = p.getZ();
		p.prevCapeX = p.capeX = p.getX();
		p.prevCapeY = p.capeY = p.getY();
		p.prevCapeZ = p.capeZ = p.getZ() - lift;
		p.prevStrideDistance = p.strideDistance = 0;
	}

	private HeroPuppet puppet(ClientWorld world, ClientPlayerEntity player) {
		if (puppet == null || puppetWorld != world || !puppet.getUuid().equals(player.getUuid())) {
			puppet = new HeroPuppet(world, player);
			puppetWorld = world;
		}
		return puppet;
	}

	@Override
	public void end(SceneView scene) {
		puppet = null;
		puppetWorld = null;
	}
}
