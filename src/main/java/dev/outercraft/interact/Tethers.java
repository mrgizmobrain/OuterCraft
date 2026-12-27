package dev.outercraft.interact;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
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
		Vector3d way = faces.over(to, faces.toFlat(there, there), there).sub(faces.from(to).toFlat(here, here));
		return tied.position().add(way.x, way.y, way.z);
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
