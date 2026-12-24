package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Stream;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/**
 * Biomes for the universe dimension: on a body's face maps, whatever {@link PlanetClimate} says is
 * there; everywhere else (space, the gaps between maps) the empty void.
 */
public final class PlanetBiomeSource extends BiomeSource {
	public static final MapCodec<PlanetBiomeSource> CODEC = RecordCodecBuilder.mapCodec(
			i -> i.group(RegistryOps.retrieveGetter(Registries.BIOME)).apply(i, i.stable(PlanetBiomeSource::new)));

	private final Map<PlanetBiome, Holder<Biome>> holders = new EnumMap<>(PlanetBiome.class);
	private final Holder<Biome> empty;
	/** Set when the level starts (see {@link UniverseChunkGenerator#createState}). */
	private volatile @Nullable Universe universe;

	public PlanetBiomeSource(HolderGetter<Biome> biomes) {
		for (PlanetBiome biome : PlanetBiome.values()) {
			holders.put(biome, biomes.getOrThrow(ResourceKey.create(Registries.BIOME, Identifier.parse(biome.key()))));
		}

		this.empty = biomes.getOrThrow(Biomes.THE_VOID);
		this.star = biomes.getOrThrow(ResourceKey.create(Registries.BIOME, Identifier.parse("outercraft:star_surface")));
	}

	/** A star's face (Phase 7d): its lava sea, where magma cubes and striders live. */
	private final Holder<Biome> star;

	void setUniverse(Universe universe) {
		this.universe = universe;
	}

	private Universe universe() {
		Universe u = universe;
		return u != null ? u : Universe.layout();
	}

	public Holder<Biome> holder(PlanetBiome biome) {
		return holders.get(biome);
	}

	@Override
	protected MapCodec<? extends BiomeSource> codec() {
		return CODEC;
	}

	@Override
	protected Stream<Holder<Biome>> collectPossibleBiomes() {
		// With a biome mod, its biomes too (see ModdedBiomes): the game only decorates biomes named here.
		ModdedBiomes modded = ModdedBiomes.current();
		OuterCraft.LOGGER.info("The planets' possible biomes are gathered {}", modded == null ? "with OuterCraft's own alone" : "with the overworld's table's " + modded.biomes().size());
		Stream<Holder<Biome>> own = Stream.concat(holders.values().stream(), Stream.of(empty, star));
		return modded == null ? own : Stream.concat(own, modded.biomes().stream()).distinct();
	}

	/** Which planet biome is at a block, or null in empty space. */
	public @Nullable PlanetBiome planetBiomeAt(double x, double y, double z) {
		Universe u = universe();
		Frame frame = u.frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			return null;
		}

		Vector3d b = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return PlanetClimate.of(u, frame.body()).biomeAt(b.x, b.y, b.z);
	}

	@Override
	public BiomeResolver createResolver(Climate.Sampler sampler) {
		ModdedBiomes modded = ModdedBiomes.current();
		return (quartX, quartY, quartZ) -> new Together(modded).getNoiseBiome(quartX, quartY, quartZ);
	}

	/** A chunk's: asked for each of its cells, a sub-chunk after another, by the one thread that makes it. */
	@Override
	public BiomeResolver createResolverForChunk(Climate.Sampler sampler, int minQuartX, int minQuartY, int minQuartZ, int sizeX, int sizeY, int sizeZ) {
		return new Together(ModdedBiomes.current());
	}

	/**
	 * The biomes of many cells near each other, for one thread: what they have in common is looked up once. (A chunk has
	 * thousands of cells, and until 2026-12-23 each looked its planet and its climate up, and a sub-chunk of sky worked out its
	 * one biome 64 times.)
	 */
	private final class Together implements BiomeResolver {
		private final Universe universe = universe();
		private final @Nullable ModdedBiomes modded;
		/** The sub-chunk last asked in, and its one biome where it is high in the sky. */
		private int sectionX = Integer.MIN_VALUE, sectionY, sectionZ;
		private @Nullable Holder<Biome> sky;
		/** The body last asked on, and its climate. */
		private @Nullable BodySpec body;
		private @Nullable PlanetClimate climate;

		Together(@Nullable ModdedBiomes modded) {
			this.modded = modded;
		}

		@Override
		public Holder<Biome> getNoiseBiome(int quartX, int quartY, int quartZ) {
			int sx = QuartPos.toSection(quartX), sy = QuartPos.toSection(quartY), sz = QuartPos.toSection(quartZ);

			if (sx != sectionX || sy != sectionY || sz != sectionZ) {
				sectionX = sx;
				sectionY = sy;
				sectionZ = sz;
				// High in the sky, the whole sub-chunk takes the biome at its middle (so it is kept as one value).
				int midX = sx * 16 + 8, midY = sy * 16 + 8, midZ = sz * 16 + 8;
				sky = highInTheSky(midX, midY, midZ) ? holderAt(midX, midY, midZ) : null;
			}

			return sky != null ? sky : holderAt(QuartPos.toBlock(quartX) + 2, QuartPos.toBlock(quartY) + 2, QuartPos.toBlock(quartZ) + 2);
		}

		private PlanetClimate climateOf(BodySpec on) {
			PlanetClimate its = climate;

			if (its == null || body != on) {
				its = PlanetClimate.of(universe, on);
				body = on;
				climate = its;
			}

			return its;
		}

		/** The biome at a block: the planet's own, or on a living world's land with a biome mod, the mod's for its climate (see {@link ModdedBiomes}). */
		private Holder<Biome> holderAt(double x, double y, double z) {
			Frame frame = universe.frameAt(x, y, z);

			if (frame != null && frame.isFace() && frame.body().isStar()) {
				return star;
			}

			if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
				return empty;
			}

			Vector3d b = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
			PlanetClimate climate = climateOf(frame.body());

			if (modded != null) {
				PlanetClimate.LandClimate land = climate.landClimate(b.x, b.y, b.z);
				Holder<Biome> biome = land == null ? null : modded.landBiome(land.target(), land.region());

				if (biome != null) {
					return biome;
				}
			}

			return holders.get(climate.biomeAt(b.x, b.y, b.z));
		}
	}

	/** Over a planet's ground, by more than this many blocks over its highest peaks, the sky's biomes are kept a sub-chunk at a time. */
	static final int SKY_MARGIN = 48;

	/**
	 * Whether a point is high in the sky over a planet's face: there a sub-chunk need not follow its
	 * biomes block by block (they follow the ground under it, turning with the way down), and keeping
	 * one for all of it saves memory in tall worlds, most of whose sub-chunks are sky.
	 */
	boolean highInTheSky(double x, double y, double z) {
		Frame frame = universe().frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			return false;
		}

		Vector3d b = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return CubeFace.height(b.x, b.y, b.z) > frame.body().halfWidth() + PlanetTerrain.of(frame.body()).maxRise() + SKY_MARGIN;
	}
}
