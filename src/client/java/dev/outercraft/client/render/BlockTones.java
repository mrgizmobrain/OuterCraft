package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.mixin.SpriteContentsAccessor;
import dev.outercraft.lod.GroundPatch;
import dev.outercraft.worldgen.PlanetBiome;

/**
 * What blocks look like from far away: the average of a face's texture (its see-through pixels left
 * out), tinted as the game tints it in the biome (grass, leaves, water). Worked out once for each block
 * and biome; safe to ask from the far ground's worker threads.
 */
final class BlockTones implements GroundPatch.Palette {
	private final ModelManager models;
	private final BlockColors colors;
	private final Map<PlanetBiome, Biome> biomes = new EnumMap<>(PlanetBiome.class);
	private final Map<Long, Integer> tones = new ConcurrentHashMap<>(), realTones = new ConcurrentHashMap<>();
	/** The world's biomes by their registry numbers, as the server sends them (see {@link dev.outercraft.lod.RealGround#realBiomeOf}). */
	private final Registry<Biome> realBiomes;
	private final Map<TextureAtlasSprite, Integer> averages = new ConcurrentHashMap<>();

	/** Render thread: takes the game's models and the world's biomes as they are now. */
	BlockTones(Minecraft minecraft, Level level) {
		models = minecraft.getModelManager();
		colors = minecraft.getBlockColors();
		var registry = level.registryAccess().lookupOrThrow(Registries.BIOME);
		realBiomes = registry;
		seaLevel = level.getSeaLevel();

		for (PlanetBiome biome : PlanetBiome.values()) {
			Identifier key = Identifier.parse(biome.key());
			registry.get(ResourceKey.create(Registries.BIOME, key)).ifPresent(holder -> biomes.put(biome, holder.value()));
			Weather itsWeather = Weather.of(biomes.get(biome), key);

			if (itsWeather != null) {
				weather.put(biome, itsWeather);
			}
		}
	}

	// ---- Textures, for the far ground drawn textured (see FarGroundMesh) ----

	/**
	 * What the far ground's textured quads show, by the number {@link #sprite} gives it: a block's top or its
	 * sides (or the plain white texture, {@link #plainSprite}, with no block). Asked for every quad, by several threads at once,
	 * so what is worked out of it is kept in plain fields (worked out twice at worst).
	 */
	private static final class Surface {
		final @Nullable BlockState state;
		final boolean top;
		/** The block as a shader pack is told of it (see {@link #markOf}). */
		final int mark;
		/** How it looks facing each way ({@link Direction#ordinal}), once asked for. */
		final @Nullable Look[] looks = new Look[6];
		/** Whether it has holes: 1 if so, 0 if not, -1 till asked for. */
		int cutOut = -1;

		Surface(@Nullable BlockState state, boolean top) {
			this.state = state;
			this.top = top;
			// (Thin snow stands for all the ground there: marked as such, Complementary's packs left it out wherever it was higher than
			// the camera, against flicker, and a planet seen from space had holes where it was snowy, found on 2026-12-23.)
			mark = state == null ? -1 : Block.getId(state.is(Blocks.SNOW) ? Blocks.SNOW_BLOCK.defaultBlockState() : state);
		}
	}

	/**
	 * How a block's face looks: its texture, the texture's average color, and how its texture runs over the
	 * face, as the block's model has it (so a turned model, glazed terracotta's arrows or a log on its side,
	 * shows turned): the texture's u and v at the face's corner where both of its axes are 0, and how they go
	 * along each axis, block's width to block's width ({@code uv}: u0, v0, then u and v along {@code a}, then
	 * along {@code b}). Its axes are the map's: on top or underneath, {@code a} is x and {@code b} is z; on a
	 * side, {@code a} is along it (x facing north or south, z facing east or west) and {@code b} is up.
	 */
	record Look(TextureAtlasSprite sprite, int average, float[] uv) {
		float u(float a, float b) {
			return uv[0] + uv[2] * a + uv[4] * b;
		}

		float v(float a, float b) {
			return uv[1] + uv[3] * a + uv[5] * b;
		}
	}

	/** By number; another array each time one is added. The first is the plain white texture. */
	private volatile Surface[] surfaces = {new Surface(null, true)};
	private final Map<Long, Integer> blockSprites = new ConcurrentHashMap<>();

	/**
	 * The texture a block shows on top (or on its sides), as a number for {@link #look}: of its model's faces
	 * that way (a grass block's dirt side, not the overlay over it), or of its fluid. A texture with holes
	 * (leaves) is drawn cut out, as the game draws it ({@link #cutOut}).
	 */
	@Override
	public int sprite(BlockState state, boolean top) {
		long key = (long) Block.getId(state) << 1 | (top ? 1 : 0);
		return blockSprites.computeIfAbsent(key, k -> add(new Surface(state, top)));
	}

	private synchronized int add(Surface surface) {
		Surface[] more = Arrays.copyOf(surfaces, surfaces.length + 1);
		more[more.length - 1] = surface;
		surfaces = more;
		return more.length - 1;
	}

	/** Whether what a number stands for has holes (leaves, glass): drawn cut out, its holes showing what is behind. A fluid's see-through texture is not. */
	boolean cutOut(int number) {
		Surface surface = surfaces[number];
		int cutOut = surface.cutOut;

		if (cutOut < 0) {
			surface.cutOut = cutOut = surface.state != null && surface.state.getFluidState().isEmpty() && ARGB.alpha(look(number, Direction.UP).average()) < 250 ? 1 : 0;
		}

		return cutOut == 1;
	}

	/** The block a number stands for, for a shader pack, which tells blocks apart ({@link Block#getId}); -1 for the plain texture. */
	int markOf(int number) {
		return surfaces[number].mark;
	}

	/**
	 * How what a number stands for ({@link #sprite}, {@link #plainSprite}) looks facing a way in the map: a
	 * top is looked at from above whichever way it is asked, sides from the way asked (from the north if
	 * up or down).
	 */
	Look look(int number, Direction facing) {
		Surface surface = surfaces[number];
		Look look = surface.looks[facing.ordinal()];

		if (look == null) {
			look = surface.state == null ? plainLook()
					: findLook(surface.state, surface.top ? Direction.UP : facing.getAxis().isVertical() ? Direction.NORTH : facing);
			surface.looks[facing.ordinal()] = look;
		}

		return look;
	}

	private Look findLook(BlockState state, Direction way) {
		FluidState fluid = state.getFluidState();

		if (!fluid.isEmpty() && state.getBlock() instanceof LiquidBlock) {
			FluidModel model = models.getFluidStateModelSet().get(fluid);
			TextureAtlasSprite sprite = (way == Direction.UP ? model.stillMaterial() : model.flowingMaterial()).sprite();
			return new Look(sprite, average(sprite), plainUv(sprite, way));
		}

		BlockStateModel model = models.getBlockStateModelSet().get(state);
		List<BlockStateModelPart> parts = new ArrayList<>();
		model.collectParts(RandomSource.create(42), parts);
		BakedQuad found = null, any = null;

		// Bamboo's stalk is a few pixels wide: from afar it is its leaves (the last of its model's parts).
		if (state.is(Blocks.BAMBOO) && !parts.isEmpty() && !parts.getLast().getQuads(null).isEmpty()) {
			TextureAtlasSprite sprite = parts.getLast().getQuads(null).getFirst().materialInfo().sprite();
			return new Look(sprite, average(sprite), plainUv(sprite, way));
		}

		for (BlockStateModelPart part : parts) {
			for (BakedQuad quad : part.getQuads(way)) {
				found = quad;
				break;
			}

			if (found != null) {
				break;
			}

			for (BakedQuad quad : part.getQuads(null)) {
				if (quad.direction() == way && found == null) {
					found = quad;
				}

				if (any == null) {
					any = quad;
				}
			}

			if (found != null) {
				break;
			}
		}

		if (found == null) {
			TextureAtlasSprite sprite = any != null ? any.materialInfo().sprite() : model.particleMaterial().sprite();
			return isMissing(sprite) ? plainLook() : new Look(sprite, average(sprite), plainUv(sprite, way));
		}

		TextureAtlasSprite sprite = found.materialInfo().sprite();
		float[] uv = modelUv(found, way);
		return new Look(sprite, average(sprite), uv != null ? uv : plainUv(sprite, way));
	}

	// ---- Plants ----

	/** One plane of a plant, seen from both its sides: its corners' x, y and z in its block (0 to 1), their places in the block atlas (packed as {@link FarGroundMesh} has them), and whether the game tints it. */
	record Plane(float[] places, int[] uv, boolean tinted) {
	}

	/** What stands on the ground as the game's own model has it. */
	static final class Plant {
		final Plane[] planes;
		/** The block as a shader pack is told of it. */
		final int mark;
		private final BlockState state;

		Plant(BlockState state, List<Plane> planes) {
			this.state = state;
			this.planes = planes.toArray(Plane[]::new);
			mark = Block.getId(state);
		}

		/** How far it stands from the middle of its block, as the game moves it there; null for not at all. */
		@Nullable Vec3 offset(int blockX, int blockZ) {
			return state.hasOffsetFunction() ? state.getOffset(new BlockPos(blockX, 0, blockZ)) : null;
		}
	}

	/** Drawn of so many planes at most: what has more is something else than a plant. And those smaller than this (of a block's face) are left out, as petals' stems. */
	private static final int MOST_PLANES = 4;
	private static final float SMALLEST_PLANE = 0.1f;
	private static final int NO_PLANT = -1;
	private final Map<BlockState, Integer> plantNumbers = new ConcurrentHashMap<>();
	/** By number; another array each time one is added. */
	private volatile Plant[] plants = {};

	/** What stands on the ground, by the planes its model has in the midst of its block: grass, flowers, crops, petals and leaves lying about, torches, rails. */
	@Override
	public int plant(BlockState state) {
		return plantNumbers.computeIfAbsent(state, s -> {
			List<Plane> planes = planesOf(s);
			return planes.isEmpty() || planes.size() > MOST_PLANES ? NO_PLANT : add(new Plant(s, planes));
		});
	}

	private synchronized int add(Plant plant) {
		Plant[] more = Arrays.copyOf(plants, plants.length + 1);
		more[more.length - 1] = plant;
		plants = more;
		return more.length - 1;
	}

	/** The plant a number stands for ({@link #plant(BlockState)}). */
	Plant plant(int number) {
		return plants[number];
	}

	private List<Plane> planesOf(BlockState state) {
		List<BlockStateModelPart> parts = new ArrayList<>();
		models.getBlockStateModelSet().get(state).collectParts(RandomSource.create(42), parts);
		List<Plane> planes = new ArrayList<>();
		List<BakedQuad> kept = new ArrayList<>();

		for (BlockStateModelPart part : parts) {
			for (BakedQuad quad : part.getQuads(null)) {
				// (Its other side is a quad of its own, at the same corners.)
				if (area(quad) < SMALLEST_PLANE || isMissing(quad.materialInfo().sprite()) || kept.stream().anyMatch(other -> sameCorners(quad, other))) {
					continue;
				}

				float[] places = new float[12];
				int[] uv = new int[4];

				for (int k = 0; k < 4; k++) {
					Vector3fc corner = quad.position(k);
					places[3 * k] = corner.x();
					places[3 * k + 1] = corner.y();
					places[3 * k + 2] = corner.z();
					uv[k] = FarGroundMesh.inAtlas(UVPair.unpackU(quad.packedUV(k)), UVPair.unpackV(quad.packedUV(k)));
				}

				kept.add(quad);
				planes.add(new Plane(places, uv, quad.materialInfo().isTinted()));
			}
		}

		return planes;
	}

	private static float area(BakedQuad quad) {
		return quad.position(1).sub(quad.position(0), new Vector3f()).cross(quad.position(3).sub(quad.position(0), new Vector3f())).length();
	}

	private static boolean sameCorners(BakedQuad one, BakedQuad other) {
		for (int k = 0; k < 4; k++) {
			boolean found = false;

			for (int j = 0; j < 4 && !found; j++) {
				found = one.position(k).distanceSquared(other.position(j)) < 1e-4f;
			}

			if (!found) {
				return false;
			}
		}

		return true;
	}

	@Override
	public int tint(BlockState state, PlanetBiome biome, int realBiome, boolean darker) {
		Biome real = realBiome > 0 ? realBiomes.byId(realBiome - 1) : null;
		BlockTintSource tint = colors.getTintSource(state, 0);
		return tint == null ? 0xFFFFFF : tint.colorInWorld(state, new Tinted(real != null ? real : biomes.get(biome)), GREENS[darker ? 1 : 0]);
	}

	/** A face's corner's place along its axes (see {@link Look}), from a model's position in its block (0 to 1). */
	private static float alongA(Vector3fc p, Direction way) {
		return way.getAxis() == Direction.Axis.X ? p.z() : p.x();
	}

	private static float alongB(Vector3fc p, Direction way) {
		return way.getAxis().isVertical() ? p.z() : p.y();
	}

	/** How a model's quad's texture runs over it (see {@link Look}), from three of its corners; null if they do not span it. */
	static float @Nullable [] modelUv(BakedQuad quad, Direction way) {
		for (int[] corners : new int[][] {{0, 1, 3}, {0, 1, 2}, {1, 2, 3}}) {
			Vector3fc p0 = quad.position(corners[0]), p1 = quad.position(corners[1]), p2 = quad.position(corners[2]);
			float a0 = alongA(p0, way), b0 = alongB(p0, way);
			float a1 = alongA(p1, way) - a0, b1 = alongB(p1, way) - b0, a2 = alongA(p2, way) - a0, b2 = alongB(p2, way) - b0;
			float det = a1 * b2 - a2 * b1;

			if (Math.abs(det) < 1e-4f) {
				continue;
			}

			long uv0 = quad.packedUV(corners[0]), uv1 = quad.packedUV(corners[1]), uv2 = quad.packedUV(corners[2]);
			float u0 = UVPair.unpackU(uv0), v0 = UVPair.unpackV(uv0);
			float du1 = UVPair.unpackU(uv1) - u0, dv1 = UVPair.unpackV(uv1) - v0;
			float du2 = UVPair.unpackU(uv2) - u0, dv2 = UVPair.unpackV(uv2) - v0;
			// Solving (du, dv) = ga * a + gb * b for the two edges.
			float uA = (du1 * b2 - du2 * b1) / det, uB = (du2 * a1 - du1 * a2) / det;
			float vA = (dv1 * b2 - dv2 * b1) / det, vB = (dv2 * a1 - dv1 * a2) / det;
			return new float[] {u0 - uA * a0 - uB * b0, v0 - vA * a0 - vB * b0, uA, vA, uB, vB};
		}

		return null;
	}

	/** A texture run plainly over a face: u along {@code a}, v along {@code b} on top, down the face on a side (its top at the face's top). */
	static float[] plainUv(TextureAtlasSprite sprite, Direction way) {
		float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
		return way.getAxis().isVertical() ? new float[] {u0, v0, u1 - u0, 0, 0, v1 - v0} : new float[] {u0, v1, u1 - u0, 0, 0, v0 - v1};
	}

	/** Whether a texture is the game's pink and black one: what a block with nothing to see, as air, gives for what its particles look like. */
	private static boolean isMissing(TextureAtlasSprite sprite) {
		return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation());
	}

	private Look plainLook() {
		TextureAtlasSprite sprite = models.getBlockStateModelSet().get(Blocks.CONCRETE.pick(DyeColor.WHITE).defaultBlockState()).particleMaterial().sprite();
		return new Look(sprite, average(sprite), plainUv(sprite, Direction.UP));
	}

	/** A plain white texture, for what has none of its own (drawn in its color alone). */
	int plainSprite() {
		return 0;
	}

	// ---- Ice and snow ----

	/** Under this, water freezes and snow lies ({@link Biome#coldEnoughToSnow}); and how much colder it gets a block up, from {@link #COLDER_FROM} blocks over the seas. */
	private static final float COLD = 0.15f, COLDER = 0.00125f;
	private static final int COLDER_FROM = 17;

	/** What decides a biome's ice and snow, asked for every far column of a cold place. */
	private record Weather(Biome biome, boolean snows, boolean plain) {
		/**
		 * @param key the biome's name. Of OuterCraft's own biomes none lays ice or snow (what weather they have is no part of their
		 *     ground, see their files); a frozen sea's warmth goes in patches, as other mods' may, so those are always asked of the game
		 */
		static @Nullable Weather of(@Nullable Biome biome, Identifier key) {
			return biome == null || key.getNamespace().equals(OuterCraft.MOD_ID) ? null
					: new Weather(biome, biome.hasPrecipitation(), key.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) && !key.getPath().endsWith("frozen_ocean"));
		}

		boolean cold(int x, int y, int z, int seaLevel) {
			if (plain) {
				// (The game shifts the height it goes by up to 8 blocks either way, by noise.)
				float base = biome.getBaseTemperature();

				if (base < COLD - 8 * COLDER) {
					return true;
				}

				if (base - Math.max(0, y + 8 - seaLevel - COLDER_FROM) * COLDER >= COLD) {
					return false;
				}
			}

			return !biome.warmEnoughToRain(new BlockPos(x, y, z), seaLevel);
		}
	}

	private final Map<PlanetBiome, Weather> weather = new EnumMap<>(PlanetBiome.class);
	private final Map<Integer, Optional<Weather>> realWeather = new ConcurrentHashMap<>();
	private final int seaLevel;

	private @Nullable Weather weather(PlanetBiome biome, int realBiome) {
		if (realBiome <= 0) {
			return weather.get(biome);
		}

		return realWeather.computeIfAbsent(realBiome, k -> {
			Biome real = realBiomes.byId(k - 1);
			Identifier key = real == null ? null : realBiomes.getKey(real);
			return Optional.ofNullable(key == null ? weather.get(biome) : Weather.of(real, key));
		}).orElse(null);
	}

	@Override
	public boolean freezes(PlanetBiome biome, int realBiome, int x, int y, int z) {
		Weather weather = weather(biome, realBiome);
		return weather != null && weather.cold(x, y, z, seaLevel);
	}

	@Override
	public boolean snows(PlanetBiome biome, int realBiome, int x, int y, int z) {
		Weather weather = weather(biome, realBiome);
		return weather != null && weather.snows() && weather.cold(x, y, z, seaLevel);
	}

	// ---- Colors ----

	/** Two places of the map: one where swamps' grass is the usual one of its two greens, and one where it is the darker. */
	private static final BlockPos[] GREENS = greens();

	@SuppressWarnings("deprecation")
	private static BlockPos[] greens() {
		BlockPos[] places = new BlockPos[2];

		for (int x = 0; places[0] == null || places[1] == null; x += 16) {
			places[Biome.BIOME_INFO_NOISE.get(x * 0.0225, 0) < -0.1 ? 1 : 0] = new BlockPos(x, 0, 0);
		}

		return places;
	}

	@Override
	public int top(BlockState state, PlanetBiome biome) {
		return tone(state, biome, Direction.UP, false);
	}

	@Override
	public int water() {
		return average(models.getFluidStateModelSet().get(Blocks.WATER.defaultBlockState().getFluidState()).stillMaterial().sprite()) & 0xFFFFFF;
	}

	@Override
	public int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top) {
		return tone(state, biome, realBiome, top, false);
	}

	@Override
	public int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top, boolean darker) {
		Biome real = realBiome > 0 ? realBiomes.byId(realBiome - 1) : null;
		Direction direction = top ? Direction.UP : Direction.NORTH;

		if (real == null) {
			return tone(state, biome, direction, darker);
		}

		long key = (long) Block.getId(state) << 16 | (darker ? 1 << 15 : 0) | (long) realBiome << 1 | (top ? 1 : 0);
		return realTones.computeIfAbsent(key, k -> work(state, real, direction, darker));
	}

	@Override
	public int side(BlockState state, PlanetBiome biome) {
		return tone(state, biome, Direction.NORTH, false);
	}

	private int tone(BlockState state, PlanetBiome biome, Direction direction, boolean darker) {
		long key = (long) Block.getId(state) << 16 | (darker ? 1 << 15 : 0) | (long) biome.ordinal() << 1 | (direction == Direction.UP ? 1 : 0);
		return tones.computeIfAbsent(key, k -> work(state, biomes.get(biome), direction, darker));
	}

	private int work(BlockState state, @Nullable Biome tintBiome, Direction direction, boolean darker) {
		FluidState fluid = state.getFluidState();

		// Water and lava are drawn from their own models.
		if (!fluid.isEmpty() && state.getBlock() instanceof LiquidBlock) {
			FluidModel model = models.getFluidStateModelSet().get(fluid);
			int tone = average(model.stillMaterial().sprite());
			BlockTintSource tint = model.tintSource();
			// Its alpha is how see-through its texture is (water's surface is drawn so).
			int rgb = tint == null ? tone : ARGB.multiply(0xFF000000 | tone, 0xFF000000 | tint.colorInWorld(state, new Tinted(tintBiome), BlockPos.ZERO));
			return (tone & 0xFF000000) | rgb & 0xFFFFFF;
		}

		BlockStateModel model = models.getBlockStateModelSet().get(state);
		List<BlockStateModelPart> parts = new ArrayList<>();
		model.collectParts(RandomSource.create(42), parts);
		long red = 0, green = 0, blue = 0, count = 0;

		for (BlockStateModelPart part : parts) {
			List<BakedQuad> quads = part.getQuads(direction);

			if (quads.isEmpty()) {
				quads = part.getQuads(null);
			}

			for (BakedQuad quad : quads) {
				int tone = average(quad.materialInfo().sprite());
				// How much of the face the texture covers: an overlay (the grass's green fringe on its dirt sides) counts for that much.
				long weight = ARGB.alpha(tone);
				tone |= 0xFF000000;

				if (quad.materialInfo().isTinted()) {
					BlockTintSource tint = colors.getTintSource(state, quad.materialInfo().tintIndex());

					if (tint != null) {
						tone = ARGB.multiply(tone, 0xFF000000 | tint.colorInWorld(state, new Tinted(tintBiome), GREENS[darker ? 1 : 0]));
					}
				}

				red += ARGB.red(tone) * weight;
				green += ARGB.green(tone) * weight;
				blue += ARGB.blue(tone) * weight;
				count += weight;
			}
		}

		if (count == 0) {
			TextureAtlasSprite particles = model.particleMaterial().sprite();
			return isMissing(particles) ? 0xFF808080 : 0xFF000000 | average(particles) & 0xFFFFFF;
		}

		return ARGB.color(255, (int) (red / count), (int) (green / count), (int) (blue / count));
	}

	/** The average color of a texture's first frame, its see-through pixels left out; its alpha is how much of the frame is not see-through. */
	private int average(TextureAtlasSprite sprite) {
		return averages.computeIfAbsent(sprite, s -> {
			NativeImage image = ((SpriteContentsAccessor) s.contents()).outercraft$originalImage();
			int width = s.contents().width(), height = s.contents().height();
			long red = 0, green = 0, blue = 0, weight = 0;

			for (int y = 0; y < height && y < image.getHeight(); y++) {
				for (int x = 0; x < width && x < image.getWidth(); x++) {
					int pixel = image.getPixel(x, y);
					int alpha = ARGB.alpha(pixel);
					red += (long) ARGB.red(pixel) * alpha;
					green += (long) ARGB.green(pixel) * alpha;
					blue += (long) ARGB.blue(pixel) * alpha;
					weight += alpha;
				}
			}

			long pixels = Math.max(1L, (long) Math.min(width, image.getWidth()) * Math.min(height, image.getHeight()));
			return weight == 0 ? 0x00808080 : ARGB.color((int) (weight / pixels), (int) (red / weight), (int) (green / weight), (int) (blue / weight));
		});
	}

	/** Enough of a world for the game's tints to ask which biome a block is in. */
	private record Tinted(@Nullable Biome biome) implements BlockAndTintGetter {
		@Override
		public CardinalLighting cardinalLighting() {
			return CardinalLighting.DEFAULT;
		}

		@Override
		public LevelLightEngine getLightEngine() {
			return LevelLightEngine.EMPTY;
		}

		@Override
		public int getBlockTint(BlockPos pos, ColorResolver color) {
			// (The game's own colors: the far ground tints them by the world it draws.)
			return biome == null ? -1 : PlanetTints.unwrapped(color).getColor(biome, pos.getX(), pos.getZ());
		}

		@Override
		public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
			return null;
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return Blocks.AIR.defaultBlockState();
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return Fluids.EMPTY.defaultFluidState();
		}

		@Override
		public int getHeight() {
			return 0;
		}

		@Override
		public int getMinY() {
			return 0;
		}
	}
}
