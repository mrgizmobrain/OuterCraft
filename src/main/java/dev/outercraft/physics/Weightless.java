package dev.outercraft.physics;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Places where nothing pulls on anything: the asteroid belt's clusters (see
 * {@link dev.outercraft.universe.OrbitingPlot}). Things there keep moving as they are until they hit
 * something; dropped items drift; sand stays put; water boils away.
 *
 * <p>Without a thruster pack, a player or mob gets about only by touching rock: holding still they cling
 * to it, the movement keys clamber along it, jumping pushes off it the way they are looking, and
 * sneaking presses them to it, square to it. Away from any rock they drift.
 */
public final class Weightless {
	/** How close (blocks) the body must be to rock to hold on, clamber or push off. */
	private static final double TOUCH = 0.25;
	/** Share of speed kept each tick while holding on with no key down. */
	private static final double GRIP = 0.6;
	/** How hard the movement keys clamber, blocks per tick², and the fastest clambering goes. */
	private static final double CLAMBER = 0.04, CLAMBER_TOP = 0.2;
	/** How fast pushing off sends you, blocks per tick. */
	private static final double PUSH_OFF = 0.3;

	private Weightless() {
	}

	/** Whether a place is weightless. */
	public static boolean at(Level level, double x, double z) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		Frame frame = Universe.layout().groundFrameAt(x, z);
		return frame != null && frame.isWeightless();
	}

	/** Whether a place is weightless, counting a body's hollow core. */
	public static boolean at(Level level, double x, double y, double z) {
		return at(level, x, z) || BodyGravity.inCore(level, x, y, z);
	}

	/** Whether an entity is somewhere weightless: an asteroid cluster, or a body's hollow core. */
	public static boolean of(Entity entity) {
		return at(entity.level(), entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ());
	}

	/** Whether an entity is close enough to rock (or anything else solid) to hold on to it. */
	public static boolean touching(Entity entity) {
		return !entity.level().noBlockCollision(entity, entity.getBoundingBox().inflate(TOUCH));
	}

	/**
	 * One tick of a player's or mob's own movement while weightless, in place of the game's.
	 *
	 * @param input the movement keys (or a mob's wish to move): strafe left, up, forward
	 * @param firing a thruster pack is pushing this tick (see {@link dev.outercraft.pack.ThrusterPack}): no holding on, just the move
	 */
	public static void move(LivingEntity entity, Vec3 input, boolean jumping, boolean firing) {
		Vec3 v = entity.getDeltaMovement();
		boolean touching = !firing && touching(entity);
		// Sneaking, they press themselves to the rock they are on, square to it, whichever way they look, and
		// clamber only along it, never away (asked for on 2026-12-02); onto another face of it too, still
		// sneaking (at first they were held to the face they were on, see clingTo).
		boolean clinging = !firing && !jumping && entity.isShiftKeyDown();
		Vec3 wall = null;

		if (touching) {
			Vec3 look = entity.getLookAngle();

			if (jumping) {
				v = look.scale(PUSH_OFF);
			} else if (input.x * input.x + input.z * input.z > 1e-6) {
				// Sideways is the entity's own: its up crossed with its look (turned with the view while weightless).
				Vec3 left = entity.getUpVector(1).cross(look);
				Vec3 way = look.scale(Math.signum(input.z)).add(left.scale(Math.signum(input.x)));

				if (clinging && way.lengthSqr() > 1e-6) {
					wall = clingTo(entity, way.normalize());

					if (wall != null) {
						way = alongOnly(way.normalize(), wall);
					}
				}

				// (Sneaking, keys that point straight off the rock hold on, as no key does.)
				if (way.lengthSqr() > CLAMBER_AT_ALL) {
					v = v.add(way.normalize().scale(CLAMBER));

					if (v.length() > CLAMBER_TOP) {
						v = v.scale(CLAMBER_TOP / v.length());
					}
				} else {
					v = v.scale(GRIP);
				}
			} else {
				v = v.scale(GRIP);
			}
		}

		if (clinging) {
			if (wall == null) {
				wall = clingTo(entity, v);
			}

			if (wall != null) {
				v = alongOnly(v, wall).add(wall.scale(CLING));
			}
		}

		entity.setDeltaMovement(v);
		entity.move(MoverType.SELF, v);
		entity.resetFallDistance();
	}

	/** Sneaking, a way to clamber whose part along the rock is less than this (squared) holds on instead. */
	private static final double CLAMBER_AT_ALL = 0.04;

	/** {@code v} without any part of it going away from rock that way ({@code wall} points into it). */
	private static Vec3 alongOnly(Vec3 v, Vec3 wall) {
		double into = v.dot(wall);
		return into < 0 ? v.subtract(wall.scale(into)) : v;
	}

	/** Sneaking, how far (blocks) rock may be for the body to press itself to it, and how hard it presses, blocks per tick². */
	private static final double CLING_REACH = 0.6, CLING = 0.08;
	/** How finely the distance to rock is looked for, blocks. */
	private static final double CLING_STEP = 0.05;

	/**
	 * The 26 ways out from a body (a cube's faces, then its edges and corners), as unit vectors: rock square to
	 * one of the first six is a face of it the body can lie on; one of the others, an edge or corner of it.
	 */
	private static final Vec3[] AROUND = around();

	private static Vec3[] around() {
		List<Vec3> faces = new ArrayList<>(), others = new ArrayList<>();

		for (int x = -1; x <= 1; x++) {
			for (int y = -1; y <= 1; y++) {
				for (int z = -1; z <= 1; z++) {
					int n = Math.abs(x) + Math.abs(y) + Math.abs(z);

					if (n > 0) {
						(n == 1 ? faces : others).add(new Vec3(x, y, z).normalize());
					}
				}
			}
		}

		faces.addAll(others);
		return faces.toArray(new Vec3[0]);
	}

	/**
	 * How far rock is from an entity's body each way of {@link #AROUND}, out to {@code reach}; more than that
	 * where there is none.
	 */
	private static double[] rockAround(Entity entity, double reach) {
		AABB box = entity.getBoundingBox();
		double[] distance = new double[AROUND.length];

		for (int i = 0; i < AROUND.length; i++) {
			Vec3 way = AROUND[i];
			distance[i] = Double.MAX_VALUE;

			for (double step = CLING_STEP; step <= reach + 1e-9; step += CLING_STEP) {
				if (!entity.level().noBlockCollision(entity, box.move(way.x * step, way.y * step, way.z * step))) {
					distance[i] = step;
					break;
				}
			}
		}

		return distance;
	}

	/**
	 * Which way a sneaking body moving at {@code v} presses itself to rock; null if there is none within
	 * reach. Lying on rock (a face of it in touch), the face it keeps to is the one it moves least away from:
	 * moving along a wall it touches is not coming away, so in a corner it climbs onto the wall it crawls
	 * toward, or up the one it looks up. Touching none (just past an edge it went over), it presses toward the
	 * nearest rock, the edge's corner, which brings it round onto the next face.
	 */
	static @Nullable Vec3 clingTo(Entity entity, Vec3 v) {
		double[] distance = rockAround(entity, CLING_REACH);
		Vec3 best = null;
		double bestAway = 0, bestDistance = 0;

		for (int i = 0; i < 6; i++) {
			if (distance[i] <= TOUCH) {
				double along = v.dot(AROUND[i]);

				if (best == null || along > bestAway + 1e-6 || along > bestAway - 1e-6 && distance[i] < bestDistance) {
					best = AROUND[i];
					bestAway = along;
					bestDistance = distance[i];
				}
			}
		}

		return best != null ? best : wallToward(distance);
	}

	/** Which way the nearest rock is from an entity's body, within {@code reach}: a unit vector, between several where they are as near; null if there is none. */
	public static @Nullable Vec3 wallToward(Entity entity, double reach) {
		return wallToward(rockAround(entity, reach));
	}

	private static @Nullable Vec3 wallToward(double[] distance) {
		double nearest = Double.MAX_VALUE;
		Vec3 toward = Vec3.ZERO;

		for (int i = 0; i < AROUND.length; i++) {
			if (distance[i] < nearest - 1e-9) {
				nearest = distance[i];
				toward = AROUND[i];
			} else if (distance[i] < nearest + 1e-9 && distance[i] < Double.MAX_VALUE) {
				toward = toward.add(AROUND[i]);
			}
		}

		return toward.lengthSqr() < 1e-9 ? null : toward.normalize();
	}
}
