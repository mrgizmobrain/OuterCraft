package dev.outercraft.galaxy;

import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * Where the ways between a galaxy's island in home's End and the galaxy itself lead (Phase 7f): its exit portal, once
 * its dragon is dead, to the middle of its living world's top face (on dry ground, as near as there is); the frame in
 * the core of that world's moon back to its island, beside its exit portal.
 */
public final class GalaxyArrival {
	private GalaxyArrival() {
	}

	/** Into galaxy {@code galaxy}'s universe, on its living world (galaxy 1 and up); null in a world that has none. */
	public static @Nullable TeleportTransition intoGalaxy(ServerLevel from, int galaxy) {
		ServerLevel level = GalaxyWorlds.level(from.getServer(), galaxy, Galaxies.Part.UNIVERSE);

		if (level == null || !UniverseDimension.is(level)) {
			return null;
		}

		Universe universe = UniverseDimension.universe(level);
		BodySpec world = universe.body(SystemGenerator.HOME);
		int[] dry = dryLanding(world);
		FaceTransform transform = world.faceTransform(CubeFace.POS_Y);
		PlanetTerrain terrain = PlanetTerrain.of(world);
		int ground = terrain.groundOffset(CubeFace.POS_Y, dry[0], dry[1]);
		int y = PlotLayout.SURFACE_Y + (terrain.hasSeas() ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground) + 1;
		int x = transform.originX() + dry[0], z = transform.originZ() + dry[1];

		if (!level.getBlockState(new BlockPos(x, y, z)).canBeReplaced() || !level.getBlockState(new BlockPos(x, y + 1, z)).canBeReplaced()) {
			y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
		}

		return new TeleportTransition(level, new Vec3(x + 0.5, y, z + 0.5), Vec3.ZERO, 0, 0, Relative.union(Relative.DELTA, Relative.ROTATION),
				TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET));
	}

	/** Onto galaxy {@code galaxy}'s island in home's End, beside its exit portal, facing it. */
	public static @Nullable TeleportTransition intoEnd(ServerLevel from, int galaxy) {
		ServerLevel end = from.getServer().getLevel(Level.END);

		if (end == null || galaxy <= 0) {
			return null;
		}

		BlockPos origin = GalaxyFights.origin(Galaxies.shapeSeed(from.getServer().overworld().getSeed()), galaxy);
		int x = origin.getX() + 9, z = origin.getZ();
		// Its chunk made first (the height of one not loaded is the world's bottom).
		end.getChunk(x >> 4, z >> 4);
		int y = end.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);

		// No island there (an End made before the islands were): a platform to stand on.
		if (y <= end.getMinY() + 1) {
			y = 64;
			EndPlatformFeature.createEndPlatform(end, new BlockPos(x, y - 1, z), true);
		}

		return new TeleportTransition(end, new Vec3(x + 0.5, y, z + 0.5), Vec3.ZERO, Direction.WEST.toYRot(), 0,
				Relative.union(Relative.DELTA, Set.of(Relative.X_ROT)), TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET));
	}

	/** The nearest dry ground to the middle of a body's top face (face coordinates); the middle on a world with none. */
	public static int[] dryLanding(BodySpec body) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth() - 8, step = Math.max(4, r / 64);

		for (int ring = 0; ring * step < r; ring++) {
			int d = ring * step;

			for (int k = 0; k < Math.max(1, 8 * ring); k++) {
				double angle = 2 * Math.PI * k / Math.max(1, 8 * ring);
				int x = (int) Math.round(d * Math.cos(angle)), z = (int) Math.round(d * Math.sin(angle));
				int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);

				if (ground != PlanetTerrain.NO_GROUND && (!terrain.hasSeas() || ground > PlanetTerrain.SEA_LEVEL_OFFSET)) {
					return new int[] {x, z};
				}
			}
		}

		return new int[] {0, 0};
	}
}
