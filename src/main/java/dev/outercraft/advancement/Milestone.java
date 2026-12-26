package dev.outercraft.advancement;

import java.util.Locale;

import com.mojang.serialization.Codec;

import org.jspecify.annotations.Nullable;

import net.minecraft.util.StringRepresentable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.PlanetType;

/**
 * What a player can do in an OuterCraft world that an advancement may ask for, by the name its file gives it (see
 * {@link MilestoneTrigger}). What the game has a trigger of its own for, such as having an item, is not here.
 */
public enum Milestone implements StringRepresentable {
	/** Being in an OuterCraft world at all. */
	BEGUN,

	/** Over an edge: from one side of a planet or moon onto the next. */
	OVER_AN_EDGE,
	/** On the ground of each side of the planet the world's players begin on (Cradle, or with a harsh start another star's). */
	TOP_SIDE, BOTTOM_SIDE, EAST_SIDE, WEST_SIDE, SOUTH_SIDE, NORTH_SIDE,

	/** Out of every sky: in space, by something in orbit, or between the stars. */
	SPACE,
	/** At a rock of an asteroid cluster, near enough to hold on to it. */
	ASTEROID,
	/** Inside a space station. */
	SPACE_STATION,
	/** Past the edge of a star's system. */
	BETWEEN_THE_STARS,

	/** On the ground of Cradle's moon. */
	PEBBLE,
	/** In the hollow in that moon's middle, where the End portal is. */
	PEBBLES_CORE,
	/** On the ground of another planet than the one the world's players begin on. */
	OTHER_PLANET,
	/** On the bigger, and on the smaller, of two planets that circle each other. */
	FIRST_TWIN, SECOND_TWIN,
	/** On the ground of a planet of each kind (a gas giant's clouds count as ground). */
	TEMPERATE_PLANET, OCEAN_PLANET, DESERT_PLANET, SCORCHED_PLANET, HOTHOUSE_PLANET, FROZEN_PLANET, GAS_GIANT,
	/** On an island under a gas giant's clouds. */
	UNDER_A_GIANTS_CLOUDS,
	/** Down in a frozen world's warm depths. */
	WARM_DEPTHS,
	/** In the water under an icy moon's crust. */
	HIDDEN_OCEAN,

	/** On a star. */
	STAR,
	/** Down through a star's sea into the Nether. */
	NETHER_BY_STAR,
	/** On the ground of the Nether's roof, which hangs upside down. */
	NETHERS_ROOF,
	/** Out of the Nether by the gateway of another star than the one the world's players begin round. */
	OTHER_STARS_GATEWAY,
	/** On the ground of a planet or moon of another star than that one. */
	OTHER_STARS_WORLD,
	/** On Cradle, in a world whose players begin round another star. */
	CRADLE_FROM_AFAR,
	/** Into a black hole. */
	BLACK_HOLE,

	/** On another galaxy's island in the End. */
	GALAXYS_ISLAND,
	/** Among another galaxy's stars. */
	OTHER_GALAXY,

	/** In good air made by the plants of a room closed off where the world's own is bad. */
	OWN_AIR,
	/** On a world whose air is not good as a tree grows on it. */
	TREE_GROWN,
	/** On a world as rain begins to fall on it, by what has grown there. */
	RAIN_MADE,
	/** On a world as its air turns good, by what has grown there. */
	GOOD_AIR_MADE,

	/** Under the open sky while the star in it is wholly hidden. */
	TOTAL_ECLIPSE,
	/** Looking one of an eclipse's Watchers in the eye. */
	WATCHER_STARED_AT,
	/** Near where a meteor strikes. */
	METEOR_STRIKE;

	public static final Codec<Milestone> CODEC = StringRepresentable.fromEnum(Milestone::values);

	private final String name = name().toLowerCase(Locale.ROOT);

	@Override
	public String getSerializedName() {
		return name;
	}

	/** Being on a side of the planet the world's players begin on. */
	static Milestone side(CubeFace face) {
		return switch (face) {
			case POS_Y -> TOP_SIDE;
			case NEG_Y -> BOTTOM_SIDE;
			case POS_X -> EAST_SIDE;
			case NEG_X -> WEST_SIDE;
			case POS_Z -> SOUTH_SIDE;
			case NEG_Z -> NORTH_SIDE;
		};
	}

	/** Being on a planet of a kind; null for the moons' kinds. */
	public static @Nullable Milestone planet(PlanetType kind) {
		return switch (kind) {
			case TEMPERATE -> TEMPERATE_PLANET;
			case OCEAN -> OCEAN_PLANET;
			case DESERT -> DESERT_PLANET;
			case SCORCHED -> SCORCHED_PLANET;
			case HOTHOUSE -> HOTHOUSE_PLANET;
			case FROZEN -> FROZEN_PLANET;
			case GAS_GIANT -> GAS_GIANT;
			case ROCKY_MOON, ICY_MOON, VOLCANIC_MOON -> null;
		};
	}
}
