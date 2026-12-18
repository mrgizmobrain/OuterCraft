package dev.outercraft.client.render;

import java.util.List;
import java.util.Set;

import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.WorldLook;

/**
 * Grass, leaves and water tinted as the world they are on looks (Phase 8e, {@link WorldLook}): dark plants round a red
 * dwarf, pale blue-green ones round a hot star, yellowed ones under toxic air. The game's color resolvers
 * ({@code BiomeColors}) are wrapped once, when they are made, so the game's own meshing and Sodium's both ask through them;
 * the far ground's tones are tinted by the world it draws instead ({@link dev.outercraft.lod.GroundPatch}).
 *
 * <p>Safe from any thread: the universe's looks are worked out once.
 */
public final class PlanetTints {
	private PlanetTints() {
	}

	/** What a wrapped resolver colors. */
	public enum Kind {
		PLANT, WATER
	}

	/** A game's resolver, its colors tinted by the world at the place asked about. */
	public record Tinting(ColorResolver original, Kind kind) implements ColorResolver {
		@Override
		public int getColor(Biome biome, double x, double z) {
			int rgb = original.getColor(biome, x, z);
			WorldLook look = lookAt((int) Math.floor(x), (int) Math.floor(z));

			if (look == null || look.natural()) {
				return rgb;
			}

			return 0xFF000000 & rgb | (kind == Kind.WATER ? look.water(rgb) : look.plant(rgb)) & 0xFFFFFF;
		}
	}

	/**
	 * A plant's own fixed tint, not its biome's (the game colors birch and spruce leaves and lily pads so), tinted as the
	 * world at its place looks. As an item, or anywhere not in a world, the game's color.
	 */
	public record Fixed(BlockTintSource original) implements BlockTintSource {
		@Override
		public int color(BlockState state) {
			return original.color(state);
		}

		@Override
		public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
			return tinted(original.colorInWorld(state, level, pos), pos);
		}

		@Override
		public int colorAsTerrainParticle(BlockState state, BlockAndTintGetter level, BlockPos pos) {
			return tinted(original.colorAsTerrainParticle(state, level, pos), pos);
		}

		@Override
		public Set<Property<?>> relevantProperties() {
			return original.relevantProperties();
		}

		private static int tinted(int argb, BlockPos pos) {
			WorldLook look = lookAt(pos.getX(), pos.getZ());
			return look == null || look.natural() ? argb : 0xFF000000 & argb | look.plant(argb) & 0xFFFFFF;
		}
	}

	/** The plants the game gives fixed tints, wrapped in the game's block colors as they are made ({@link Fixed}). */
	public static void tintFixed(BlockColors colors) {
		for (Block block : new Block[] {Blocks.SPRUCE_LEAVES, Blocks.BIRCH_LEAVES, Blocks.LILY_PAD}) {
			List<BlockTintSource> sources = colors.getTintSources(block.defaultBlockState());

			if (!sources.isEmpty() && !(sources.getFirst() instanceof Fixed)) {
				colors.register(sources.stream().<BlockTintSource>map(Fixed::new).toList(), block);
			}
		}
	}

	/** The game's own resolver under a wrapped one (the far ground tints by its world itself). */
	public static ColorResolver unwrapped(ColorResolver resolver) {
		return resolver instanceof Tinting tinting ? tinting.original() : resolver;
	}

	/** How the world at a block column looks; null where there is no world. */
	static WorldLook lookAt(int blockX, int blockZ) {
		Universe universe = Universe.layout();
		BodySpec body = universe.bodyAt(blockX, blockZ);
		return body == null || body.isStar() ? null : universe.look(body);
	}
}
