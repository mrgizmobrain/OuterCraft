package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.outercraft.environment.Flames;

/**
 * A furnace, smoker or blast furnace burns no fuel in a vacuum ({@link Flames}): one burning goes out,
 * and nothing in it cooks until there is air.
 */
@Mixin(AbstractFurnaceBlockEntity.class)
abstract class AbstractFurnaceBlockEntityMixin {
	@Shadow
	private int litTimeRemaining;

	@Inject(method = "serverTick", at = @At("HEAD"), cancellable = true)
	private static void outercraft$noFireInAVacuum(ServerLevel level, BlockPos pos, BlockState state, AbstractFurnaceBlockEntity entity, CallbackInfo ci) {
		if (!Flames.vacuumAt(level, pos)) {
			return;
		}

		((AbstractFurnaceBlockEntityMixin) (Object) entity).litTimeRemaining = 0;

		if (state.getValue(BlockStateProperties.LIT)) {
			level.setBlock(pos, state.setValue(BlockStateProperties.LIT, false), 3);
		}

		ci.cancel();
	}
}
