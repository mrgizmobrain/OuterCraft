package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.WorldMemory;
import dev.outercraft.environment.RoomFinder;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.text.Words;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * A harsh start, for a challenge (asked for on 2026-12-25: "make it so the planet the player first starts on is a thin air
 * harsh planet as a way to add extra challenge. Maybe it could be a random system and planet"). A world made with it (a
 * choice on its Customize screen, saved with its generator) is the same as any other, but its players begin, and come back
 * to life, on a desert planet of another star, picked by the world's seed.
 *
 * <p>Harsh, but never hopeless. The planet's air is thin ({@link dev.outercraft.environment.ThinAir}), so it isn't one where
 * the cold kills in a minute as well (a frozen world), nothing grows, or a side is always dark. One begins where trees grow,
 * as without wood nothing can be made, in the morning, and round one of the {@link #NEAREST} stars nearest home's: far enough
 * to be another place altogether, but with Cradle, and the way to the End in its moon, in reach of a good flight, or of a
 * short one through the Nether's band. Pure math from the seed, so it is always the same place.
 */
public final class HarshStart {
	/** It is round one of this many stars, those nearest home's. */
	static final int NEAREST = 40;
	/** Woods are looked for on a square of this many places a side; one begins where this many or more of them have trees. */
	private static final int ACROSS = 5, WOODS = 16;
	/** The time of day there as the world begins: morning, from the first (in ticks after sunrise) to the second. */
	static final double MORNING_FROM = 300, MORNING_TO = 5000;
	private static final long SALT = 0x4A25_57A7L;

	/** Biomes with trees, of those a desert world may have. */
	private static final Set<PlanetBiome> WOODED = EnumSet.of(PlanetBiome.SAVANNA, PlanetBiome.SAVANNA_PLATEAU, PlanetBiome.WOODED_BADLANDS, PlanetBiome.FOREST,
			PlanetBiome.TAIGA);

	private static final Map<Universe, Optional<Place>> PLACES = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	/** Where one begins: a place on a face of a planet of another star, in face coordinates. */
	public record Place(Universe system, BodySpec body, CubeFace face, int x, int z) {
		/** The chunk of the world it is in. */
		public ChunkPos chunk() {
			FaceTransform map = body.faceTransform(face);
			return new ChunkPos(SectionPos.blockToSectionCoord(map.originX() + x), SectionPos.blockToSectionCoord(map.originZ() + z));
		}
	}

	private HarshStart() {
	}

	/** Where a world with a harsh start begins, by its home system (made from the world's seed); null if no star near home's has such a place. */
	public static @Nullable Place of(Universe home) {
		return PLACES.computeIfAbsent(home, h -> Optional.ofNullable(Universe.within(h, () -> pick(h)))).orElse(null);
	}

	/** The planet a world's players begin on: Cradle, or with a harsh start another star's. ({@code overworld}: that of an OuterCraft world.) */
	public static BodySpec beginning(ServerLevel overworld) {
		Universe home = UniverseDimension.universe(overworld);
		Place place = overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator && generator.harshStart() ? of(home) : null;
		return place != null ? place.body() : home.home();
	}

	/** Finds that planet again as a world is opened: it takes a moment, which should not be one of play. */
	public static void opened(MinecraftServer server) {
		if (UniverseDimension.is(server.overworld())) {
			beginning(server.overworld());
		}
	}

	private static @Nullable Place pick(Universe home) {
		Random random = new Random(home.seed() ^ SALT);

		for (int number : near(home, random)) {
			Universe system = home.systemFor(number);

			if (system == null) {
				continue;
			}

			List<BodySpec> worlds = new ArrayList<>(system.bodies().stream().filter(body -> suits(system, body)).toList());
			Collections.shuffle(worlds, random);

			for (BodySpec world : worlds) {
				Place place = place(system, world, random);

				if (place != null) {
					return place;
				}
			}
		}

		return null;
	}

	/** The numbers of the systems nearest home, in any order. */
	static List<Integer> near(Universe home, Random random) {
		Interstellar map = Interstellar.of(home);
		Vector3d at = map.place(0);
		List<Integer> near = new ArrayList<>();

		for (double reach = 8 * map.edge(); near.size() < NEAREST && reach < 200 * map.edge(); reach *= 1.5) {
			near.clear();
			map.near(at.x, at.y, at.z, reach, near::add);
			near.remove(Integer.valueOf(0));
		}

		near.sort(Comparator.comparingDouble((Integer i) -> map.place(i).distance(at)).thenComparing(i -> i));
		List<Integer> picked = new ArrayList<>(near.subList(0, Math.min(NEAREST, near.size())));
		Collections.shuffle(picked, random);
		return picked;
	}

	/** Whether a body is a harsh world one can live on: a desert with thin air, life, and days and nights. */
	static boolean suits(Universe system, BodySpec body) {
		PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? system.traits(body) : null;
		return world != null && world.type() == PlanetType.DESERT && world.dry() && world.air() == PlanetType.Air.THIN && !world.lifeless() && !world.frozen()
				&& !world.has(PlanetTraits.Feature.HOLLOW) && !world.has(PlanetTraits.Feature.LOCKED);
	}

	/** Where most trees grow about a place of a planet's where it is morning as the world begins; null if nowhere enough do. */
	private static @Nullable Place place(Universe system, BodySpec body, Random random) {
		PlanetClimate climate = PlanetClimate.of(system, body);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth(), reach = r - Math.clamp(r / 4, 6, 24), step = Math.max(4, reach / 6), apart = Math.clamp(r / 10, 2, 10);
		List<CubeFace> faces = new ArrayList<>(List.of(CubeFace.ALL));
		Collections.shuffle(faces, random);
		Place best = null;
		int most = WOODS - 1;

		for (CubeFace face : faces) {
			for (int x = -reach; x <= reach; x += step) {
				for (int z = -reach; z <= reach; z += step) {
					if (!wooded(climate, terrain, face, x, z) || !morning(system, body, face, x, z)) {
						continue;
					}

					int woods = 0;

					for (int i = 0; i < ACROSS * ACROSS; i++) {
						woods += wooded(climate, terrain, face, x + (i % ACROSS - ACROSS / 2) * apart, z + (i / ACROSS - ACROSS / 2) * apart) ? 1 : 0;
					}

					if (woods > most) {
						most = woods;
						best = new Place(system, body, face, x, z);
					}
				}
			}
		}

		return best;
	}

	/** Whether a place on a face is dry ground where trees grow. */
	static boolean wooded(PlanetClimate climate, PlanetTerrain terrain, CubeFace face, int x, int z) {
		int ground = terrain.groundOffset(face, x, z);
		return ground != PlanetTerrain.NO_GROUND && ground > PlanetTerrain.SEA_LEVEL_OFFSET && WOODED.contains(climate.surfaceBiome(face, x, z, ground));
	}

	/** Whether it is morning at a place on a face as the world begins, with the star up. */
	static boolean morning(Universe system, BodySpec body, CubeFace face, int x, int z) {
		Vector3d at = body.faceTransform(face).plotToBody(new Vector3d(body.faceTransform(face).originX() + x, PlotLayout.SURFACE_Y, body.faceTransform(face).originZ() + z),
				new Vector3d());
		Vector3d sun = SolarTime.sunInBody(system, body, 0, new Vector3d());
		double time = SolarTime.dayTicks(system, body, face, at.x, at.y, at.z, 0);
		return time >= MORNING_FROM && time <= MORNING_TO && sun.dot(face.normalX(), face.normalY(), face.normalZ()) > 0;
	}

	/** Tells a player who is new to a world with a harsh start where they are, how to breathe there, and where Cradle is. */
	public static void joined(ServerPlayer player) {
		if (!(player.level() instanceof ServerLevel level) || !(level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator) || !generator.harshStart()
				|| player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)) > 0) {
			return;
		}

		Universe home = generator.universe();
		Place place = of(home);

		if (place == null) {
			return;
		}

		double parsecs = place.system().starSystem().position(new Vector3d()).distance(home.starSystem().position(new Vector3d()));
		player.sendSystemMessage(Component.translatable("outercraft.harsh_start", place.body().name(), PlanetDescription.phrase(place.system().traits(place.body()))));
		player.sendSystemMessage(Component.translatable("outercraft.harsh_start.air", Words.number("%.0f", RoomFinder.AIR_PER_PLANT)));
		player.sendSystemMessage(Component.translatable("outercraft.harsh_start.home", home.home().name(), home.star().name(),
				Words.number("%.1f", Galaxy.LIGHT_YEARS_PER_PARSEC * parsecs)));
	}
}
