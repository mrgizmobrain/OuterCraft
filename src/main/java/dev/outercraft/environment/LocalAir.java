package dev.outercraft.environment;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Where there is air to breathe: on and above the faces of planets. Space and the airless moons have
 * none, and there your air runs out exactly as it does underwater: the game's own air bar, with
 * Respiration slowing it, and Water Breathing or Conduit Power stopping it.
 */
public final class LocalAir {
	/** Running out of air away from water. */
	public static final ResourceKey<DamageType> NO_AIR = ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "no_air"));

	private LocalAir() {
	}

	/** Whether a body has an atmosphere. */
	public static boolean hasAir(BodySpec body) {
		return body.kind() == BodySpec.Kind.PLANET;
	}

	/** Whether there is air to breathe at a place in the universe dimension. */
	public static boolean hasAir(double x, double z) {
		Frame frame = Universe.layout().frameAt(x, z);
		// The gaps between maps are never visited; give them the benefit of the doubt.
		return frame == null || !frame.isSpace() && hasAir(frame.body());
	}

	/** Whether an entity is somewhere it cannot breathe for want of air (water aside). */
	public static boolean isAirless(Entity entity) {
		Level level = entity.level();
		return UniverseDimension.is(level) && !hasAir(entity.getX(), entity.getZ());
	}

	public static DamageSource noAir(Level level) {
		return new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(NO_AIR));
	}
}
