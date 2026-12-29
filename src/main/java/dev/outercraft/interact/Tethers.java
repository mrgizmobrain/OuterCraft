package dev.outercraft.interact;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.round.EdgeHeights;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * Leads and fishing lines over an edge of a planet. By the maps their two ends are thousands of blocks apart there: a lead broke, and a
 * line was let go, as soon as one end was past the edge (until 2026-12-26; on a planet drawn as a ball, where no edge is to be seen, out
 * of nowhere). Who holds them is taken to be as far off as it is along the ground, as if that ran on flat past the edge.
 */
public final class Tethers {
	private Tethers() {
	}

	/** Where {@code holder} is to something on the other side of an edge, in the map that one is in; null if both are in one map. */
	public static @Nullable Vec3 seen(Entity tied, Entity holder) {
		if (!UniverseDimension.is(tied.level())) {
			return null;
		}

		Seams.Pair pair = Seams.between(holder.position(), tied.position());

		if (pair == null || !pair.isOfFaces()) {
			return null;
		}

		CubeFace from = pair.from().face(), to = pair.to().face();
		Vector3d there = local(pair.from(), holder.position()), here = local(pair.to(), tied.position());
		FlatFaces faces = RoundPictures.flat(pair.body(), from, there);
		Vector3d way = way(faces, to, there, here);
		return tied.position().add(way.x, way.y, way.z);
	}

	/** So far apart, in blocks, two ends are taken to be at the most, if it is only by ground that isn't seen between them: a lead holds that. */
	static final double UNSEEN = 10;

	/**
	 * The way to who holds something, in the map of what is on it: along the ground they stand on, as that goes. By a sea, or on ground laid over one,
	 * a planet drawn as a ball is folded lower, at the bed ({@link EdgeHeights}): so the ends are nearer each other than by their maps, or lie the
	 * other way round. By that a boat was towed away from who went ahead of it (found on 2026-12-28). It has to come over the edge as its map has it,
	 * but how much farther that is doesn't break a lead.
	 *
	 * @param faces as drawn, from the face of who holds it; {@code there} is they in its map, {@code here} the other end in that of {@code to}
	 */
	static Vector3d way(FlatFaces faces, CubeFace to, Vector3dc there, Vector3dc here) {
		double ground = Math.max(faces.width(), Math.min(there.y(), here.y())), drawn = wayAt(faces, to, there, here).length();
		Vector3d way = wayAt(new FlatFaces(faces.face(), ground), to, there, here);
		double most = Math.max(UNSEEN, drawn);
		return way.length() > most ? way.normalize(most) : way;
	}

	private static Vector3d wayAt(FlatFaces faces, CubeFace to, Vector3dc there, Vector3dc here) {
		Vector3d end = faces.over(to, faces.toFlat(there, new Vector3d()), new Vector3d());
		return end.sub(faces.from(to).toFlat(here, new Vector3d()));
	}

	private static Vector3d local(FaceTransform map, Vec3 at) {
		return new Vector3d(at.x - map.originX(), at.y - map.originY(), at.z - map.originZ());
	}

	/** The game's tick of a lead: during it, who holds it is where it is {@link #seen} from what is on it. */
	public static <E extends Entity & Leashable> void tick(E tied, Leashable.LeashData lead, Runnable tick) {
		if (lead.delayedLeashInfo != null) {
			// (As the game does first in it: until then nobody knows who holds one that was saved.)
			Leashable.restoreLeashFromSave(tied, lead);
		}

		Entity holder = tied.getLeashHolder();
		Vec3 seen = holder == null ? null : seen(tied, holder);

		if (seen == null) {
			tick.run();
			return;
		}

		Vec3 place = holder.position;
		BlockPos block = holder.blockPosition;
		AABB box = holder.getBoundingBox();
		holder.position = seen;
		holder.blockPosition = BlockPos.containing(seen);
		holder.setBoundingBox(box.move(seen.subtract(place)));

		try {
			tick.run();
		} finally {
			holder.position = place;
			holder.blockPosition = block;
			holder.setBoundingBox(box);
		}
	}
}
