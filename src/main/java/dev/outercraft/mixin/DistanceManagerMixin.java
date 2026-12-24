package dev.outercraft.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;

import dev.outercraft.tracking.TicketsOf;

/** Told which level's tickets it keeps, for {@link PlayerTicketTrackerMixin}. */
@Mixin(DistanceManager.class)
abstract class DistanceManagerMixin implements TicketsOf {
	@Unique
	private @Nullable ServerLevel outercraft$level;

	@Override
	public void outercraft$setLevel(ServerLevel level) {
		outercraft$level = level;
	}

	@Override
	public @Nullable ServerLevel outercraft$level() {
		return outercraft$level;
	}
}
