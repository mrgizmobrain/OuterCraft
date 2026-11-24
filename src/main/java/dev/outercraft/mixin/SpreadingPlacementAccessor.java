package dev.outercraft.mixin;

import java.util.Optional;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;

/** What a structure set's placement keeps to itself, to copy it with a different spacing (see {@code worldgen.FacedStructures}). */
@Mixin(AbstractSpreadingStructurePlacement.class)
@SuppressWarnings("deprecation")
public interface SpreadingPlacementAccessor {
	@Invoker("frequencyReductionMethod")
	AbstractSpreadingStructurePlacement.FrequencyReductionMethod outercraft$frequencyReductionMethod();

	@Invoker("frequency")
	float outercraft$frequency();

	@Invoker("salt")
	int outercraft$salt();

	@Invoker("exclusionZone")
	Optional<AbstractSpreadingStructurePlacement.ExclusionZone> outercraft$exclusionZone();
}
