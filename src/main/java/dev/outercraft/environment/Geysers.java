package dev.outercraft.environment;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.IcyMoon;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * An icy moon's geysers at work (see {@link IcyMoon}): while one erupts, whatever is in its shaft or
 * over its mouth is thrown straight up, fast enough to leave a light moon. Each erupts on its own
 * clock (the level's game time), so clients draw its plume at the same moments without being told.
 */
public final class Geysers {
	/** The most a geyser throws anything, in blocks a tick. */
	public static final double FASTEST = 6;
	/** It throws a little faster than just enough to reach a moon's ceiling. */
	static final double MARGIN = 1.1;
	/** It throws what is within this many blocks of its shaft's middle, from the ocean under it up to this many blocks over its mouth. */
	static final double REACH = 2.2, ABOVE = 10;
	/** Only geysers this near a player are looked at (blocks, through the moon). */
	private static final double NEAR = 64;
	/** A player's pull downward in the game's own gravity, blocks a tick each tick, and how much of their speed is left after each tick in the air. */
	private static final double GRAVITY = 0.08, DRAG = 0.98;

	private static final Map<BodySpec, Double> SPEEDS = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private Geysers() {
	}

	/** Once a tick for each level: geysers erupting near players throw what is over them. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		long time = level.getGameTime();

		for (ServerPlayer player : level.players()) {
			Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());

			if (frame == null || !frame.isFace()) {
				continue;
			}

			PlanetTerrain terrain = PlanetTerrain.of(frame.body());
			IcyMoon icy = terrain.icy();

			if (icy == null) {
				continue;
			}

			int r = frame.body().halfWidth();
			Vector3d at = frame.transform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d());

			for (IcyMoon.Geyser geyser : icy.geysers()) {
				// Near the player through the moon's own space, so also from over an edge.
				if (!geyser.erupting(time) || at.distanceSquared(geyser.sx(), geyser.sy(), geyser.sz()) > NEAR * NEAR) {
					continue;
				}

				FaceTransform t = frame.body().faceTransform(geyser.face());
				double x = t.originX() + geyser.lx(), z = t.originZ() + geyser.lz();

				int mouth = r + terrain.groundOffset(geyser.face(), (int) Math.floor(geyser.lx()), (int) Math.floor(geyser.lz()));
				AABB over = new AABB(x - REACH, t.originY() + r - IcyMoon.THICKEST - 8, z - REACH, x + REACH, t.originY() + mouth + ABOVE, z + REACH);

				for (Entity entity : level.getEntities((Entity) null, over, e -> !e.isSpectator() && !e.isPassenger())) {
					double dx = entity.getX() - x, dz = entity.getZ() - z;

					if (dx * dx + dz * dz <= REACH * REACH) {
						throwUp(entity, speed(frame.body()), dx, dz);
					}
				}
			}
		}
	}

	/** Sends something straight up at a speed (and a little away from the middle, so it does not come straight back down the shaft). */
	private static void throwUp(Entity entity, double speed, double dx, double dz) {
		Vec3 motion = entity.getDeltaMovement();

		if (motion.y >= speed) {
			return;
		}

		double out = Math.sqrt(dx * dx + dz * dz), drift = 0.04;
		double ox = out > 0.1 ? dx / out * drift : drift, oz = out > 0.1 ? dz / out * drift : 0;
		entity.setDeltaMovement(ox, speed, oz);
		entity.resetFallDistance();
		// Tells a player's own client, which moves the player.
		entity.syncVelocity = true;
	}

	/** How fast a body's geysers throw: a little faster than just enough to reach its ceiling, at most {@link #FASTEST}. */
	public static double speed(BodySpec body) {
		return SPEEDS.computeIfAbsent(body, b -> Math.min(FASTEST, MARGIN * leastToLeave(b)));
	}

	/**
	 * The least speed straight up from the middle of a face that reaches a body's ceiling, by stepping a
	 * thrown player tick by tick: the game's own gravity and air drag low down, giving way to free
	 * flight higher up as the physics does (see {@link GravityField#blend}).
	 */
	public static double leastToLeave(BodySpec body) {
		double low = 0, high = 20;

		for (int i = 0; i < 40; i++) {
			double mid = (low + high) / 2;

			if (reaches(body, mid)) {
				high = mid;
			} else {
				low = mid;
			}
		}

		return high;
	}

	/** Whether something thrown straight up at this speed from the middle of a face reaches the ceiling. */
	static boolean reaches(BodySpec body, double speed) {
		double gravity = GRAVITY * BodyGravity.factor(body), mu = GravityField.mu(body), ceiling = body.ceilingRadius();
		double height = body.halfWidth() + 2, v = speed;

		for (int tick = 0; tick < 20000; tick++) {
			double blend = GravityField.blend(body, 0, height, 0);
			double usual = (v - gravity) * DRAG, free = v - mu / (height * height);
			v = usual + (free - usual) * blend;
			height += v;

			if (height >= ceiling) {
				return true;
			}

			if (v <= 0) {
				return false;
			}
		}

		return false;
	}
}
