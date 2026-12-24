package dev.outercraft.environment;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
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
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType.Air;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.FrozenCaverns;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * What air there is where, by each body's {@link PlanetTraits} and how far it has been terraformed
 * ({@link Terraforming}): on and above the faces of planets whatever their type has, none in space or
 * on moons (until life is grown there).
 *
 * <p>Air like Cradle's can be breathed. Elsewhere your air runs out as it does underwater: the game's
 * own air bar, with Respiration slowing it, and Water Breathing or Conduit Power stopping it. In thin
 * air (deserts', frozen worlds', a terraformed world's on the way) a player's air runs down more slowly,
 * the harder they work the faster (see {@link ThinAir}), and never refills; other creatures breathe it.
 * Any air at all carries sound, lets fire burn ({@link Flames}) and sets what comes in fast from space
 * burning.
 *
 * <p>A sealed room with plants in it ({@link SealedRooms}) can have better air than the world round it.
 *
 * <p>A frozen world's warm depths (below {@link FrozenCaverns#warmBelow}, where its cold stops too, see {@link Cold})
 * have air like Cradle's, whatever its surface's (asked for on 2026-12-21: "the warm center of ice worlds should have
 * full breathable air; just the surface should be cold and have thin atmosphere"). So has the ground under a hollow world's crust,
 * where all its life is ({@link #underCrust}).
 */
public final class LocalAir {
	/** Running out of air away from water. */
	public static final ResourceKey<DamageType> NO_AIR = ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "no_air"));

	private LocalAir() {
	}

	/** A body's air: its type's as far as it has been terraformed, none for the star. */
	public static Air air(BodySpec body) {
		PlanetTraits world = PlanetTraits.of(body);
		return world == null ? Air.NONE : Terraforming.air(world, Terraforming.progress(body));
	}

	/** How dense a body's air is (see {@link Air#density}), as far as it has been terraformed: 0 for none. */
	public static double density(BodySpec body) {
		PlanetTraits world = PlanetTraits.of(body);
		return world == null ? 0 : Terraforming.density(world, Terraforming.progress(body));
	}

	/** Whether a body has any air at all. */
	public static boolean hasAir(BodySpec body) {
		return air(body).any();
	}

	/** The air at a place in the universe dimension. */
	public static Air airAt(double x, double z) {
		Frame frame = Universe.layout().groundFrameAt(x, z);

		// The gaps between maps are never visited; give them the benefit of the doubt. Over the galaxy's circle (between
		// the stars, and the spaces above it) there is none, at the blocks' heights too.
		if (frame == null) {
			return Interstellar.over(x, z) ? Air.NONE : Air.BREATHABLE;
		}

		return frame.isFace() ? air(frame.body()) : Air.NONE;
	}

	/** The air at a point in the universe dimension: as {@link #airAt(double, double)}, but breathable in a frozen world's warm depths and under a hollow world's crust. */
	public static Air airAt(double x, double y, double z) {
		Air air = airAt(x, z);

		if (air == Air.BREATHABLE) {
			return air;
		}

		Frame frame = Universe.layout().groundFrameAt(x, z);
		return frame != null && frame.isFace() && (inWarmDepths(frame, x, y, z) || underCrust(frame, x, y, z)) ? Air.BREATHABLE : air;
	}

	/**
	 * Whether a point of a face's map is under a hollow world's crust, as deep as its caverns begin ({@link FrozenCaverns#ROOF}): by the ground
	 * there, as its valleys may be deeper than that.
	 */
	public static boolean underCrust(Frame frame, double x, double y, double z) {
		BodySpec body = frame.body();

		if (!PlanetTraits.is(body, world -> world.has(PlanetTraits.Feature.HOLLOW))) {
			return false;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return PlanetTerrain.of(body).isUnder(p.x, p.y, p.z, FrozenCaverns.ROOF);
	}

	/** Whether a point of a face's map is in a frozen world's warm depths, below its frozen crust (see {@link FrozenCaverns#warmBelow}). */
	public static boolean inWarmDepths(Frame frame, double x, double y, double z) {
		BodySpec body = frame.body();

		if (!PlanetTraits.is(body, PlanetTraits::frozen)) {
			return false;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return body.halfWidth() - CubeFace.height(p.x, p.y, p.z) >= FrozenCaverns.of(body).warmBelow();
	}

	/**
	 * The air at a block of the universe dimension: the world's, or a sealed room's if better. A client
	 * knows only the room round its player, and takes a block it asks about (one placed within reach) to
	 * be in it, so a torch it sets in a room with air is not shown burnt out before the server says.
	 */
	public static Air airAt(Level level, BlockPos pos) {
		Air world = airAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);

		if (world == Air.BREATHABLE) {
			return world;
		}

		return better(world, level.isClientSide() ? SealedRooms.clientAir : SealedRooms.airAt(level, pos));
	}

	/**
	 * The air around an entity (at its eyes): always breathable outside the universe dimension; a sealed
	 * room's if better than the world's (on a client, for players, as the server last said).
	 */
	public static Air airAround(Entity entity) {
		if (!UniverseDimension.is(entity.level())) {
			return Air.BREATHABLE;
		}

		Air world = airAt(entity.getX(), entity.getEyeY(), entity.getZ());

		if (world == Air.BREATHABLE) {
			return world;
		}

		Air room = entity.level().isClientSide() ? entity instanceof Player ? SealedRooms.clientAir : null
				: SealedRooms.airAt(entity.level(), BlockPos.containing(entity.getEyePosition()));
		return better(world, room);
	}

	/** A room's air where it is better to breathe than the world's: breathable over all, thin over none, toxic or gas. */
	static Air better(Air world, @Nullable Air room) {
		if (room == null || world == Air.BREATHABLE || room == world) {
			return world;
		}

		return room == Air.BREATHABLE || room == Air.THIN && world != Air.THIN ? room : world;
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
