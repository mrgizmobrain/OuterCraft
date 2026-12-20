package dev.outercraft.client.render;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.environment.Eruptions;
import dev.outercraft.environment.Geysers;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.Frame;
import dev.outercraft.worldgen.IcyMoon;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.VolcanoField;

/**
 * The plumes of erupting geysers and volcanoes near the camera, on its face or over an edge. Each erupts on
 * its own clock (the level's game time, see {@link IcyMoon.Geyser#erupting} and
 * {@link VolcanoField.Volcano#erupting}), so every client sees the same eruptions without being told.
 *
 * <p>A geyser sprays ice high up in a narrow white column that spreads as it rises and falls back
 * slowly in the moon's weak pull. A volcano on an airless moon throws up an umbrella of dark ash and
 * glowing sparks that arc out and fall; with air round it (on a hothouse) its smoke rises in a tall
 * column instead, with lava spattering out at the top.
 */
public final class Plumes {
	/** Plumes are drawn for eruptions this near the camera (blocks across). */
	private static final double SEEN = 192;
	/** Bits of ice a geyser sprays each tick at full strength, at the game's full particle setting. */
	private static final int SPRAY = 28;
	/** How fast a geyser's spray leaves the mouth, as a share of how fast it throws. */
	private static final double SPRAY_SPEED = 0.55;
	/** Bits of ash, sparks and puffs of smoke a volcano of {@link Eruptions#USUAL_RADIUS} throws each tick. */
	private static final int ASH = 16, SPARKS = 6, SMOKE = 3;
	/** Light that makes a particle glow whatever the light round it. */
	private static final int FULL_BRIGHT = 0xF000F0;
	private static final Identifier[] SMALL = {Identifier.withDefaultNamespace("generic_1"), Identifier.withDefaultNamespace("generic_2"), Identifier.withDefaultNamespace("generic_3")};
	private static final Identifier[] BIG = {Identifier.withDefaultNamespace("generic_5"), Identifier.withDefaultNamespace("generic_6"), Identifier.withDefaultNamespace("generic_7")};
	private static final Vector3f ICE = new Vector3f(0.93f, 0.97f, 1f), ASH_COLOR = new Vector3f(0.28f, 0.26f, 0.25f), SPARK = new Vector3f(1f, 0.55f, 0.15f);

	private static final RandomSource RANDOM = RandomSource.create();

	private Plumes() {
	}

	public static void tick(Minecraft minecraft) {
		ClientLevel level = minecraft.level;

		if (level == null || minecraft.player == null || minecraft.isPaused() || minecraft.gameRenderer == null) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);

		if (frame == null || !frame.isFace()) {
			return;
		}

		PlanetTerrain terrain = PlanetTerrain.of(frame.body());
		ParticleStatus setting = minecraft.options.particles().get();
		double amount = setting == ParticleStatus.MINIMAL ? 0.15 : setting == ParticleStatus.DECREASED ? 0.4 : 1;
		long time = level.getGameTime();
		int r = frame.body().halfWidth();

		if (terrain.icy() != null) {
			for (IcyMoon.Geyser geyser : terrain.icy().geysers()) {
				double progress = geyser.eruption(time);
				Vent vent = progress < 0 ? null : vent(frame, geyser.face(), geyser.lx(), r + terrain.groundOffset(geyser.face(), (int) Math.floor(geyser.lx()), (int) Math.floor(geyser.lz())),
						geyser.lz(), camera);

				if (vent != null) {
					spray(minecraft, level, vent, progress, Geysers.speed(frame.body()) * SPRAY_SPEED, amount, Math.floorMod(time + geyser.phase(), geyser.period()) == 0);
				}
			}
		}

		if (terrain.volcanoes() != null) {
			boolean air = LocalAir.hasAir(frame.body());

			for (VolcanoField.Volcano v : terrain.volcanoes().volcanoes()) {
				double progress = v.eruption(time);
				double[] mouth = progress < 0 ? null : Eruptions.mouth(terrain, v);
				Vent vent = mouth == null ? null : vent(frame, v.face(), mouth[0], r + mouth[1], mouth[2], camera);

				if (vent != null) {
					plume(minecraft, level, v, vent, progress, amount, air, Math.floorMod(time + v.phase(), v.period()) == 0);
				}
			}
		}
	}

	/**
	 * Where a geyser's or volcano's mouth is, in the camera's face's map, and which way its up is there:
	 * on another face of the same body it is placed through the body's own space, as that face's ground
	 * is drawn, and its up turned with it. Null when it is too far from the camera.
	 *
	 * @param ly its height above the body's center
	 */
	private static @Nullable Vent vent(Frame frame, CubeFace face, double lx, double ly, double lz, Vec3 camera) {
		FaceTransform own = frame.body().faceTransform(face);
		Vector3d at = new Vector3d(own.originX() + lx, own.originY() + ly, own.originZ() + lz), up = new Vector3d(0, 1, 0);
		boolean here = face == frame.face();

		if (!here) {
			frame.transform().bodyToPlot(own.plotToBody(at, at), at);
			frame.transform().directionToPlot(own.directionToBody(up, up), up);
		}

		return at.distanceSquared(camera.x, camera.y, camera.z) < SEEN * SEEN ? new Vent(at, up, here) : null;
	}

	/**
	 * A mouth's place and its up in the camera's map; whether it is on the camera's own face (if not,
	 * what it throws is drawn flying on, not falling, as the camera's down is not its down).
	 */
	private record Vent(Vector3d at, Vector3d up, boolean here) {
		/** Sends a bit out of it: so fast along its up, with a spread of so much across. */
		void throwOut(Bit bit, double along, double spread) {
			bit.setParticleSpeed(up.x * along + RANDOM.nextGaussian() * spread, up.y * along + (here ? 0 : RANDOM.nextGaussian() * spread),
					up.z * along + RANDOM.nextGaussian() * spread);
		}

		/** A point scattered a little round its middle, so far out along its up. */
		double x(double scatter, double along) {
			return at.x + RANDOM.nextGaussian() * scatter + up.x * along;
		}

		double y(double scatter, double along) {
			return at.y + (here ? 0 : RANDOM.nextGaussian() * scatter) + up.y * along;
		}

		double z(double scatter, double along) {
			return at.z + RANDOM.nextGaussian() * scatter + up.z * along;
		}
	}

	/** How strong an eruption is this far into it: building up quickly, dying away at the end. */
	static double strength(double progress) {
		return Math.min(1, Math.min(progress / 0.08, (1 - progress) / 0.25));
	}

	/** A geyser's spray of ice out of its mouth, and its hiss as it starts. */
	private static void spray(Minecraft minecraft, ClientLevel level, Vent vent, double progress, double speed, double amount, boolean starting) {
		if (starting) {
			level.playLocalSound(vent.at.x, vent.at.y, vent.at.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 3, 0.5f, false);
			level.playLocalSound(vent.at.x, vent.at.y, vent.at.z, SoundEvents.BUBBLE_COLUMN_UPWARDS_INSIDE, SoundSource.BLOCKS, 3, 0.7f, false);
		}

		TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES);
		double strength = strength(progress);
		int count = count(SPRAY * strength * amount);

		for (int i = 0; i < count; i++) {
			boolean big = RANDOM.nextInt(6) == 0;
			TextureAtlasSprite sprite = atlas.getSprite((big ? BIG : SMALL)[RANDOM.nextInt(3)]);
			float shade = 0.85f + 0.15f * RANDOM.nextFloat();
			double rise = RANDOM.nextDouble();
			Bit bit = new Bit(level, vent.x(0.4, rise), vent.y(0.4, rise), vent.z(0.4, rise), sprite, big ? 0.4f + 0.4f * RANDOM.nextFloat() : 0.1f + 0.15f * RANDOM.nextFloat(),
					big ? 0.5f : 0.9f, 90 + RANDOM.nextInt(80), new Vector3f(ICE).mul(shade), vent.here ? 1 : 0, false);
			vent.throwOut(bit, speed * (0.55 + 0.45 * RANDOM.nextDouble()) * (0.6 + 0.4 * strength), 0.05 * speed);
			minecraft.particleEngine.add(bit);
		}
	}

	/** A volcano's plume: ash and sparks thrown up and out (or with air round it, smoke rising and lava spattering); its boom as it starts. */
	private static void plume(Minecraft minecraft, ClientLevel level, VolcanoField.Volcano v, Vent vent, double progress, double amount, boolean air, boolean starting) {
		double x = vent.at.x, y = vent.at.y, z = vent.at.z;
		// Rising smoke is drawn only on the camera's own face, where its rising is up.
		air &= vent.here;

		if (starting) {
			level.playLocalSound(x, y, z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 6, 0.5f, false);
		}

		TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES);
		double strength = strength(progress), size = Math.sqrt(v.radius() / Eruptions.USUAL_RADIUS), spread = 0.12 * size;
		int ash = count(ASH * size * strength * amount), sparks = count(SPARKS * size * strength * amount);

		for (int i = 0; i < ash; i++) {
			TextureAtlasSprite sprite = atlas.getSprite((RANDOM.nextInt(3) == 0 ? BIG : SMALL)[RANDOM.nextInt(3)]);
			float shade = 0.7f + 0.6f * RANDOM.nextFloat();
			double rise = RANDOM.nextDouble();
			Bit bit = new Bit(level, vent.x(0.6, rise), vent.y(0.6, rise), vent.z(0.6, rise), sprite, 0.3f + 0.6f * RANDOM.nextFloat(), 0.85f, 100 + RANDOM.nextInt(80),
					new Vector3f(ASH_COLOR).mul(shade), air || !vent.here ? 0 : 1, false);
			// With air the ash rides the rising smoke; without, it flies up and out and falls back.
			vent.throwOut(bit, air ? 0.15 + 0.1 * RANDOM.nextDouble() : (0.9 + 0.9 * RANDOM.nextDouble()) * size, spread);
			minecraft.particleEngine.add(bit);
		}

		for (int i = 0; i < sparks; i++) {
			TextureAtlasSprite sprite = atlas.getSprite(SMALL[RANDOM.nextInt(3)]);
			Bit spark = new Bit(level, vent.x(0.5, 0.5), vent.y(0.5, 0.5), vent.z(0.5, 0.5), sprite, 0.12f + 0.12f * RANDOM.nextFloat(), 1, 40 + RANDOM.nextInt(40), SPARK,
					vent.here ? 1 : 0, true);
			vent.throwOut(spark, (0.5 + 0.7 * RANDOM.nextDouble()) * size, spread * 1.5);
			minecraft.particleEngine.add(spark);
		}

		if (air) {
			for (int i = 0; i < count(SMOKE * size * strength * amount); i++) {
				minecraft.particleEngine.createParticle(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, x + RANDOM.nextGaussian() * 0.8, y + 0.5, z + RANDOM.nextGaussian() * 0.8, 0,
						0.08 + 0.05 * RANDOM.nextDouble(), 0);
			}

			if (RANDOM.nextInt(3) == 0) {
				minecraft.particleEngine.createParticle(ParticleTypes.LAVA, x + RANDOM.nextGaussian(), y + 0.5, z + RANDOM.nextGaussian(), 0, 0, 0);
			}
		}

		if ((Math.round(progress * 1000) & 15) == 0 && RANDOM.nextInt(2) == 0) {
			level.playLocalSound(x, y, z, SoundEvents.LAVA_POP, SoundSource.BLOCKS, 2, 0.6f + 0.3f * RANDOM.nextFloat(), false);
		}
	}

	/** A whole number of particles for this many on average. */
	private static int count(double made) {
		return (int) made + (RANDOM.nextDouble() < made - (int) made ? 1 : 0);
	}

	/** A bit of a plume: ice, ash or a spark, flying as thrown and falling as hard as things do there, fading in and out. */
	private static final class Bit extends SingleQuadParticle {
		private final float peak;
		private final boolean glows;

		Bit(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, float size, float alpha, int lifetime, Vector3f color, float gravity, boolean glows) {
			super(level, x, y, z, sprite);
			this.quadSize = size;
			this.peak = alpha;
			this.alpha = 0;
			this.lifetime = lifetime;
			// Nothing slows them in a vacuum but a little, so the plume keeps its shape.
			this.friction = 0.99f;
			this.gravity = gravity;
			this.hasPhysics = true;
			this.glows = glows;
			setColor(color.x, color.y, color.z);
		}

		@Override
		public void tick() {
			super.tick();

			if (!removed) {
				alpha = peak * Math.clamp(Math.min(age / 4f, (lifetime - age) / 20f), 0, 1);

				if (onGround) {
					remove();
				}
			}
		}

		@Override
		protected int getLightCoords(float a) {
			return glows ? FULL_BRIGHT : super.getLightCoords(a);
		}

		@Override
		protected Layer getLayer() {
			return Layer.TRANSLUCENT;
		}
	}
}
