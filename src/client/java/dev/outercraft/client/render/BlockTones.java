package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.blaze3d.platform.NativeImage;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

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
	private final net.minecraft.core.Registry<Biome> realBiomes;
	private final Map<TextureAtlasSprite, Integer> averages = new ConcurrentHashMap<>();

	/** Render thread: takes the game's models and the world's biomes as they are now. */
	BlockTones(Minecraft minecraft, Level level) {
		models = minecraft.getModelManager();
		colors = minecraft.getBlockColors();
		var registry = level.registryAccess().lookupOrThrow(Registries.BIOME);
		realBiomes = registry;

		for (PlanetBiome biome : PlanetBiome.values()) {
			registry.get(ResourceKey.create(Registries.BIOME, Identifier.parse(biome.key()))).ifPresent(holder -> biomes.put(biome, holder.value()));
		}
	}

	// ---- Textures, for the far ground drawn textured (see FarGroundMesh) ----

	/**
	 * What the far ground's textured quads show, by the number {@link #sprite} gives it: a block's top or its
	 * sides (or the plain white texture, {@link #plainSprite}, with no block).
	 */
	private record Surface(@Nullable BlockState state, boolean top) {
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

	private final List<Surface> surfaces = new ArrayList<>();
	private final Map<Surface, Integer> surfaceNumbers = new java.util.HashMap<>();
	private final Map<Long, Integer> blockSprites = new ConcurrentHashMap<>();
	private final Map<Long, Look> looks = new ConcurrentHashMap<>();
	private volatile int plain = -1;

	/**
	 * The texture a block shows on top (or on its sides), as a number for {@link #look}: of its model's faces
	 * that way (a grass block's dirt side, not the overlay over it), or of its fluid. A texture with holes
	 * (leaves) is drawn cut out, as the game draws it ({@link #cutOut}).
	 */
	@Override
	public int sprite(BlockState state, boolean top) {
		long key = (long) net.minecraft.world.level.block.Block.getId(state) << 1 | (top ? 1 : 0);
		return blockSprites.computeIfAbsent(key, k -> number(new Surface(state, top)));
	}

	/** Whether what a number stands for has holes (leaves, glass): drawn cut out, its holes showing what is behind. A fluid's see-through texture is not. */
	boolean cutOut(int number) {
		Surface surface = surface(number);
		return surface.state() != null && surface.state().getFluidState().isEmpty() && ARGB.alpha(look(number, Direction.UP).average()) < 250;
	}

	/** The block a number stands for (for a shader pack, which tells blocks apart), or null for the plain texture. */
	@Nullable BlockState blockOf(int number) {
		return surface(number).state();
	}

	private synchronized Surface surface(int number) {
		return surfaces.get(number);
	}

	private synchronized int number(Surface surface) {
		return surfaceNumbers.computeIfAbsent(surface, s -> {
			surfaces.add(s);
			return surfaces.size() - 1;
		});
	}

	/**
	 * How what a number stands for ({@link #sprite}, {@link #plainSprite}) looks facing a way in the map: a
	 * top is looked at from above whichever way it is asked, sides from the way asked (from the north if
	 * up or down).
	 */
	Look look(int number, Direction facing) {
		Surface surface = surface(number);

		if (surface.state() == null) {
			return plainLook();
		}

		Direction way = surface.top() ? Direction.UP : facing.getAxis().isVertical() ? Direction.NORTH : facing;
		return look(surface.state(), way);
	}

	private Look look(BlockState state, Direction way) {
		long key = (long) net.minecraft.world.level.block.Block.getId(state) << 3 | way.ordinal();
		return looks.computeIfAbsent(key, k -> findLook(state, way));
	}

	private Look findLook(BlockState state, Direction way) {
		FluidState fluid = state.getFluidState();

		if (!fluid.isEmpty() && state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
			FluidModel model = models.getFluidStateModelSet().get(fluid);
			TextureAtlasSprite sprite = (way == Direction.UP ? model.stillMaterial() : model.flowingMaterial()).sprite();
			return new Look(sprite, average(sprite), plainUv(sprite, way));
		}

		BlockStateModel model = models.getBlockStateModelSet().get(state);
		List<BlockStateModelPart> parts = new ArrayList<>();
		model.collectParts(RandomSource.create(42), parts);
		BakedQuad found = null, any = null;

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
			return new Look(sprite, average(sprite), plainUv(sprite, way));
		}

		TextureAtlasSprite sprite = found.materialInfo().sprite();
		float[] uv = modelUv(found, way);
		return new Look(sprite, average(sprite), uv != null ? uv : plainUv(sprite, way));
	}

	/** A face's corner's place along its axes (see {@link Look}), from a model's position in its block (0 to 1). */
	private static float alongA(org.joml.Vector3fc p, Direction way) {
		return way.getAxis() == Direction.Axis.X ? p.z() : p.x();
	}

	private static float alongB(org.joml.Vector3fc p, Direction way) {
		return way.getAxis().isVertical() ? p.z() : p.y();
	}

	/** How a model's quad's texture runs over it (see {@link Look}), from three of its corners; null if they do not span it. */
	static float @Nullable [] modelUv(BakedQuad quad, Direction way) {
		for (int[] corners : new int[][] {{0, 1, 3}, {0, 1, 2}, {1, 2, 3}}) {
			org.joml.Vector3fc p0 = quad.position(corners[0]), p1 = quad.position(corners[1]), p2 = quad.position(corners[2]);
			float a0 = alongA(p0, way), b0 = alongB(p0, way);
			float a1 = alongA(p1, way) - a0, b1 = alongB(p1, way) - b0, a2 = alongA(p2, way) - a0, b2 = alongB(p2, way) - b0;
			float det = a1 * b2 - a2 * b1;

			if (Math.abs(det) < 1e-4f) {
				continue;
			}

			long uv0 = quad.packedUV(corners[0]), uv1 = quad.packedUV(corners[1]), uv2 = quad.packedUV(corners[2]);
			float u0 = net.minecraft.client.model.geom.builders.UVPair.unpackU(uv0), v0 = net.minecraft.client.model.geom.builders.UVPair.unpackV(uv0);
			float du1 = net.minecraft.client.model.geom.builders.UVPair.unpackU(uv1) - u0, dv1 = net.minecraft.client.model.geom.builders.UVPair.unpackV(uv1) - v0;
			float du2 = net.minecraft.client.model.geom.builders.UVPair.unpackU(uv2) - u0, dv2 = net.minecraft.client.model.geom.builders.UVPair.unpackV(uv2) - v0;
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

	private Look plainLook() {
		Look look = plainLookCache;

		if (look == null) {
			TextureAtlasSprite sprite = models.getBlockStateModelSet().get(Blocks.CONCRETE.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState()).particleMaterial().sprite();
			plainLookCache = look = new Look(sprite, average(sprite), plainUv(sprite, Direction.UP));
		}

		return look;
	}

	private volatile @Nullable Look plainLookCache;

	/** A plain white texture, for what has none of its own (drawn in its color alone). */
	int plainSprite() {
		int number = plain;

		if (number < 0) {
			plain = number = number(new Surface(null, true));
		}

		return number;
	}

	@Override
	public int top(BlockState state, PlanetBiome biome) {
		return tone(state, biome, Direction.UP);
	}

	@Override
	public int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top) {
		Biome real = realBiome > 0 ? realBiomes.byId(realBiome - 1) : null;

		if (real == null) {
			return top ? top(state, biome) : side(state, biome);
		}

		long key = (long) net.minecraft.world.level.block.Block.getId(state) << 16 | (long) realBiome << 1 | (top ? 1 : 0);
		return realTones.computeIfAbsent(key, k -> work(state, real, top ? Direction.UP : Direction.NORTH));
	}

	@Override
	public int side(BlockState state, PlanetBiome biome) {
		return tone(state, biome, Direction.NORTH);
	}

	private int tone(BlockState state, PlanetBiome biome, Direction direction) {
		long key = (long) net.minecraft.world.level.block.Block.getId(state) << 16 | (long) biome.ordinal() << 1 | (direction == Direction.UP ? 1 : 0);
		return tones.computeIfAbsent(key, k -> work(state, biome, direction));
	}

	private int work(BlockState state, PlanetBiome biome, Direction direction) {
		return work(state, biomes.get(biome), direction);
	}

	private int work(BlockState state, @Nullable Biome tintBiome, Direction direction) {
		FluidState fluid = state.getFluidState();

		// Water and lava are drawn from their own models.
		if (!fluid.isEmpty() && state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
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
						tone = ARGB.multiply(tone, 0xFF000000 | tint.colorInWorld(state, new Tinted(tintBiome), BlockPos.ZERO));
					}
				}

				red += ARGB.red(tone) * weight;
				green += ARGB.green(tone) * weight;
				blue += ARGB.blue(tone) * weight;
				count += weight;
			}
		}

		if (count == 0) {
			return 0xFF000000 | average(model.particleMaterial().sprite()) & 0xFFFFFF;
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
