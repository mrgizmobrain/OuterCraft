package dev.outercraft.physics;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Places where nothing pulls on anything: the asteroid belt's clusters (see
 * {@link dev.outercraft.universe.OrbitingPlot}). Things there keep moving as they are until they hit
 * something; dropped items drift; sand stays put; water boils away.
 *
 * <p>Without a rocket pack, a player or mob gets about only by touching rock: holding still they cling
 * to it, the movement keys clamber along it, and jumping pushes off it the way they are looking. Away
 * from any rock they drift.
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

		Frame frame = Universe.layout().frameAt(x, z);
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

	/**
	 * One tick of a player's or mob's own movement while weightless, in place of the game's.
	 *
	 * @param input the movement keys (or a mob's wish to move): strafe left, up, forward
	 * @param firing a rocket pack is pushing this tick (see {@link dev.outercraft.pack.RocketPack}): no holding on, just the move
	 */
	public static void move(LivingEntity entity, Vec3 input, boolean jumping, boolean firing) {
		Vec3 v = entity.getDeltaMovement();
		boolean touching = !firing && !entity.level().noBlockCollision(entity, entity.getBoundingBox().inflate(TOUCH));

		if (touching) {
			Vec3 look = entity.getLookAngle();

			if (jumping) {
				v = look.scale(PUSH_OFF);
			} else if (input.x * input.x + input.z * input.z > 1e-6) {
				// Sideways is the entity's own: its up crossed with its look (turned with the view while weightless).
				Vec3 left = entity.getUpVector(1).cross(look);
				Vec3 way = look.scale(Math.signum(input.z)).add(left.scale(Math.signum(input.x)));

				if (way.lengthSqr() > 1e-6) {
					v = v.add(way.normalize().scale(CLAMBER));
				}

				if (v.length() > CLAMBER_TOP) {
					v = v.scale(CLAMBER_TOP / v.length());
				}
			} else {
				v = v.scale(GRIP);
			}
		}

		entity.setDeltaMovement(v);
		entity.move(MoverType.SELF, v);
		entity.resetFallDistance();
	}
}
