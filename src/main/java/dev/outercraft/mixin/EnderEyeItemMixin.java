package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.EnderEyeItem;
import net.minecraft.world.level.levelgen.structure.Structure;

import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.UniverseDimension;

/** An Eye of Ender thrown in the universe flies toward the End portal frame in the home moon's core (see {@link EndPortalCore}), there being no strongholds. */
@Mixin(EnderEyeItem.class)
abstract class EnderEyeItemMixin {
	@WrapOperation(method = "use", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;findNearestMapStructure(Lnet/minecraft/tags/TagKey;Lnet/minecraft/core/BlockPos;IZ)Lnet/minecraft/core/BlockPos;"))
	private BlockPos outercraft$towardTheMoonsCore(ServerLevel level, TagKey<Structure> tag, BlockPos origin, int radius, boolean createReference, Operation<BlockPos> original) {
		if (!UniverseDimension.is(level)) {
			return original.call(level, tag, origin, radius, createReference);
		}

		return EndPortalCore.eyeTarget(level, origin.getX() + 0.5, origin.getY() + 1.0, origin.getZ() + 0.5);
	}
}
