package dev.outercraft.universe;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.PlanetTraits.Feature;
import dev.outercraft.universe.PlanetTraits.Sea;
import dev.outercraft.universe.PlanetType.Air;

/**
 * What a world is like by the rules of Phase 8 (the generators' last layer, {@link SystemGenerator#RULES_TRAITS}): its
 * traits from how warm and how big it is, its system's star ({@link SystemTraits}) and its own seed, so two alike
 * worlds still differ. Pure math, so server and client agree.
 *
 * <p>The ten kinds of world are named points among the traits. A planet's warmth and size put it among them: where the
 * rules before drew a hard line (a desert inside it, an ocean world outside), the line is soft, and each world's seed
 * moves it a little, so a world near one is between the two: a half-frozen desert, an ocean world with more land than
 * most. Its traits are the kinds' traits, blended by how near it is to each; but what is chosen, not measured (its
 * seas, its air, its features), is the nearest kind's, so no world is a muddle of all of them. A world is called by the
 * kind it is nearest ({@link PlanetTraits#type}).
 *
 * <p>Its star changes all its worlds together: a young system's are more volcanic and their life thin or not yet
 * begun; an old one's quieter and their life richer; a system rich in metals has richer ground.
 */
public final class PlanetGenerator {
	/** How soft the lines between warmths are: the share of each line's warmth over which a world goes from one side to the other. */
	static final double WARMTH_SOFT = 0.03;
	/** How soft the lines between sizes are, half-width blocks at 1x. */
	static final double SIZE_SOFT = 10;
	/** How far a world's own seed moves it from where its warmth and size put it: a share of each, either way. */
	static final double WARMTH_SPREAD = 0.08, SIZE_SPREAD = 0.16;
	/** A kind nearer than this share is left out of a world's blend: no world is a little of everything. */
	static final double LEAST_SHARE = 0.08;
	/** A world as big as this (half-width at 1x) holds its air as the kinds' points do; a bigger one more, a smaller one less. */
	static final double AIR_SIZE = 112;
	/** Air thinner than this is none, and thinner than this is thin. */
	static final double NO_AIR = 0.12, THIN_AIR = 0.68;
	/** Air this poisonous or more can't be breathed: toxic, however thin (below it, a light haze over breathable air). */
	static final double TOXIC_AIR = 0.2;

	private PlanetGenerator() {
	}

	/**
	 * A planet's traits.
	 *
	 * @param warmth how warm it is against Cradle ({@link PlanetType#warmth})
	 */
	public static PlanetTraits planet(BodySpec body, double warmth, SystemTraits system) {
		return planet(body, warmth, system, SystemGenerator.RULES_TRAITS);
	}

	/**
	 * A planet's traits.
	 *
	 * @param warmth how warm it is against Cradle ({@link PlanetType#warmth})
	 * @param rules  the world's generation rules. Since {@link SystemGenerator#RULES_LIFE_SETS_AIR} a world green enough to be
	 *               terraformed ({@link #GREEN_ENOUGH}) breathes as Cradle does, however thin its air would be; one whose
	 *               air stays thin has little growing on it ({@link #THIN_AIR_LIFE}). Since {@link SystemGenerator#RULES_VARIED} worlds
	 *               of one kind differ more ({@link #varied})
	 */
	public static PlanetTraits planet(BodySpec body, double warmth, SystemTraits system, int rules) {
		boolean lifeSetsAir = rules >= SystemGenerator.RULES_LIFE_SETS_AIR;
		Map<PlanetType, Double> shares = shares(body, warmth);

		// Giants are giants: gas all the way down, nothing between.
		if (shares.getOrDefault(PlanetType.GAS_GIANT, 0.0) >= 0.5) {
			PlanetTraits giant = PlanetTraits.of(PlanetType.GAS_GIANT, warmth);
			giant = withMetals(giant, giant.metals() * system.metals());
			// A giant close in is locked to its star too.
			return locks(body, system) ? withFeature(giant, Feature.LOCKED) : giant;
		}

		shares.remove(PlanetType.GAS_GIANT);
		trim(shares);
		PlanetType nearest = nearest(shares);
		double airDensity = 0, toxicity = 0, oceanShare = 0, ice = 0, dryness = 0, volcanism = 0, metals = 0, life = 0, lifeBelow = 0;
		Map<Sea, Double> seas = new EnumMap<>(Sea.class);
		Map<Feature, Double> features = new EnumMap<>(Feature.class);

		for (Map.Entry<PlanetType, Double> entry : shares.entrySet()) {
			PlanetTraits point = PlanetTraits.of(entry.getKey(), warmth);
			double share = entry.getValue();
			airDensity += share * point.airDensity();
			toxicity += share * point.toxicity();
			oceanShare += share * point.oceanShare();
			ice += share * point.ice();
			dryness += share * point.dryness();
			volcanism += share * point.volcanism();
			metals += share * point.metals();
			life += share * point.life();
			lifeBelow += share * point.lifeBelow();
			seas.merge(point.sea(), share, Double::sum);

			for (Feature feature : point.features()) {
				features.merge(feature, share, Double::sum);
			}
		}

		if (rules >= SystemGenerator.RULES_VARIED) {
			// Worlds of one kind differ: more sea or less, drier or colder, more restless, richer or poorer ground and life.
			oceanShare = Math.clamp(oceanShare + SEAS_VARY * (2 * unit(body.seed(), 9) - 1) * Math.min(oceanShare, 1 - oceanShare), 0.03, 0.93);
			dryness += dryness < 0.3 && ice < 0.3 ? DRIER * Math.max(0, 2 * unit(body.seed(), 10) - 1) : 0;
			ice += ice < 0.3 && life > 0 ? COLDER * Math.clamp(1 - warmth, 0, 0.3) * unit(body.seed(), 11) : 0;
			volcanism = Math.min(1, volcanism + RESTLESS * unit(body.seed(), 12) * unit(body.seed(), 12));
			metals *= 0.65 + 0.75 * unit(body.seed(), 13);
			life *= 0.85 + 0.3 * unit(body.seed(), 14);
		}

		// A stronger pull holds more air, and each world's seed a little more or less.
		double size = PlanetType.size(body);
		airDensity *= Math.clamp(Math.sqrt(size / AIR_SIZE), 0.7, 1.3) * (0.85 + 0.3 * unit(body.seed(), 4));
		Sea sea = most(seas, Sea.class);
		Air air = sea == Sea.LAVA || toxicity >= TOXIC_AIR ? Air.TOXIC : airDensity < NO_AIR ? Air.NONE : airDensity < THIN_AIR ? Air.THIN : Air.BREATHABLE;

		if (air == Air.NONE && sea == Sea.WATER) {
			// No air, no open water: its basins are dry.
			sea = Sea.NONE;
		}

		// A young star's worlds are restless, an old one's quiet; life takes a while to begin, and grows richer on.
		volcanism = Math.clamp((volcanism + 0.5 * system.youth()) * (1 - 0.4 * system.oldness()), 0, 1);
		double aging = (1 - system.youth()) * (1 + 0.3 * system.oldness());
		life = air.breathable() ? Math.clamp(life * aging, 0, MOST_LIFE) : 0;
		lifeBelow = Math.clamp(lifeBelow * aging, 0, 1);

		// Asked for on 2026-12-21: "planets generated with enough plant life to be terraformed should be full atmosphere
		// planets; don't generate very much plant life on planets that should have thin or no atmosphere".
		if (lifeSetsAir && air == Air.THIN) {
			if (greenery(life, dryness, ice) >= GREEN_ENOUGH) {
				air = Air.BREATHABLE;
				airDensity = Math.max(airDensity, THIN_AIR);
			} else {
				life = Math.min(life, THIN_AIR_LIFE);
			}
		}
		metals *= system.metals();
		Set<Feature> chosen = EnumSet.noneOf(Feature.class);

		for (Map.Entry<Feature, Double> entry : features.entrySet()) {
			if (entry.getValue() >= 0.5) {
				chosen.add(entry.getKey());
			}
		}

		// Craters last only where no air wears them down.
		if (air != Air.NONE) {
			chosen.remove(Feature.CRATERS);
		}

		// Phase 8f's four: locked close round its star; crystals where metals are rich; a middling or big rocky world now and
		// then hollow, its life all in its caverns; and fungi in place of trees, most often in a dim star's light.
		if (locks(body, system)) {
			chosen.add(Feature.LOCKED);
		}

		if (metals >= CRYSTAL_METALS && unit(body.seed(), 6) < Math.min(CRYSTAL_MOST, (metals - CRYSTAL_METALS) / CRYSTAL_SPREAD + 0.15)) {
			chosen.add(Feature.CRYSTALS);
		}

		if (size >= HOLLOW_SIZE && sea != Sea.LAVA && oceanShare < 0.6 && !chosen.contains(Feature.FROZEN_CAVERNS) && unit(body.seed(), 7) < HOLLOW_CHANCE) {
			chosen.add(Feature.HOLLOW);
			chosen.add(Feature.FROZEN_CAVERNS);
			life = 0;
			lifeBelow = 1;
		}

		if (life >= 0.5 && dryness < 0.4 && ice < 0.4 && unit(body.seed(), 8) < (system.temperature() < DIM_STAR ? FUNGAL_DIM : FUNGAL_CHANCE)) {
			chosen.add(Feature.FUNGAL);
		}

		return new PlanetTraits(nearest, warmth, air, air == Air.NONE ? 0 : airDensity, toxicity, sea,
				oceanShare, ice, dryness, volcanism, metals, life, lifeBelow, chosen);
	}

	/**
	 * How worlds of one kind differ (since {@link SystemGenerator#RULES_VARIED}): their share of sea by up to this much of what it is
	 * (or of their land, if they have less of that); how much drier a mild one may be; how much ice one cooler than Cradle may have,
	 * per unit it is cooler; and how much more volcanic any may be.
	 */
	static final double SEAS_VARY = 0.75, DRIER = 0.3, COLDER = 1.2, RESTLESS = 0.35;

	/** How green a world with this much life is, 0 to about 1.4: its life, less where it is dry or frozen (a desert's life is mostly scrub). */
	static double greenery(double life, double dryness, double ice) {
		return life * (1 - 0.6 * dryness) * (1 - ice);
	}

	/** A world this green or more is green enough to have been terraformed ({@link #greenery}): its air is breathable. */
	static final double GREEN_ENOUGH = 0.7;
	/** The most life a world whose air stays thin has (lifeless below 0.5, thinned biomes over most of it here). */
	static final double THIN_AIR_LIFE = 0.55;

	/** The richest life, round an old star (Cradle's being 1). */
	static final double MOST_LIFE = 1.4;
	/** Crystals: from how rich in metals, how much likelier the richer, and at most how likely. */
	static final double CRYSTAL_METALS = 1.25, CRYSTAL_SPREAD = 1.2, CRYSTAL_MOST = 0.7;
	/** Hollow worlds: from how big (half-width at 1x), and how likely. */
	static final double HOLLOW_SIZE = 112, HOLLOW_CHANCE = 0.2;
	/** Fungal worlds: how likely round a dim star (cooler than this, kelvin) and round others. */
	static final double DIM_STAR = 4500, FUNGAL_DIM = 0.35, FUNGAL_CHANCE = 0.1;

	/**
	 * Whether a planet keeps one face to its star: close enough in to be locked by its pull ({@link SystemTraits#lockingReach}),
	 * as round a red dwarf its warm worlds all are. Not in a galaxy's first system (home's planets keep their days), nor one of
	 * a pair of twins, which are locked to each other instead.
	 */
	public static boolean locks(BodySpec body, SystemTraits system) {
		if (body.kind() != BodySpec.Kind.PLANET || body.isHomeSystem() || body.orbit() == null || body.isTwin()) {
			return false;
		}

		double out = body.orbit().semiMajorAxis() / (GravityField.HOME_ORBIT_RADIUS * body.scale() * body.orbits());
		return out < system.lockingReach();
	}

	/** The face a locked planet keeps toward its star. */
	public static CubeFace lockedFace(BodySpec body) {
		return CubeFace.ALL[(int) Math.floorMod(body.seed() ^ 0x10C4_ED5L, (long) CubeFace.ALL.length)];
	}

	/**
	 * A moon's traits: as before Phase 8, icy round a gas giant (volcanic close in, kneaded by its pull), volcanic close
	 * to a big planet, rocky otherwise; how volcanic by how close it is and how young its star; as rich in metal as its
	 * system.
	 *
	 * @param planet its planet's traits
	 * @param warmth how warm its planet is
	 */
	public static PlanetTraits moon(BodySpec moon, BodySpec parent, PlanetTraits planet, double warmth, SystemTraits system) {
		if (moon.isPebble() || moon.orbit() == null) {
			return PlanetTraits.of(PlanetType.ROCKY_MOON, warmth);
		}

		double reach = PlanetType.TIDAL * parent.ceilingRadius(), near = reach / moon.orbit().semiMajorAxis();
		boolean close = near >= 1;
		PlanetType type = planet.giant() ? close ? PlanetType.VOLCANIC_MOON : PlanetType.ICY_MOON
				: close && PlanetType.size(parent) >= PlanetType.BIG ? PlanetType.VOLCANIC_MOON : PlanetType.ROCKY_MOON;
		PlanetTraits point = PlanetTraits.of(type, warmth);
		// Kneaded the harder the closer; and the younger, the hotter inside.
		double volcanism = type == PlanetType.VOLCANIC_MOON ? Math.clamp(0.6 + 0.4 * (near - 1), 0.6, 1) : 0.3 * system.youth();
		return new PlanetTraits(type, warmth, point.air(), point.airDensity(), point.toxicity(), point.sea(), point.oceanShare(), point.ice(), point.dryness(),
				volcanism, point.metals() * system.metals(), point.life(), point.lifeBelow(), point.features());
	}

	/**
	 * How near a planet is to each kind of world, shares that add up to 1: by the lines the rules before drew between
	 * them (warmth: hot, warm, mild, cold, past the frost line; size: small, middling, big), made soft, and moved a
	 * little by its seed. A middling world in the mild zone is between an ocean world and one like Cradle, by its seed.
	 */
	static Map<PlanetType, Double> shares(BodySpec body, double warmth) {
		double w = warmth * (1 + WARMTH_SPREAD * (unit(body.seed(), 1) - 0.5));
		double s = PlanetType.size(body) * (1 + SIZE_SPREAD * (unit(body.seed(), 2) - 0.5));
		double wet = unit(body.seed(), 3);
		double hot = above(w, PlanetType.HOT), warm = above(w, PlanetType.WARM) - hot, mild = above(w, PlanetType.COOL) - above(w, PlanetType.WARM);
		double cold = above(w, PlanetType.FROST_LINE) - above(w, PlanetType.COOL), frost = 1 - above(w, PlanetType.FROST_LINE);
		double big = 1 / (1 + Math.exp(-(s - PlanetType.BIG) / SIZE_SOFT)), small = 1 / (1 + Math.exp(-(PlanetType.SMALL - s) / SIZE_SOFT));
		double middling = Math.max(0, 1 - big - small);
		Map<PlanetType, Double> shares = new EnumMap<>(PlanetType.class);
		shares.put(PlanetType.HOTHOUSE, (hot + warm) * big);
		shares.put(PlanetType.SCORCHED, hot * (1 - big) + warm * small);
		shares.put(PlanetType.DESERT, warm * middling + mild * small + cold * middling);
		shares.put(PlanetType.OCEAN, mild * (big + middling * wet));
		shares.put(PlanetType.TEMPERATE, mild * middling * (1 - wet));
		shares.put(PlanetType.FROZEN, cold * (small + big) + frost * (1 - big));
		shares.put(PlanetType.GAS_GIANT, frost * big);
		return shares;
	}

	/** The kind of world a planet comes out as ({@link PlanetTraits#type}), without working out the rest of what it is like. */
	static PlanetType kind(BodySpec body, double warmth) {
		Map<PlanetType, Double> shares = shares(body, warmth);

		if (shares.getOrDefault(PlanetType.GAS_GIANT, 0.0) >= 0.5) {
			return PlanetType.GAS_GIANT;
		}

		shares.remove(PlanetType.GAS_GIANT);
		return nearest(shares);
	}

	/** Leaves out the kinds a world is hardly near ({@link #LEAST_SHARE}), and makes the rest add up to 1 again. */
	private static void trim(Map<PlanetType, Double> shares) {
		PlanetType nearest = nearest(shares);
		shares.entrySet().removeIf(e -> e.getKey() != nearest && e.getValue() < LEAST_SHARE);
		double total = shares.values().stream().mapToDouble(Double::doubleValue).sum();
		shares.replaceAll((type, share) -> share / total);
	}

	/** The kind a world is nearest. */
	private static PlanetType nearest(Map<PlanetType, Double> shares) {
		return most(shares, PlanetType.class);
	}

	private static <E extends Enum<E>> E most(Map<E, Double> shares, Class<E> of) {
		E best = null;

		for (E e : of.getEnumConstants()) {
			if (shares.containsKey(e) && (best == null || shares.get(e) > shares.get(best))) {
				best = e;
			}
		}

		return best;
	}

	/** How far over a line of warmth a world is, 0 well under it to 1 well over, soft over {@link #WARMTH_SOFT} of it. */
	private static double above(double warmth, double line) {
		return 1 / (1 + Math.exp(-(warmth - line) / (WARMTH_SOFT * line)));
	}

	private static PlanetTraits withFeature(PlanetTraits t, Feature feature) {
		Set<Feature> features = EnumSet.of(feature);
		features.addAll(t.features());
		return new PlanetTraits(t.type(), t.warmth(), t.air(), t.airDensity(), t.toxicity(), t.sea(), t.oceanShare(), t.ice(), t.dryness(), t.volcanism(),
				t.metals(), t.life(), t.lifeBelow(), features);
	}

	private static PlanetTraits withMetals(PlanetTraits t, double metals) {
		return new PlanetTraits(t.type(), t.warmth(), t.air(), t.airDensity(), t.toxicity(), t.sea(), t.oceanShare(), t.ice(), t.dryness(), t.volcanism(),
				metals, t.life(), t.lifeBelow(), t.features());
	}

	/** A number from 0 to 1 of a body's own, for one thing about it ({@code which}). */
	static double unit(long seed, int which) {
		long z = seed * 0x9E3779B97F4A7C15L + which * 0xD1B54A32D192ED03L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		z ^= z >>> 31;
		return (z >>> 11) * 0x1.0p-53;
	}
}
