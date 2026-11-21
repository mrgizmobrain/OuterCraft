package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.monster.Enderman;

/** The synced flag that gives an Enderman its open jaw and shaking, for the eclipse Watchers. */
@Mixin(Enderman.class)
public interface EndermanAccessor {
	@Accessor("DATA_CREEPY")
	static EntityDataAccessor<Boolean> outercraft$creepy() {
		throw new AssertionError();
	}
}
