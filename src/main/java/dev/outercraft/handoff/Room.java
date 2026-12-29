package dev.outercraft.handoff;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.ForeignCells;
import dev.outercraft.universe.Frame;

/**
 * Whether there is room to go about on the other side of a boundary between two faces, where up is another way: then who has come past it in
 * a cave or a tunnel switches sides, and what looked like a wall is the floor (asked for on 2026-12-28: "It seems a little too sticky tunneling
 * and caving over and around edges. I would say if there is room to stand or crawl in a space without falling back over an edge the player
 * should switch sides"). Where there is none they keep to the floor they are on ({@link Footing}): in the middle of a tunnel that runs on out
 * from under the face they came from, all there is on the other side is the way down it.
 *
 * <p>Room is a place close by where one comes to rest and stays, with more of the same round it than on this side, or plenty.
 */
public final class Room {
	/** Tallest first: standing, crouching, crawling. */
	private static final Pose[] POSES = {Pose.STANDING, Pose.CROUCHING, Pose.SWIMMING};
	/** One comes to rest no farther down than this (blocks): as far as one falls unharmed. */
	private static final double FALL = 3;
	/** On the way there one is moved by no more than this, in blocks: down enough to stand up from anywhere between a floor and a ceiling two blocks over it. */
	private static final double DOWN = 1.5, UP = 1;
	private static final Vec3[] NUDGES = CrossingFit.nudges(DOWN, UP);
	/** What one goes up or down by without falling. */
	private static final double STEP = 1.25;
	/** How far off, in blocks, is looked for places to go to; how many of them are plenty; and with how many on this side there is nowhere to go. */
	private static final int REACH = 3, PLENTY = 12, NOWHERE = 2;
	/** A fall beside such a place is followed so far, in blocks, to see whether it leads back over the boundary. */
	private static final double DEPTH = 16;

	private final Entity entity;
	private final Frame frame;
	private final double width, height;
	private final List<AABB> solids;

	private Room(Entity entity, Frame frame, List<AABB> solids, Pose pose, double onTop) {
		EntityDimensions size = entity.getDimensions(pose);
		this.entity = entity;
		this.frame = frame;
		this.solids = solids;
		this.width = size.width();
		this.height = size.height() + onTop;
	}

	/**
	 * Where something would go to, over there.
	 *
	 * @param at where its feet are in {@code to}'s map
	 * @param onTop how much higher it is than itself, with who rides it
	 * @param falls whether it is falling, with no floor near on this side: then anywhere will do that it lands on
	 * @return null if there is no room
	 */
	public static CrossingFit.@Nullable Placement there(Entity entity, Frame here, Frame to, Vec3 at, double onTop, boolean falls) {
		Pose now = entity.getPose();
		boolean poses = entity instanceof Player;
		List<AABB> solids = around(entity, at);
		int room = falls ? 0 : -1;

		for (Pose pose : poses ? POSES : new Pose[] {now}) {
			Room there = new Room(entity, to, solids, pose, onTop);
			Vec3 rests = null, goes = null;

			for (Vec3 nudge : NUDGES) {
				Vec3 place = at.add(nudge);
				rests = there.rest(place);

				if (rests != null && Handoff.turnsBackTo(to, rests.x, rests.y, rests.z) == null && !there.isLava(rests)) {
					goes = place;
					break;
				}
			}

			if (goes == null) {
				continue;
			}

			if (falls) {
				return new CrossingFit.Placement(goes, pose);
			}

			if (room < 0) {
				Room own = new Room(entity, here, around(entity, entity.position()), now, onTop);
				Vec3 stands = own.rest(entity.position());
				room = stands == null ? 0 : own.places(stands, false);
			}

			// Who walks isn't made to crawl, unless there is nowhere to walk to: at the bottom of a shaft.
			if (pose == Pose.SWIMMING && now != Pose.SWIMMING && room > NOWHERE) {
				return null;
			}

			int places = there.places(rests, true);

			if (places >= PLENTY || places >= NOWHERE && places >= room) {
				return new CrossingFit.Placement(goes, pose);
			}
		}

		return null;
	}

	/** All that is solid within reach of a place. */
	private static List<AABB> around(Entity entity, Vec3 at) {
		double wide = REACH + 1.5;
		return CrossingFit.solidsAround(entity, new AABB(at.x - wide, at.y - FALL - DOWN - STEP, at.z - wide, at.x + wide, at.y + UP + STEP + entity.getBbHeight() + 1, at.z + wide));
	}

	/** Where it would come to rest from a place; null if it does not fit there, or falls farther. */
	private @Nullable Vec3 rest(Vec3 at) {
		AABB box = box(at, 0);

		if (!CrossingFit.clear(solids, box)) {
			return null;
		}

		double drop = CrossingFit.drop(solids, box, FALL + STEP);
		return drop > FALL ? null : at.subtract(0, drop, 0);
	}

	private AABB box(Vec3 at, double less) {
		double half = width / 2 - less;
		return new AABB(at.x - half, at.y, at.z - half, at.x + half, at.y + height, at.z + half).deflate(1e-7);
	}

	/**
	 * How many places, a block apart, one can go to from one without falling, itself among them.
	 *
	 * @param newSide for the side one would switch to: only those that are on it (a shaft one block past the boundary is no room yet: one would
	 * turn to and fro), and none if a step off the first leads back over the boundary, down the way one came
	 */
	private int places(Vec3 from, boolean newSide) {
		boolean[] seen = new boolean[(2 * REACH + 1) * (2 * REACH + 1)];
		Deque<Vec3> open = new ArrayDeque<>();
		open.add(from);
		seen[index(from, from)] = true;
		int count = 0;

		while (!open.isEmpty()) {
			Vec3 at = open.remove();
			count++;

			for (Direction way : Direction.Plane.HORIZONTAL) {
				Vec3 beside = at.add(way.getStepX(), 0, way.getStepZ());

				if (Math.max(Math.abs(beside.x - from.x), Math.abs(beside.z - from.z)) > REACH + 0.1 || seen[index(from, beside)]) {
					continue;
				}

				Vec3 goes = step(at, beside);

				if (goes != null) {
					seen[index(from, beside)] = true;

					if (!newSide || Handoff.turnsBackTo(frame, goes.x, goes.y, goes.z) == null) {
						open.add(goes);
					}
				} else if (newSide && at == from && leadsBack(beside)) {
					return 0;
				}
			}
		}

		return count;
	}

	private static int index(Vec3 from, Vec3 at) {
		return (int) Math.round(at.x - from.x + REACH) * (2 * REACH + 1) + (int) Math.round(at.z - from.z + REACH);
	}

	/** Where one comes to stand who goes from one place to the next, up or down a step at most; null if one can't. */
	private @Nullable Vec3 step(Vec3 at, Vec3 beside) {
		// (A little slimmer, for a place not to be missed by a hair.)
		double less = 0.05;
		AABB box = box(beside, less);

		if (CrossingFit.clear(solids, box)) {
			double drop = CrossingFit.drop(solids, box, 2 * STEP);
			return drop > STEP ? null : beside.subtract(0, drop, 0);
		}

		AABB over = box(beside.add(0, 1, 0), less);
		return CrossingFit.clear(solids, over) && CrossingFit.clear(solids, box(at.add(0, 1, 0), less)) ? beside.add(0, 1 - CrossingFit.drop(solids, over, STEP), 0) : null;
	}

	/** Whether who steps there falls, and back over the boundary. */
	private boolean leadsBack(Vec3 at) {
		AABB box = box(at, 0.05);

		if (!CrossingFit.clear(solids, box) || CrossingFit.drop(solids, box, FALL + STEP) <= FALL) {
			return false;
		}

		double drop = CrossingFit.drop(CrossingFit.solidsAround(entity, box.expandTowards(0, -DEPTH, 0)), box, DEPTH);
		return drop >= DEPTH || Handoff.turnsBackTo(frame, at.x, at.y - drop, at.z) != null;
	}

	private boolean isLava(Vec3 at) {
		Level level = entity.level();
		BlockPos pos = BlockPos.containing(at);
		return ForeignCells.state(level, pos, level.getBlockState(pos)).getFluidState().is(FluidTags.LAVA);
	}
}
