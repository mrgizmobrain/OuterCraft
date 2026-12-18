package dev.outercraft.worldgen.alien;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;

/**
 * The kinds of alien structure, and how often each is found on each kind of world: the harder a world is
 * to reach or to live on, the more often (as with all it gives). A placement chosen by the structure's
 * set (see its {@code structure_set}) is kept with this chance.
 */
public enum AlienKind implements StringRepresentable {
	/** A crashed ship: a long hull half buried at the end of the trench it gouged, torn open, its vault holding the end city's loot. */
	CRASHED_SHIP("crashed_ship"),
	/** A tall dark pillar standing alone, with a sealed chamber under it holding a stronghold's loot, reached by a hidden ladder, and the end city's loot sealed in the pillar's top band. */
	MONOLITH("monolith"),
	/** An abandoned station on an airless world: a glass dome, sealed, with a greenhouse that keeps its air, an airlock, broken machines and supplies. */
	OUTPOST("alien_outpost");

	public static final Codec<AlienKind> CODEC = StringRepresentable.fromEnum(AlienKind::values);

	private final String name;

	AlienKind(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}

	/**
	 * The chance a placement of this kind is kept on a world (null for the star): none on gas giants; outposts only where
	 * there is no air; the others rarest under air like Cradle's, commoner under thin air, commonest where none can be
	 * breathed.
	 */
	public double chance(@Nullable PlanetTraits world) {
		if (world == null || world.giant()) {
			return 0;
		}

		if (this == OUTPOST) {
			return world.air() == PlanetType.Air.NONE ? 0.7 : 0;
		}

		return switch (world.air()) {
			case BREATHABLE -> 0.1;
			case THIN -> 0.4;
			default -> 0.6;
		};
	}

	/** {@link #chance(PlanetTraits)} on a kind of world. */
	public double chance(@Nullable PlanetType type) {
		return chance(type == null ? null : type.traits());
	}
}
