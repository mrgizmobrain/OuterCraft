package dev.outercraft.environment;

import java.util.function.Supplier;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * How dark the sky is at a place. The game keeps one "sky darkening" number for the whole world,
 * updated once a tick, and asks it without saying where (is it bright outside? may I sleep? may a
 * monster spawn here?). In the universe each face has its own time of day, so the answer depends on
 * the place: either the place the game passes in, or the place set as the "context" while the game
 * deals with one entity or one block (see {@link SkyContext}).
 */
public final class LocalSky {
	/** On the client: where the camera is, the place the level-wide figure is measured at. Set by the client when it starts. */
	public static volatile @Nullable Supplier<Vec3> clientViewer;

	private LocalSky() {
	}

	/** The game's sky darkening at a place: 0 in full daylight, 11 at night. */
	public static int darkenAt(Level level, Vec3 pos) {
		return (int) (15.0F - level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_LEVEL, pos));
	}

	/**
	 * Where the level-wide figure is measured when the game asks without a place in mind: the camera
	 * on a client, the middle of the home planet's top face (where new players start) on a server.
	 */
	public static Vec3 reference(Level level) {
		Supplier<Vec3> viewer = clientViewer;

		if (level.isClientSide() && viewer != null) {
			Vec3 at = viewer.get();

			if (at != null) {
				return at;
			}
		}

		BodySpec home = Universe.layout().home();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y);
		Vector3d p = top.bodyToPlot(new Vector3d(0, home.halfWidth() + 1, 0), new Vector3d());
		return new Vec3(p.x, p.y, p.z);
	}
}
