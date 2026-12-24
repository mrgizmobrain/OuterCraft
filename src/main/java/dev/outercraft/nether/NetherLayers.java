package dev.outercraft.nether;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

import dev.outercraft.galaxy.Galaxies;

/**
 * The Nether's three layers (Phase 7d): its floor, the game's Nether; the band above it, with no gravity,
 * where the stars' gateways float; and its roof, the game's Nether again, upside down overhead. Each is
 * an ordinary, upright area of the Nether's map, side by side across z, so blocks, fluids, mobs and light
 * in each work as the game's own; the flip and the slide are in how each is drawn and how things are
 * handed between them, as with a planet's faces.
 *
 * <p>Places are described in the Nether's own space: the band's, which stands still (the galaxy's map is
 * in it). The floor slides along +x through it, the roof along -x, each at {@link #SLIDE_PER_TICK}.
 * <ul>
 * <li>Floor: its map's place is the space's, moved by the slide and over to its area.
 * <li>Band: its map's place is the space's.
 * <li>Roof: turned a half turn about x (y and z reversed), so its ground faces down from {@link #TOP}.
 * </ul>
 * Heights in the space: the floor's terrain below {@link #FLOOR_TOP}, the band to {@link #ROOF_BOTTOM},
 * the roof's terrain above it to {@link #TOP}.
 */
public final class NetherLayers {
	public enum Layer {
		FLOOR, BAND, ROOF
	}

	/** Where the floor gives way to the band, and the band to the roof, in the space's heights. */
	public static final int FLOOR_TOP = 176, ROOF_BOTTOM = FLOOR_TOP + 110;
	/** The roof's own y 0 (its bedrock floor) in the space: its map's height y is the space's {@code TOP - y}. */
	public static final int TOP = ROOF_BOTTOM + FLOOR_TOP;
	/** Each layer's area is this wide across z; the band's is centered on z 0, the floor's below it and the roof's above. */
	public static final int AREA = 20_000_000;
	/** How far the floor and the roof each slide a tick, in blocks (opposite ways). */
	public static final double SLIDE_PER_TICK = 0.05;
	/**
	 * How far round them, in chunks, a player in one layer is sent the others (2026-12-23; until then, as far as they see: with
	 * a view of 32 chunks 6,600 of them). The Nether's fog hides everything past 96 blocks, and a shader pack's past about this.
	 */
	public static final int OTHER_LAYERS_VIEW = 16;
	/** Over this many blocks under the top of a layer's terrain its gravity fades out. */
	public static final double GRAVITY_FADE = 16;

	private NetherLayers() {
	}

	/** Whether a level is the Nether, laid out in layers. */
	public static boolean is(@Nullable Level level) {
		return Galaxies.isNether(level);
	}

	/** The layer whose area a column of the map is in. */
	public static Layer layerAt(double z) {
		return z < -AREA / 2 ? Layer.FLOOR : z >= AREA / 2 ? Layer.ROOF : Layer.BAND;
	}

	/** Whether a height of a layer's map is that layer's own (where its blocks are drawn and handed over from). */
	public static boolean ownHeight(Layer layer, double y) {
		return layer == Layer.BAND ? y >= FLOOR_TOP && y < ROOF_BOTTOM : y < FLOOR_TOP;
	}

	/**
	 * Where a block meant for a cell of the map goes: the cell itself if it is in its layer's own heights,
	 * otherwise the cell of the layer it is seen in, at game time {@code ticks} (a block placed past a layer's
	 * edge, built up out of the floor into the band, say). The layers slide by fractions of a block, so it is
	 * the cell its middle is in there.
	 */
	public static BlockPos placeFor(BlockPos pos, double ticks) {
		Layer layer = layerAt(pos.getZ() + 0.5);

		if (ownHeight(layer, pos.getY())) {
			return pos;
		}

		Vector3d at = toSpace(layer, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, ticks, new Vector3d());
		Layer seen = layerOfHeight(at.y);
		toMap(seen, at.x, at.y, at.z, ticks, at);
		return BlockPos.containing(at.x, at.y, at.z);
	}

	/** The layer a height in the Nether's space is in. */
	public static Layer layerOfHeight(double y) {
		return y < FLOOR_TOP ? Layer.FLOOR : y < ROOF_BOTTOM ? Layer.BAND : Layer.ROOF;
	}

	/** How far a layer has slid along x by game time {@code ticks} (with a fraction, for drawing). */
	public static double slide(Layer layer, double ticks) {
		return switch (layer) {
			case FLOOR -> SLIDE_PER_TICK * ticks;
			case BAND -> 0;
			case ROOF -> -SLIDE_PER_TICK * ticks;
		};
	}

	/** A place in the Nether's space, in a layer's map, at game time {@code ticks}. */
	public static Vector3d toMap(Layer layer, double x, double y, double z, double ticks, Vector3d into) {
		double slid = slide(layer, ticks);
		return switch (layer) {
			case FLOOR -> into.set(x - slid, y, z - AREA);
			case BAND -> into.set(x, y, z);
			case ROOF -> into.set(x - slid, TOP - y, AREA - z);
		};
	}

	/** A place in a layer's map, in the Nether's space, at game time {@code ticks}. */
	public static Vector3d toSpace(Layer layer, double x, double y, double z, double ticks, Vector3d into) {
		double slid = slide(layer, ticks);
		return switch (layer) {
			case FLOOR -> into.set(x + slid, y, z + AREA);
			case BAND -> into.set(x, y, z);
			case ROOF -> into.set(x + slid, TOP - y, AREA - z);
		};
	}

	/** A place in one layer's map, in another's, at game time {@code ticks}. */
	public static Vector3d between(Layer from, Layer to, double x, double y, double z, double ticks, Vector3d into) {
		toSpace(from, x, y, z, ticks, into);
		return toMap(to, into.x, into.y, into.z, ticks, into);
	}

	/** Whether directions are reversed (in y and z) going between two layers: exactly one of them is the roof. */
	public static boolean turned(Layer from, Layer to) {
		return (from == Layer.ROOF) != (to == Layer.ROOF);
	}

	/**
	 * A velocity in one layer's map, in another's: turned if {@link #turned}, with the slide added (things
	 * keep their speed through the space, which the layers slide through).
	 */
	public static Vector3d velocityBetween(Layer from, Layer to, double vx, double vy, double vz, Vector3d into) {
		// Into the space: a layer's map moves at its slide through it.
		double sx = vx + slidePerTick(from), sy = vy, sz = vz;

		if (from == Layer.ROOF) {
			sy = -sy;
			sz = -sz;
		}

		into.set(sx - slidePerTick(to), sy, sz);

		if (to == Layer.ROOF) {
			into.y = -into.y;
			into.z = -into.z;
		}

		return into;
	}

	private static double slidePerTick(Layer layer) {
		return slide(layer, 1);
	}

	/** A yaw (degrees) in one layer's map, in another's: reversing z turns a heading round from {@code yaw} to {@code 180 - yaw}. */
	public static float yawBetween(Layer from, Layer to, float yaw) {
		return turned(from, to) ? Mth.wrapDegrees(180 - yaw) : yaw;
	}

	/** A pitch (degrees) in one layer's map, in another's: reversing y turns looking up into looking down. */
	public static float pitchBetween(Layer from, Layer to, float pitch) {
		return turned(from, to) ? -pitch : pitch;
	}

	/**
	 * The layer a place in the map has moved into, if it has left its own: out of the top of the floor's
	 * terrain into the band, out of either side of the band, out of the bottom of the roof's (which is its
	 * map's top, as it is upside down). Null if it is still in its own.
	 */
	public static @Nullable Layer leftFor(double x, double y, double z) {
		Layer layer = layerAt(z);
		return switch (layer) {
			case FLOOR -> y >= FLOOR_TOP ? Layer.BAND : null;
			case BAND -> y < FLOOR_TOP ? Layer.FLOOR : y >= ROOF_BOTTOM ? Layer.ROOF : null;
			// The roof's map heights are reversed: its edge with the band is at TOP - ROOF_BOTTOM = FLOOR_TOP.
			case ROOF -> y > TOP - ROOF_BOTTOM ? Layer.BAND : null;
		};
	}

	/**
	 * How much of the game's gravity there is at a place in the map: all of it in the floor's and the
	 * roof's terrain, fading out over {@link #GRAVITY_FADE} blocks below the edge of the band, and none in
	 * the band.
	 */
	public static double gravityAt(double y, double z) {
		Layer layer = layerAt(z);

		if (layer == Layer.BAND) {
			return 0;
		}

		// Both are upright in their own maps, with their edge with the band at FLOOR_TOP.
		double below = FLOOR_TOP - y;
		return below >= GRAVITY_FADE ? 1 : below <= 0 ? 0 : below / GRAVITY_FADE;
	}
}
