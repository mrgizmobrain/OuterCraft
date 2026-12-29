package dev.outercraft.client.round;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.universe.Frame;

/**
 * What lies beyond the edges near the camera on a planet drawn as a ball (Phase 10). The game makes rain, splashes, flames and smoke round the player by the
 * map they are in, which has nothing past an edge. What is seen there is the next face's ground, as if it lay flat beside this one's ({@link FlatFaces}).
 */
public final class RoundBeyond {
	private final Frame frame;
	private final FlatFaces faces;
	/** What to add to a place of the camera's map for where that lies flat; none for one far from any edge. */
	private final Vector3d toFlat;

	RoundBeyond(RoundView view) {
		frame = view.frame();
		Vector3d feet = frame.face().bodyToLocal().apply(view.picture().feet(), new Vector3d()), atFeet = frame.face().bodyToLocal().apply(view.picture().atFeet(), new Vector3d());
		faces = RoundPictures.flat(frame.body(), frame.face(), atFeet);
		toFlat = faces.toFlat(atFeet, new Vector3d()).sub(feet);
	}

	/** For where the camera is now; null where the world's maps tell. */
	public static @Nullable RoundBeyond here() {
		RoundView view = RoundThings.here();
		return view == null || view.frame().face() == null ? null : view.beyond();
	}

	/** The block of the next face's map that is seen at a place past an edge of the camera's own; null for a place that is not past one. */
	public @Nullable BlockPos blockAt(BlockPos pos) {
		Vector3d at = flat(pos);
		CubeFace next = faces.past(at, 0);

		if (next == null) {
			return null;
		}

		// (Over the ground there the last blocks by an edge are drawn narrower, and what is over those may be past them on the map.)
		double last = frame.body().halfWidth() - 0.5;
		faces.from(next).fromFlat(faces.over(next, at, at), at);
		return block(next, at.set(Math.clamp(at.x, -last, last), at.y, Math.clamp(at.z, -last, last)));
	}

	/** Where a place is by the maps of the faces past the edges within so far of it: as far outside of those as it is from the edge. */
	public List<BlockPos> across(BlockPos pos, double far) {
		Vector3d at = flat(pos);

		if (faces.inside(at) > far) {
			return List.of();
		}

		List<BlockPos> out = new ArrayList<>();

		for (CubeFace face : CubeFace.ALL) {
			if (face == faces.face() || face == faces.face().opposite()) {
				continue;
			}

			Vector3d there = faces.over(face, at, new Vector3d());

			if (faces.from(face).inside(there) > -far) {
				out.add(block(face, there));
			}
		}

		return out;
	}

	private Vector3d flat(BlockPos pos) {
		FaceTransform map = frame.transform();
		return new Vector3d(pos.getX() + 0.5 - map.originX(), pos.getY() + 0.5 - map.originY(), pos.getZ() + 0.5 - map.originZ()).add(toFlat);
	}

	private BlockPos block(CubeFace face, Vector3d place) {
		FaceTransform map = frame.body().faceTransform(face);
		return BlockPos.containing(place.x + map.originX(), place.y + map.originY(), place.z + map.originZ());
	}
}
