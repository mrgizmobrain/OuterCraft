package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.dimension.end.EnderDragonFight;

import dev.outercraft.galaxy.GalaxyFights;

/** A crystal on another galaxy's island in home's End, destroyed: told to that island's fight (see GalaxyFights), not home's. */
@Mixin(EndCrystal.class)
abstract class EndCrystalMixin {
	@WrapOperation(method = "onDestroyedBy", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getDragonFight()Lnet/minecraft/world/level/dimension/end/EnderDragonFight;"))
	private EnderDragonFight outercraft$itsIslands(ServerLevel level, Operation<EnderDragonFight> original) {
		EndCrystal self = (EndCrystal) (Object) this;
		EnderDragonFight galaxy = GalaxyFights.fightAt(level, self.getX(), self.getZ());
		return galaxy != null ? galaxy : original.call(level);
	}
}
