package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;

import dev.outercraft.nether.NetherLayers;

/**
 * A block placed past the edge of a layer of the Nether (Phase 7d), built up out of the floor into the
 * band, say, goes into the layer it is seen in, where it is drawn and stood on, rather than into heights of
 * its own layer's map that are never drawn.
 */
@Mixin(BlockPlaceContext.class)
abstract class NetherPlacingMixin extends UseOnContext {
	private NetherPlacingMixin() {
		super(null, null, null);
	}

	@ModifyReturnValue(method = "getClickedPos", at = @At("RETURN"))
	private BlockPos outercraft$intoTheLayerItIsSeenIn(BlockPos pos) {
		return NetherLayers.is(getLevel()) ? NetherLayers.placeFor(pos, getLevel().getGameTime()) : pos;
	}
}
