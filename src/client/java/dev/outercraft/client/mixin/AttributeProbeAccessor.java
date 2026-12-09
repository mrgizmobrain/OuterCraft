package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;

/** The camera's blend of the biomes round it, for reading the game's sky colors there at other times of day (see AtmosphereSky). */
@Mixin(EnvironmentAttributeProbe.class)
public interface AttributeProbeAccessor {
	@Accessor("biomeInterpolator")
	SpatialAttributeInterpolator outercraft$biomeInterpolator();
}
