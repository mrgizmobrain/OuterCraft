package dev.outercraft.client.compat.sodium;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;

/**
 * A Sodium quad's corners, in either of the Sodium versions OuterCraft runs with: 0.9.3 renamed the
 * getters (to sodium$getX and so on); 0.9.2, which Voxy 0.2.20 needs, has the old names.
 */
public final class QuadCorners {
	private static final MethodHandle X = getter("X"), Y = getter("Y"), Z = getter("Z");

	private QuadCorners() {
	}

	private static MethodHandle getter(String axis) {
		MethodHandles.Lookup lookup = MethodHandles.publicLookup();
		MethodType type = MethodType.methodType(float.class, int.class);

		try {
			return lookup.findVirtual(ModelQuadView.class, "sodium$get" + axis, type);
		} catch (ReflectiveOperationException e) {
			try {
				return lookup.findVirtual(ModelQuadView.class, "get" + axis, type);
			} catch (ReflectiveOperationException f) {
				throw new IllegalStateException("No getter for a Sodium quad's " + axis, f);
			}
		}
	}

	public static float x(ModelQuadView quad, int i) {
		return get(X, quad, i);
	}

	public static float y(ModelQuadView quad, int i) {
		return get(Y, quad, i);
	}

	public static float z(ModelQuadView quad, int i) {
		return get(Z, quad, i);
	}

	private static float get(MethodHandle getter, ModelQuadView quad, int i) {
		try {
			return (float) getter.invokeExact(quad, i);
		} catch (Throwable e) {
			throw new IllegalStateException(e);
		}
	}
}
