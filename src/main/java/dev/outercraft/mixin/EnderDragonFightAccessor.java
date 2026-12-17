package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.world.level.dimension.end.EnderDragonFight;

/** For another galaxy's fight in home's End (see GalaxyFights): its exit portal's frame laid as its fight begins. */
@Mixin(EnderDragonFight.class)
public interface EnderDragonFightAccessor {
	@Invoker("spawnExitPortal")
	void outercraft$spawnExitPortal(boolean activated);
}
