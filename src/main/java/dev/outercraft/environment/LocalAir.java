package dev.outercraft.environment;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlanetType.Air;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * What air there is where, by each body's {@link PlanetType} and how far it has been terraformed
 * ({@link Terraforming}): on and above the faces of planets whatever their type has, none in space or
 * on moons (until life is grown there).
 *
 * <p>Air like Cradle's can be breathed. Elsewhere your air runs out as it does underwater: the game's
 * own air bar, with Respiration slowing it, and Water Breathing or Conduit Power stopping it. In thin
 * air (deserts', frozen worlds', a terraformed world's on the way) a player's air runs down more slowly,
 * the harder they work the faster (see {@link ThinAir}), and never refills; other creatures breathe it.
 * Any air at all carries sound, lets fire burn ({@link Flames}) and sets what comes in fast from space
 * burning.
 */
public final class LocalAir {
	/** Running out of air away from water. */
	public static final ResourceKey<DamageType> NO_AIR = ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "no_air"));

	private LocalAir() {
	}

	/** A body's air: its type's as far as it has been terraformed, none for the star. */
	public static Air air(BodySpec body) {
		PlanetType type = PlanetType.of(body);
		return type == null ? Air.NONE : Terraforming.air(type, Terraforming.progress(body));
	}

	/** How dense a body's air is (see {@link Air#density}), as far as it has been terraformed: 0 for none. */
	public static double density(BodySpec body) {
		PlanetType type = PlanetType.of(body);
		return type == null ? 0 : Terraforming.density(type, Terraforming.progress(body));
	}

	/** Whether a body has any air at all. */
	public static boolean hasAir(BodySpec body) {
		return air(body).any();
	}

	/** The air at a place in the universe dimension. */
	public static Air airAt(double x, double z) {
		Frame frame = Universe.layout().frameAt(x, z);

		// The gaps between maps are never visited; give them the benefit of the doubt.
		if (frame == null) {
			return Air.BREATHABLE;
		}

		return frame.isFace() ? air(frame.body()) : Air.NONE;
	}

	/** The air around an entity: always breathable outside the universe dimension. */
	public static Air airAround(Entity entity) {
		return UniverseDimension.is(entity.level()) ? airAt(entity.getX(), entity.getZ()) : Air.BREATHABLE;
	}

	/** Whether an entity is somewhere with no air at all: a vacuum, where sound does not carry. */
	public static boolean isAirless(Entity entity) {
		return !airAround(entity).any();
	}

	/**
	 * Whether an entity is somewhere its air runs down for want of good air (water aside). Monsters and
	 * bats are at home in a hothouse's toxic air (its sulfur caves are full of them); nothing breathes
	 * a vacuum or a giant's gas; thin air is too thin for players alone (see {@link ThinAir}).
	 */
	public static boolean cannotBreathe(Entity entity) {
		Air air = airAround(entity);

		if (air == Air.THIN) {
			return entity instanceof Player;
		}

		return !air.breathable() && !(air == Air.TOXIC && breathesFumes(entity));
	}

	/** Whether a creature breathes toxic air: monsters and bats. */
	public static boolean breathesFumes(Entity entity) {
		MobCategory category = entity.getType().getCategory();
		return category == MobCategory.MONSTER || category == MobCategory.AMBIENT;
	}

	public static DamageSource noAir(Level level) {
		return new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(NO_AIR));
	}
}
