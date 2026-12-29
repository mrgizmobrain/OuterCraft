package dev.outercraft.handoff;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Finds a crossing player room to be in. Crossing an edge turns the player's box about their feet to
 * the new face's "up", and underground that can leave it poking into rock: a shaft dug straight down
 * into the neighboring face's share is a one-block tunnel lying on its side there, with the block you
 * stood on at one end of it. The game's own answer to a low gap (under a trapdoor, say) is to crouch
 * or crawl, so that is tried along with nudging the player the least distance up, down or sideways.
 *
 * <p>Blocks of neighboring faces count, as they do for movement.
 */
public final class CrossingFit {
	/** Tallest first: standing, crouching, crawling. */
	private static final Pose[] POSES = {Pose.STANDING, Pose.CROUCHING, Pose.SWIMMING};
	/** Nudges to try, nearest first: up to a block down, three up, half a block sideways. Up before down. */
	private static final Vec3[] NUDGES;
	private static final double MOST_DOWN = 1, MOST_UP = 3, MOST_SIDEWAYS = 0.5;

	static {
		NUDGES = nudges(MOST_DOWN, MOST_UP);
	}

	/** Those up to so many blocks down and up. */
	static Vec3[] nudges(double down, double up) {
		List<Vec3> nudges = new ArrayList<>();

		for (int y = (int) (-down * 4); y <= up * 4; y++) {
			for (int x = -5; x <= 5; x++) {
				for (int z = -5; z <= 5; z++) {
					nudges.add(new Vec3(x * MOST_SIDEWAYS / 5, y * 0.25, z * MOST_SIDEWAYS / 5));
				}
			}
		}

		nudges.sort(Comparator.<Vec3>comparingDouble(Vec3::lengthSqr).thenComparing(v -> -v.y));
		return nudges.toArray(Vec3[]::new);
	}

	/** Where, and in which pose, a player fits. */
	public record Placement(Vec3 position, Pose pose) {
	}

	private CrossingFit() {
	}

	/**
	 * The nearest spot to {@code at} (feet, in its map's coordinates) where the player fits, with the
	 * tallest pose that fits there; the pose they are already in comes first. Null if nothing within
	 * reach of a small nudge fits.
	 */
	public static @Nullable Placement find(Player player, Vec3 at) {
		return find(player, at, player.getPose());
	}

	/** {@link #find(Player, Vec3)} for a player imagined in the given pose, which is tried first. */
	public static @Nullable Placement find(Player player, Vec3 at, Pose preferred) {
		return find(player, at, preferred, false);
	}

	/**
	 * {@link #find(Player, Vec3, Pose)}; with {@code keepPose}, the pose matters more than the nudge:
	 * every nudge is tried in the given pose before any other pose. Someone taking hold of a ladder
	 * should stand beside it, not crawl under its bottom rung.
	 */
	public static @Nullable Placement find(Player player, Vec3 at, Pose preferred, boolean keepPose) {
		Pose[] poses = posesStartingWith(preferred);
		List<AABB> solids = solidsAround(player, box(player, Pose.STANDING, at).inflate(MOST_SIDEWAYS, 0, MOST_SIDEWAYS).expandTowards(0, -MOST_DOWN, 0)
				.expandTowards(0, MOST_UP, 0));

		if (keepPose) {
			for (Pose pose : poses) {
				for (Vec3 nudge : NUDGES) {
					if (clear(solids, box(player, pose, at.add(nudge)))) {
						return new Placement(at.add(nudge), pose);
					}
				}
			}

			return null;
		}

		for (Vec3 nudge : NUDGES) {
			Vec3 there = at.add(nudge);

			for (Pose pose : poses) {
				if (clear(solids, box(player, pose, there))) {
					return new Placement(there, pose);
				}
			}
		}

		return null;
	}

	/** How far the player would drop straight down (their map's -y) from a placement before landing, up to {@code most}. */
	public static double drop(Player player, Placement placement, double most) {
		AABB box = box(player, placement.pose(), placement.position());
		return drop(solidsAround(player, box.expandTowards(0, -most, 0)), box, most);
	}

	/** The same for a box, among these solids. */
	static double drop(List<AABB> solids, AABB box, double most) {
		double drop = most;

		for (AABB solid : solids) {
			boolean below = solid.maxY <= box.minY + 1e-7;
			boolean underneath = solid.maxX > box.minX && solid.minX < box.maxX && solid.maxZ > box.minZ && solid.minZ < box.maxZ;

			if (below && underneath) {
				drop = Math.min(drop, box.minY - solid.maxY);
			}
		}

		return Math.max(0, drop);
	}

	/** Moves the player to a placement and gives them its pose. */
	public static void apply(Player player, Placement placement) {
		if (!placement.position().equals(player.position())) {
			player.setPos(placement.position());
			player.setOldPosAndRot();
		}

		player.setPose(placement.pose());
	}

	/**
	 * Keeps the player's pose if it fits where they are, and otherwise gives them the tallest that does,
	 * as the game itself would next tick. Never moves them. Says whether anything fits.
	 */
	public static boolean fitPose(Player player) {
		if (player.isSpectator()) {
			return true;
		}

		List<AABB> solids = solidsAround(player, box(player, Pose.STANDING, player.position()));

		for (Pose pose : posesStartingWith(player.getPose())) {
			if (clear(solids, box(player, pose, player.position()))) {
				player.setPose(pose);
				return true;
			}
		}

		return false;
	}

	/** A pose (usually the player's own), then standing, crouching and crawling. */
	private static Pose[] posesStartingWith(Pose first) {
		return Arrays.stream(POSES).anyMatch(p -> p == first) ? reorder(first) : prepend(first);
	}

	private static Pose[] reorder(Pose first) {
		Pose[] poses = new Pose[POSES.length];
		poses[0] = first;
		int i = 1;

		for (Pose pose : POSES) {
			if (pose != first) {
				poses[i++] = pose;
			}
		}

		return poses;
	}

	private static Pose[] prepend(Pose first) {
		Pose[] poses = new Pose[POSES.length + 1];
		poses[0] = first;
		System.arraycopy(POSES, 0, poses, 1, POSES.length);
		return poses;
	}

	private static AABB box(Player player, Pose pose, Vec3 at) {
		return player.getDimensions(pose).makeBoundingBox(at).deflate(1.0E-7);
	}

	/** Every solid box in a region: this map's blocks, neighboring faces' blocks, and solid entities such as boats. */
	static List<AABB> solidsAround(Entity entity, AABB region) {
		List<AABB> solids = new ArrayList<>();

		for (VoxelShape shape : Entity.collectAllColliders(entity, entity.level(), region)) {
			solids.addAll(shape.toAabbs());
		}

		return solids;
	}

	static boolean clear(List<AABB> solids, AABB box) {
		for (AABB solid : solids) {
			if (solid.intersects(box)) {
				return false;
			}
		}

		return true;
	}
}
