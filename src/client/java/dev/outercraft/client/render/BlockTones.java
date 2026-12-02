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
	private final Map<Long, Integer> tones = new ConcurrentHashMap<>();
	private final Map<TextureAtlasSprite, Integer> averages = new ConcurrentHashMap<>();

	/** Render thread: takes the game's models and the world's biomes as they are now. */
	BlockTones(Minecraft minecraft, Level level) {
		models = minecraft.getModelManager();
		colors = minecraft.getBlockColors();
		var registry = level.registryAccess().lookupOrThrow(Registries.BIOME);

		for (PlanetBiome biome : PlanetBiome.values()) {
			registry.get(ResourceKey.create(Registries.BIOME, Identifier.parse(biome.key()))).ifPresent(holder -> biomes.put(biome, holder.value()));
		}
	}

	@Override
	public int top(BlockState state, PlanetBiome biome) {
		return tone(state, biome, Direction.UP);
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
		@Nullable Biome tintBiome = biomes.get(biome);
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
			return biome == null ? -1 : color.getColor(biome, pos.getX(), pos.getZ());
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
