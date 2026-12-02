package dev.outercraft.client.compat.sodium;

import org.jspecify.annotations.Nullable;

import dev.outercraft.client.render.seam.WaterFold;

/**
 * Water on a cube edge being built by Sodium, folded over the edge as it is written (see {@link WaterFold}).
 * Set around one fluid build on a worker thread.
 */
public final class FluidFold {
	private static final ThreadLocal<@Nullable FluidFold> CURRENT = new ThreadLocal<>();

	public final WaterFold fold;
	/** Set while the top's mirrored copy is being written, which is not folded again. */
	public boolean copying;

	private FluidFold(WaterFold fold) {
		this.fold = fold;
	}

	/** Quads written until {@link #end} are folded (nothing is if {@code fold} is null). */
	public static void begin(@Nullable WaterFold fold) {
		if (fold == null) {
			CURRENT.remove();
		} else {
			CURRENT.set(new FluidFold(fold));
		}
	}

	public static void end() {
		CURRENT.remove();
	}

	/** The fold of the water being written, unless none or its top's copy is. */
	public static @Nullable FluidFold active() {
		FluidFold current = CURRENT.get();
		return current == null || current.copying ? null : current;
	}
}
