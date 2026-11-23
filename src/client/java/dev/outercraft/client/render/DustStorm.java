package dev.outercraft.client.render;

import org.joml.Vector3f;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.BodySpec;

/**
 * Sand blowing past in a desert world's dust storms: grains streaming along with the wind and now and
 * then a billow of dust, all round the camera wherever the sky is open, as many as the weather raises
 * (see {@link Haze#storm}). Grains that blow under a roof or into rock are gone, so the storm stays
 * outside. The wind has its own direction on each desert world, which swings slowly through the day,
 * and it gusts. Seen only by this player: the particles are made here, not sent by the server.
 */
public final class DustStorm {
	/** Grains made each tick round the camera in a full storm, at the game's full particle setting. */
	static final int GRAINS = 60;
	/** One made in this many is a billow of dust instead of a grain. */
	private static final int BILLOW_EVERY = 10;
	/** How far round the camera they are made: across, below and above. */
	private static final double ACROSS = 20, BELOW = 3, ABOVE = 10;
	/** How far upwind of the camera the box they are made in sits, in ticks of the wind's travel. */
	private static final double UPWIND_TICKS = 14;
	/** The wind's speed in a full storm (blocks a tick), and how much gusts add or take away. */
	static final double WIND = 0.7, GUSTS = 0.3;
	/** How far the wind swings either way (radians), and how slowly (ticks a radian of the swing's cycle). */
	private static final double SWING = 0.7, SWING_TICKS = 3000;
	/** Sky light a grain needs where it is: out in the open, or only just under a roof's edge. */
	private static final int OPEN_SKY = 12;
	private static final Identifier[] GRAIN_SPRITES = {Identifier.withDefaultNamespace("generic_1"), Identifier.withDefaultNamespace("generic_2"), Identifier.withDefaultNamespace("generic_3")};
	private static final Identifier[] BILLOW_SPRITES = {Identifier.withDefaultNamespace("generic_6"), Identifier.withDefaultNamespace("generic_7")};

	private static final RandomSource RANDOM = RandomSource.create();

	private DustStorm() {
	}

	public static void tick(Minecraft minecraft) {
		ClientLevel level = minecraft.level;

		if (level == null || minecraft.player == null || minecraft.isPaused() || minecraft.gameRenderer == null) {
			return;
		}

		ParticleStatus setting = minecraft.options.particles().get();

		if (setting == ParticleStatus.MINIMAL) {
			return;
		}

		Camera camera = minecraft.gameRenderer.mainCamera();
		BodySpec body = Haze.desert(level, camera);
		float weather = body == null ? 0 : Haze.weather(level);

		if (weather <= 0) {
			return;
		}

		Vec3 wind = wind(body, level.getGameTime(), weather);
		Vec3 at = camera.position();
		double cx = at.x - wind.x * UPWIND_TICKS, cz = at.z - wind.z * UPWIND_TICKS;
		double made = GRAINS * weather * (setting == ParticleStatus.DECREASED ? 0.4 : 1);
		int count = (int) made + (RANDOM.nextDouble() < made - (int) made ? 1 : 0);
		TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES);
		Vector3f dust = Haze.dustColor(body);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (int i = 0; i < count; i++) {
			double x = cx + (RANDOM.nextDouble() * 2 - 1) * ACROSS;
			double y = at.y - BELOW + RANDOM.nextDouble() * (BELOW + ABOVE);
			double z = cz + (RANDOM.nextDouble() * 2 - 1) * ACROSS;

			if (!open(level, pos.set(x, y, z))) {
				continue;
			}

			boolean billow = RANDOM.nextInt(BILLOW_EVERY) == 0;
			double pace = billow ? 0.8 : 0.85 + 0.3 * RANDOM.nextDouble();
			// Grains catch the light, so are paler than the dust round them; billows are the dust itself.
			float shade = billow ? 0.85f + 0.25f * RANDOM.nextFloat() : 1.1f + 0.3f * RANDOM.nextFloat();
			Vector3f color = new Vector3f(dust).mul(shade).min(new Vector3f(1));
			Identifier[] sprites = billow ? BILLOW_SPRITES : GRAIN_SPRITES;
			TextureAtlasSprite sprite = atlas.getSprite(sprites[RANDOM.nextInt(sprites.length)]);
			Mote mote = billow
					? new Mote(level, x, y, z, sprite, 0.6f + 0.8f * RANDOM.nextFloat(), 0.12f + 0.15f * RANDOM.nextFloat(), 60 + RANDOM.nextInt(40), color)
					: new Mote(level, x, y, z, sprite, 0.08f + 0.1f * RANDOM.nextFloat(), 0.8f + 0.2f * RANDOM.nextFloat(), 30 + RANDOM.nextInt(25), color);
			mote.setParticleSpeed(wind.x * pace, (RANDOM.nextDouble() - 0.45) * 0.06, wind.z * pace);
			minecraft.particleEngine.add(mote);
		}
	}

	/**
	 * The wind on a desert world at a moment, blocks a tick along the ground: from the world's own
	 * direction swung slowly either way, at a speed that gusts, slower in a lighter storm.
	 */
	static Vec3 wind(BodySpec body, long time, float weather) {
		double angle = (body.name().hashCode() & 0xFFFF) / 65536.0 * 2 * Math.PI + SWING * Math.sin(time / SWING_TICKS);
		double gust = 0.6 * Math.sin(time / 37.0) + 0.4 * Math.sin(time / 13.0 + 1.3);
		double speed = (0.35 + 0.65 * weather) * (WIND + GUSTS * gust);
		return new Vec3(Math.cos(angle) * speed, 0, Math.sin(angle) * speed);
	}

	/** Whether dust blows through a cell: nothing solid there, and the sky open over it. */
	private static boolean open(ClientLevel level, BlockPos pos) {
		return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getBrightness(LightLayer.SKY, pos) >= OPEN_SKY;
	}

	/** A grain or billow of dust: carried straight on by the wind, fading in and out, gone where dust cannot blow. */
	private static final class Mote extends SingleQuadParticle {
		private final float peak;
		private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		Mote(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, float size, float alpha, int lifetime, Vector3f color) {
			super(level, x, y, z, sprite);
			this.quadSize = size;
			this.peak = alpha;
			this.alpha = 0;
			this.lifetime = lifetime;
			this.friction = 1;
			this.gravity = 0;
			this.hasPhysics = false;
			setColor(color.x, color.y, color.z);
		}

		@Override
		public void tick() {
			super.tick();

			if (removed) {
				return;
			}

			alpha = peak * Math.clamp(Math.min(age / 6f, (lifetime - age) / 10f), 0, 1);

			if ((age & 1) == 0 && !open(level, pos.set(x, y, z))) {
				remove();
			}
		}

		@Override
		protected Layer getLayer() {
			return Layer.TRANSLUCENT;
		}
	}
}
