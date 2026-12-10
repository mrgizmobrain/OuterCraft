package dev.outercraft.api;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * Where a place in the OuterCraft universe is: which body, and on which of its faces, in the space
 * around it, or on an orbiting plot (a space station's or asteroid's patch of blocks going round it).
 *
 * @param body the body's name, as the game shows it (the F3 screen, {@code /oc system})
 * @param bodyIndex the body's number among every star system's bodies (home's are 0 to 31, Cradle 0 and its star 2; the system round
 *     the galaxy's star number n has n × 32 to n × 32 + 31); stable for a world
 * @param bodyHalfWidth half the width of the body's cube, in blocks (its ground is about this far from its center)
 * @param kind on a face, in space, or on an orbiting plot
 * @param face for {@link Kind#SURFACE}, which face of the cube, named by which way it faces from the
 *     body's center in the body's own axes ({@code UP} is the top face, {@code EAST} the one along +x, and so on);
 *     otherwise null
 * @param plot for {@link Kind#ORBITING_PLOT}, the plot's name; otherwise null
 * @param positionInBody the place as an offset from the body's center, in the body's own axes (which
 *     turn with it); for an orbiting plot, from the plot's middle
 */
public record Place(String body, int bodyIndex, int bodyHalfWidth, Kind kind, @Nullable Direction face, @Nullable String plot, Vec3 positionInBody) {
	public enum Kind {
		/** On (or in, or above) one of a body's faces: in that face's map of blocks. */
		SURFACE,
		/** In the empty space around a body, where nothing is built. */
		SPACE,
		/** On an orbiting plot, a patch of blocks going round a body. */
		ORBITING_PLOT
	}

	/** Whether this is on a body's face (see {@link Kind#SURFACE}). */
	public boolean onSurface() {
		return kind == Kind.SURFACE;
	}
}
