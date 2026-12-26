package dev.outercraft.nether;

import org.joml.Vector3d;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemsSent;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.StarGround;

/**
 * The only ways into and out of the Nether (Phase 7d): down through a star's lava sea, out of its gateway
 * in the band; and into a gateway, out onto one of its star's outcrops, on the star's top face.
 */
public final class StarCrossings {
	/** How far from its star's top face's middle an outcrop to stand on is looked for. */
	private static final int LOOK = 96;

	private StarCrossings() {
	}

	/** Down out of a star's sea: out of its gateway's underside, drifting away from it. */
	public static void toNether(Entity entity, BodySpec star) {
		MinecraftServer server = entity.level().getServer();
		// Its own galaxy's Nether (Phase 7f).
		ServerLevel nether = server == null ? null : GalaxyWorlds.level(server, Galaxies.number(entity.level()), Galaxies.Part.NETHER);

		if (nether == null) {
			return;
		}

		NetherGateways gateways = NetherGateways.of(Universe.layout());
		int system = star.system();

		if (system >= gateways.count()) {
			return;
		}

		Vector3d place = gateways.place(system, new Vector3d());
		double radius = gateways.radius(system);
		Vec3 at = new Vec3(place.x, place.y - radius - 1.5 - entity.getBbHeight(), place.z);
		entity.clearFire();
		entity.teleport(new TeleportTransition(nether, at, new Vec3(0, -0.1, 0), entity.getYRot(), entity.getXRot(), TeleportTransition.DO_NOTHING));

		if (entity instanceof ServerPlayer player) {
			Milestones.intoTheNether(player);
		}

		OuterCraft.LOGGER.debug("{} dove through {} into the Nether", entity.getName().getString(), star.name());
	}

	/** Into a gateway: out on one of its star's outcrops, on its top face. */
	public static void toStar(Entity entity, int system) {
		MinecraftServer server = entity.level().getServer();
		Universe universe = Universe.system(system);

		if (server == null || universe == null) {
			return;
		}

		BodySpec star = universe.star();

		if (!StarGround.fits(star)) {
			return;
		}

		BlockPos stand = standing(star);

		if (entity instanceof ServerPlayer player) {
			SystemsSent.tell(player, universe);
		}

		ServerLevel stars = GalaxyWorlds.level(server, Galaxies.number(entity.level()), Galaxies.Part.UNIVERSE);
		entity.teleport(new TeleportTransition(stars != null ? stars : server.overworld(), Vec3.atBottomCenterOf(stand), Vec3.ZERO, entity.getYRot(), 0, TeleportTransition.DO_NOTHING));

		if (entity instanceof ServerPlayer player) {
			Milestones.outByGateway(player, system);
		}

		OuterCraft.LOGGER.debug("{} came out of {}'s gateway onto it at {}", entity.getName().getString(), star.name(), stand);
	}

	/** Where to come out on a star: on an outcrop near its top face's middle, or failing one, over its sea there. */
	public static BlockPos standing(BodySpec star) {
		BlockPos stand = StarGround.standingNear(star, CubeFace.POS_Y, 0, 0, LOOK);

		if (stand == null) {
			FaceTransform transform = star.faceTransform(CubeFace.POS_Y);
			stand = new BlockPos(transform.originX(), StarGround.SEA + 1, transform.originZ());
		}

		return stand;
	}
}
