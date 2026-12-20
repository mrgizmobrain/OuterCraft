package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.mixin.SpreadingPlacementAccessor;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

/**
 * The game's own structures on planets' faces. The game places them by its structure sets, spread
 * over the world's chunks; here every face is a small square plot, so the sets are handed over with
 * their spacing scaled down ({@link #SPACING}, villages and pillager outposts more), and a structure is only kept where the whole of it lies
 * inside one face's own wedge of its body ({@link #fits}): nothing is built across a cube's edge, or in
 * space. Strongholds are left out (their rings of placement are not random spreads): the way to the End
 * is elsewhere. Which worlds allow which structures beyond their biomes' say is {@link #allows}.
 */
@SuppressWarnings("deprecation") // The game marks exclusion zones as on their way out, but its own sets still use them.
public final class FacedStructures {
	/** Spacing and separation of the game's structure sets are this times theirs: about 2.8x as many per area. */
	public static final double SPACING = 0.6;
	/**
	 * Villages closer still, about 4x as many per area: big as they are, many places on a small face
	 * leave one too near an edge, and a planet should have a few.
	 */
	public static final double VILLAGE_SPACING = 0.5;
	/**
	 * Pillager outposts as close as villages, tried at least this often where one may go (the game's
	 * 0.2), and kept only this much as far (times the game's 10 chunks) from places villages may go:
	 * on small faces villages leave too little room otherwise, and there would be none.
	 */
	public static final double OUTPOST_FREQUENCY = 0.45, OUTPOST_CLEARANCE = 0.3;
	/**
	 * Structures the game sets at a fixed depth (trial chambers, ancient cities) go down as deep under the
	 * ground only in bodies of this half-width and bigger; in smaller ones as much less deep as the body
	 * is smaller, so that the face's wedge, which narrows toward the center, still has room for them.
	 */
	public static final int FULL_DEPTH_HALF_WIDTH = 300;
	/** Trial chambers only in worlds this size and smaller (bigger ones have ancient cities in their depths). */
	public static final double TRIAL_CHAMBERS_UP_TO = 1.5;
	/** A structure keeps at least this many blocks inside its face's edges, so nothing of it touches the seam. */
	public static final int MARGIN = 2;
	/** How far below the ground a structure that settles onto it when built (a shipwreck) may sink. */
	public static final int SETTLE = 8;

	private FacedStructures() {
	}

	/**
	 * A set's spacing and separation scaled down, in chunks: spacing at least 2 (or 1 for sets tried in
	 * every chunk by chance, as mineshafts are, which stay so), separation less than it.
	 */
	public static int[] scaled(int spacing, int separation) {
		return scaled(spacing, separation, SPACING);
	}

	public static int[] scaled(int spacing, int separation, double factor) {
		int s = Math.max(Math.min(spacing, 2), (int) Math.round(spacing * factor));
		int sep = Math.clamp(Math.round(separation * factor), 0, s - 1);
		return new int[] {s, sep};
	}

	/**
	 * Where a structure the game puts at a fixed height starts on a body of this half-width: as far under
	 * the ground as the game has it (its ground being at {@link PlotLayout#SURFACE_Y} too) in bodies of
	 * {@link #FULL_DEPTH_HALF_WIDTH} and up, less deep in smaller ones. Heights above the ground are kept.
	 */
	public static int deepStart(int height, int halfWidth) {
		int depth = PlotLayout.SURFACE_Y - height;

		if (depth <= 0) {
			return height;
		}

		return PlotLayout.SURFACE_Y - (int) Math.round(depth * Math.min(1.0, halfWidth / (double) FULL_DEPTH_HALF_WIDTH));
	}

	/**
	 * The game's structure sets as planets have them: those placed by a random spread, with their spacing
	 * scaled down, and any set one keeps clear of (as pillager outposts keep clear of villages) the scaled
	 * copy of it.
	 */
	public static Stream<Holder<StructureSet>> sets(HolderLookup<StructureSet> all) {
		List<StructureSet> spread = all.listElements().map(Holder::value).filter(set -> set.placement() instanceof RandomSpreadStructurePlacement).toList();
		Map<StructureSet, Holder<StructureSet>> first = new IdentityHashMap<>();

		for (StructureSet set : spread) {
			first.put(set, Holder.direct(scale(set, Map.of())));
		}

		List<Holder<StructureSet>> result = new ArrayList<>();

		for (StructureSet set : spread) {
			result.add(Holder.direct(scale(set, first)));
		}

		return result.stream();
	}

	private static StructureSet scale(StructureSet set, Map<StructureSet, Holder<StructureSet>> scaledSets) {
		RandomSpreadStructurePlacement placement = (RandomSpreadStructurePlacement) set.placement();
		SpreadingPlacementAccessor access = (SpreadingPlacementAccessor) placement;
		boolean villages = set.structures().stream().anyMatch(entry -> entry.structure().is(StructureTags.VILLAGE));
		boolean outposts = set.structures().stream().anyMatch(entry -> name(entry.structure()).equals("pillager_outpost"));
		int[] spacing = scaled(placement.spacing(), placement.separation(), villages || outposts ? VILLAGE_SPACING : SPACING);
		double clearance = outposts ? OUTPOST_CLEARANCE : SPACING;
		Optional<AbstractSpreadingStructurePlacement.ExclusionZone> zone = access.outercraft$exclusionZone().map(old -> {
			Holder<StructureSet> other = scaledSets.get(old.otherSet().value());
			return other == null ? old : new AbstractSpreadingStructurePlacement.ExclusionZone(other, Math.max(1, (int) Math.round(old.chunkCount() * clearance)));
		});
		float frequency = outposts ? Math.max(access.outercraft$frequency(), (float) OUTPOST_FREQUENCY) : access.outercraft$frequency();
		return new StructureSet(set.structures(), new RandomSpreadStructurePlacement(placement.locateOffset(), access.outercraft$frequencyReductionMethod(),
				frequency, access.outercraft$salt(), zone, spacing[0], spacing[1], placement.spreadType()));
	}

	/**
	 * Whether a world allows a structure at all (its biomes then have their say): gas giants none of the
	 * game's; trial chambers only in worlds up to {@link #TRIAL_CHAMBERS_UP_TO}; ocean worlds none of the
	 * game's ocean monuments, as they have their own (see {@link BuriedMonuments#oceanSite}).
	 *
	 * @param name the structure's name, as {@code trial_chambers}
	 */
	public static boolean allows(String name, @Nullable PlanetTraits world, double scale) {
		if (world != null && (world.giant() || world.oceanWorld() && name.equals("monument"))) {
			return false;
		}

		return !name.equals("trial_chambers") || scale <= TRIAL_CHAMBERS_UP_TO + 1e-9;
	}

	/** {@link #allows(String, PlanetTraits, double)} on a kind of world. */
	public static boolean allows(String name, @Nullable PlanetType type, double scale) {
		return allows(name, type == null ? null : type.traits(), scale);
	}

	public static boolean allows(Holder<Structure> structure, @Nullable PlanetTraits world, double scale) {
		return allows(name(structure), world, scale);
	}

	private static String name(Holder<Structure> structure) {
		return structure.unwrapKey().map(ResourceKey::identifier).map(id -> id.getPath()).orElse("");
	}

	/**
	 * Structures kept only if the whole of them fits a face, as a piece left out would break them: deep
	 * ones of rooms that lead into each other, a mansion, a monument, an igloo's basement under it, the alien ones. The
	 * rest (villages, mineshafts, ocean ruins and the like, and those of one piece anyway) can lose pieces
	 * at an edge.
	 */
	public static boolean whole(String name) {
		return switch (name) {
			case "trial_chambers", "ancient_city", "mansion", "monument", "igloo", "crashed_ship", "monolith", "alien_outpost" -> true;
			default -> false;
		};
	}

	/**
	 * As {@link #whole(String)}; and every structure from a mod (or data pack): many are of rooms that lead
	 * into each other (dungeons, taverns, towers), and which can lose a piece is not known.
	 */
	public static boolean whole(Holder<Structure> structure) {
		String namespace = structure.unwrapKey().map(key -> key.identifier().getNamespace()).orElse("minecraft");
		return !namespace.equals("minecraft") && !namespace.equals(OuterCraft.MOD_ID) || whole(name(structure));
	}

	/**
	 * Whether a structure's box lies wholly in one face's own wedge of one body, {@link #MARGIN} inside its
	 * edges: every corner in the same body's plot and face, in a cell that face owns. (A face's wedge
	 * is convex, so its corners being in it puts the whole box in it.)
	 */
	public static boolean fits(Universe universe, BoundingBox box) {
		int minX = box.minX() - MARGIN, maxX = box.maxX() + MARGIN, minZ = box.minZ() - MARGIN, maxZ = box.maxZ() + MARGIN;
		BodySpec body = universe.bodyAt(minX, minZ);

		if (body == null) {
			return false;
		}

		CubeFace face = body.geometry().faceAt(minX);
		FaceTransform map = body.faceTransform(face);

		for (int x : new int[] {minX, maxX}) {
			for (int z : new int[] {minZ, maxZ}) {
				if (universe.bodyAt(x, z) != body || body.geometry().faceAt(x) != face) {
					return false;
				}

				for (int y : new int[] {box.minY(), box.maxY()}) {
					if (!map.ownsPlotCell(x, y, z)) {
						return false;
					}
				}
			}
		}

		return true;
	}
}
