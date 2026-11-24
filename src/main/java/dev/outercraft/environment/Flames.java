package dev.outercraft.environment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.outercraft.OuterCraft;
import dev.outercraft.block.BurntOut;
import dev.outercraft.universe.UniverseDimension;

/**
 * Fire needs air. In a vacuum (on an airless world, or out in space) nothing burns:
 * <ul>
 *   <li>fire cannot be there, so flint and steel and fire charges strike none on the ground, and fire
 *       that starts anyway (from lava, say) goes out at once;</li>
 *   <li>a torch or lantern set down goes out at once, as a burnt-out redstone torch does, and stays
 *       there dark ({@link BurntOut}), to be lit again with flint and steel once there is air;</li>
 *   <li>what a flame lights ({@link #LIT_BY_FLAME}: campfires, candles, candle cakes, furnaces) will
 *       not light, and furnaces burn no fuel.</li>
 * </ul>
 * Any air at all lets fire burn, thin air too. Redstone torches, lamps and the rest of redstone are not
 * flames and work anywhere; a Nether portal still lights; what worldgen places is left alone.
 */
public final class Flames {
	/** What a flame lights (its {@code lit} property), which stays unlit in a vacuum. */
	public static final TagKey<Block> LIT_BY_FLAME = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "lit_by_flame"));

	private Flames() {
	}

	/** Whether a place has no air for fire to burn in: a vacuum in the universe dimension (any level but one being generated), not in a sealed room with air. */
	public static boolean vacuumAt(LevelReader level, BlockPos pos) {
		return level instanceof Level real && UniverseDimension.is(real) && !LocalAir.airAt(real, pos).any();
	}

	/** Whether a block cannot be at a place for want of air: fire in a vacuum. */
	public static boolean smothered(BlockState state, LevelReader level, BlockPos pos) {
		return state.is(BlockTags.FIRE) && vacuumAt(level, pos);
	}

	/**
	 * A block as it can be at a place: in a vacuum a torch or lantern burnt out (with a fizz, heard on the
	 * server's side), something a flame lights unlit; anything else, or anywhere with air, as it is.
	 */
	public static BlockState asItCanBe(Level level, BlockPos pos, BlockState state) {
		if (state.is(LIT_BY_FLAME)) {
			return state.hasProperty(BlockStateProperties.LIT) && state.getValue(BlockStateProperties.LIT) && vacuumAt(level, pos)
					? state.setValue(BlockStateProperties.LIT, false) : state;
		}

		if (!BurntOut.burnsOut(state) || !vacuumAt(level, pos)) {
			return state;
		}

		if (!level.isClientSide()) {
			level.playSound(null, pos, SoundEvents.REDSTONE_TORCH_BURNOUT, SoundSource.BLOCKS, 0.5F, 2.6F + (level.getRandom().nextFloat() - level.getRandom().nextFloat()) * 0.8F);
		}

		BlockState out = BurntOut.of(state);
		return out == null ? state : out;
	}
}
