package dev.outercraft.client.render;

import org.joml.Vector3f;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.player.LocalPlayer;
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
 * The wind of a desert world's dust storms and a frozen world's blizzards (see {@link Haze#storm}):
 * grains of sand or snow streaming along with it and now and then a billow, all round the camera
 * wherever the sky is open, as many as the weather raises; and in the worst of a storm, out in the
 * open, a push along the wind. Grains that blow under a roof or into rock are gone, so the storm stays
 * outside. The wind has its own direction on each world, which swings slowly through the day, and it
 * gusts; a blizzard's blows harder, and its snow drifts down as it goes. Seen only by this player: the
 * particles are made here, not sent by the server, and the player's own client moves the player.
 */
public final class WindStorm {
	/** Grains made each tick round the camera in a full storm, at the game's full particle setting. */
	static final int GRAINS = 60;
	/** One made in this many is a billow instead of a grain. */
	private static final int BILLOW_EVERY = 10;
	/** How far round the camera they are made: across, below and above. */
	private static final double ACROSS = 20, BELOW = 3, ABOVE = 10;
	/** How far upwind of the camera the box they are made in sits, in ticks of the wind's travel. */
	private static final double UPWIND_TICKS = 14;
	/** The wind's speed in a full dust storm and a full blizzard (blocks a tick), and how much gusts add or take away. */
	static final double WIND = 0.7, BLIZZARD_WIND = 1.0, GUSTS = 0.3;
	/** How far the wind swings either way (radians), and how slowly (ticks a radian of the swing's cycle). */
	private static final double SWING = 0.7, SWING_TICKS = 3000;
	/** How fast a blizzard's snow drifts down as it blows along (blocks a tick). */
	private static final double SNOWFALL = 0.06;
	/** Sky light a grain needs where it is: out in the open, or only just under a roof's edge. */
	private static final int OPEN_SKY = 12;
	/** Above this share of a full storm (where the player is) the wind pushes them, harder up to a full storm. */
	static final float PUSH_FROM = 0.6f;
	/** How hard a full storm's wind at its usual speed pushes, in blocks a tick added each tick. */
	static final double PUSH = 0.02;
	private static final Identifier[] GRAIN_SPRITES = {Identifier.withDefaultNamespace("generic_1"), Identifier.withDefaultNamespace("generic_2"), Identifier.withDefaultNamespace("generic_3")};
	private static final Identifier[] BILLOW_SPRITES = {Identifier.withDefaultNamespace("generic_6"), Identifier.withDefaultNamespace("generic_7")};

	private static final RandomSource RANDOM = RandomSource.create();

	private WindStorm() {
	}

	public static void tick(Minecraft minecraft) {
		ClientLevel level = minecraft.level;

		if (level == null || minecraft.player == null || minecraft.isPaused() || minecraft.gameRenderer == null) {
			return;
		}

		Camera camera = minecraft.gameRenderer.mainCamera();
		BodySpec body = Haze.stormyWorld(level, camera);
		float weather = body == null ? 0 : Haze.weather(level);

		if (weather <= 0) {
			return;
		}

		boolean snow = Haze.snowy(body);
		Vec3 wind = wind(body, level.getGameTime(), weather, snow);
		push(minecraft.player, wind, Haze.storm(level, camera), snow);
		ParticleStatus setting = minecraft.options.particles().get();

		if (setting != ParticleStatus.MINIMAL) {
			blow(minecraft, level, camera, body, wind, weather * (setting == ParticleStatus.DECREASED ? 0.4 : 1), snow);
		}
	}

	/** Grains and billows round the camera, carried by the wind. */
	private static void blow(Minecraft minecraft, ClientLevel level, Camera camera, BodySpec body, Vec3 wind, double strength, boolean snow) {
		Vec3 at = camera.position();
		double cx = at.x - wind.x * UPWIND_TICKS, cz = at.z - wind.z * UPWIND_TICKS;
		double made = GRAINS * strength;
		int count = (int) made + (RANDOM.nextDouble() < made - (int) made ? 1 : 0);
		TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES);
		Vector3f tint = Haze.stormColor(body);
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
			// Grains catch the light, so are paler than the storm round them; billows are the storm itself.
			float shade = billow ? 0.85f + 0.25f * RANDOM.nextFloat() : 1.1f + 0.3f * RANDOM.nextFloat();
			Vector3f color = new Vector3f(tint).mul(shade).min(new Vector3f(1));
			Identifier[] sprites = billow ? BILLOW_SPRITES : GRAIN_SPRITES;
			TextureAtlasSprite sprite = atlas.getSprite(sprites[RANDOM.nextInt(sprites.length)]);
			Mote mote = billow
					? new Mote(level, x, y, z, sprite, 0.6f + 0.8f * RANDOM.nextFloat(), 0.12f + 0.15f * RANDOM.nextFloat(), 60 + RANDOM.nextInt(40), color)
					: new Mote(level, x, y, z, sprite, 0.08f + 0.1f * RANDOM.nextFloat(), 0.8f + 0.2f * RANDOM.nextFloat(), 30 + RANDOM.nextInt(25), color);
			double fall = snow && !billow ? -SNOWFALL * (0.5 + RANDOM.nextDouble()) : 0;
			mote.setParticleSpeed(wind.x * pace, fall + (RANDOM.nextDouble() - 0.45) * 0.06, wind.z * pace);
			minecraft.particleEngine.add(mote);
		}
	}

	/**
	 * In the worst of a storm, the wind pushes the player along it, as hard as it is blowing: a little
	 * on the ground, more in the air, where nothing holds them. On slippery ground it pushes less, so
	 * on ice a player drifts no faster than on sand or snow. Not in water, riding, or flying as in
	 * creative or spectator.
	 */
	private static void push(LocalPlayer player, Vec3 wind, float storm, boolean snow) {
		if (storm <= PUSH_FROM || player.isSpectator() || player.getAbilities().flying || player.isInWater() || player.isPassenger()) {
			return;
		}

		Vec3 push = push(wind, storm, snow);

		if (player.onGround()) {
			float friction = player.level().getBlockState(player.getBlockPosBelowThatAffectsMyMovement()).getBlock().getFriction();
			push = push.scale((1 - friction * 0.91) / (1 - ORDINARY_FRICTION * 0.91));
		}

		player.setDeltaMovement(player.getDeltaMovement().add(push));
	}

	/** Most blocks' friction; on such ground the push is as given. */
	private static final float ORDINARY_FRICTION = 0.6f;

	/** The push a storm's wind gives each tick (blocks a tick added): none up to {@link #PUSH_FROM} of a full storm, then more, with the wind's gusts. */
	static Vec3 push(Vec3 wind, float storm, boolean snow) {
		if (storm <= PUSH_FROM) {
			return Vec3.ZERO;
		}

		double share = (storm - PUSH_FROM) / (1 - PUSH_FROM);
		return wind.scale(PUSH * share / (snow ? BLIZZARD_WIND : WIND));
	}

	/**
	 * The wind on a desert or frozen world at a moment, blocks a tick along the ground: from the world's
	 * own direction swung slowly either way, at a speed that gusts, slower in a lighter storm.
	 */
	static Vec3 wind(BodySpec body, long time, float weather, boolean snow) {
		double angle = (body.name().hashCode() & 0xFFFF) / 65536.0 * 2 * Math.PI + SWING * Math.sin(time / SWING_TICKS);
		double gust = 0.6 * Math.sin(time / 37.0) + 0.4 * Math.sin(time / 13.0 + 1.3);
		double speed = (0.35 + 0.65 * weather) * ((snow ? BLIZZARD_WIND : WIND) + GUSTS * gust);
		return new Vec3(Math.cos(angle) * speed, 0, Math.sin(angle) * speed);
	}

	/** Whether a storm blows through a cell: nothing solid there, and the sky open over it. */
	private static boolean open(ClientLevel level, BlockPos pos) {
		return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getBrightness(LightLayer.SKY, pos) >= OPEN_SKY;
	}

	/** A grain or billow: carried straight on by the wind, fading in and out, gone where the storm cannot blow. */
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
