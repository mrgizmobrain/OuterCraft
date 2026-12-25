package dev.outercraft.command;

import java.util.Set;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyArrival;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.physics.GravityField;
import dev.outercraft.text.Words;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.SystemsSent;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetTerrain;

/** {@code /oc tp}, {@code /oc orbit}, {@code /oc go} and {@code /oc blackhole}: getting about by command (operators only). */
final class TravelCommands {
	/** Said for a face, a body's space; said for a star, home's. */
	static final String SPACE = "space", HOME = "home";

	/** How far outside a cluster's reach {@code /oc tp <cluster> space} puts you, in blocks. */
	private static final int SPACE_GAP = 16;
	/** How far outside a star's sphere {@code /oc go <star> outside} puts you, in blocks. */
	private static final int SPHERE_GAP = 64;

	private TravelCommands() {
	}

	/** Puts a player somewhere, moving so. Players move themselves: the speed has to be sent to the client to take effect. */
	private static void put(ServerPlayer player, ServerLevel level, double x, double y, double z, float yaw, float pitch, Vec3 speed) {
		player.teleportTo(level, x, y, z, Set.of(), yaw, pitch, true);
		player.setDeltaMovement(speed);
		player.connection.send(new ClientboundSetEntityMotionPacket(player));
	}

	// --- To a body or a cluster ----------------------------------------------------------------------

	static int teleport(CommandContext<CommandSourceStack> context, String faceName, int x, int z) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		OrbitingPlot cluster = Here.system(source).plotByName(StringArgumentType.getString(context, "body")).orElse(null);

		if (cluster != null) {
			return faceName.equalsIgnoreCase(SPACE) ? besideCluster(source, player, level, cluster) : intoCluster(source, player, level, cluster);
		}

		BodySpec body = Here.body(context);

		if (body == null) {
			return 0;
		}

		if (faceName.equalsIgnoreCase(SPACE) || body.isStar()) {
			return spaceAbove(source, player, level, body);
		}

		CubeFace face = CubeFace.parse(faceName);

		if (face == null) {
			source.sendFailure(Words.command("no_face", faceName));
			return 0;
		}

		return land(source, player, level, body, face, x, z);
	}

	/** In the space of the body a cluster goes round, a little outside its reach, moving with it, facing its middle. */
	private static int besideCluster(CommandSourceStack source, ServerPlayer player, ServerLevel level, OrbitingPlot cluster) {
		BodySpec parent = Here.system(source).body(cluster.parent());
		double t = UniverseClock.time(level);
		Vector3d where = cluster.offset(parent, t, new Vector3d()).add(-(cluster.reach() + SPACE_GAP), 0, 0);
		Vector3d speed = cluster.velocity(parent, t, new Vector3d());
		parent.spaceTransform().bodyToPlot(where, where);
		put(player, level, where.x, where.y, where.z, -90, 0, new Vec3(speed.x, speed.y, speed.z));
		source.sendSuccess(() -> Words.command("tp.beside", SPACE_GAP, cluster.name(), Words.number("%.2f", speed.length())), true);
		return 1;
	}

	/** Just inside a cluster's reach, at rest beside it, facing its middle. */
	private static int intoCluster(CommandSourceStack source, ServerPlayer player, ServerLevel level, OrbitingPlot cluster) {
		FaceTransform middle = cluster.transform();
		double out = (cluster.buildRadius() + cluster.reach()) / 2.0;
		put(player, level, middle.originX() - out + 0.5, middle.originY() + 0.5, middle.originZ() + 0.5, -90, 0, Vec3.ZERO);
		source.sendSuccess(() -> Words.command(cluster.built() ? "tp.built" : "tp.cluster", cluster.name()), true);
		return 1;
	}

	/**
	 * Straight above the middle of a body's top face, a little outside the ceiling (or, for a star, well clear of its
	 * heat). From here you fall back slowly.
	 */
	private static int spaceAbove(CommandSourceStack source, ServerPlayer player, ServerLevel level, BodySpec body) {
		FaceTransform space = body.spaceTransform();
		double height = body.isStar() ? body.scorchRadius() * 2 : body.ceilingRadius() + 16;
		put(player, level, space.originX() + 0.5, space.originY() + height, space.originZ() + 0.5, player.getYRot(), player.getXRot(), Vec3.ZERO);
		source.sendSuccess(() -> Words.command("tp.space", body.name()), true);
		return 1;
	}

	/** On a body's face, at face coordinates x, z: the middle of the face is (0, 0), as the F3 screen shows it. */
	private static int land(CommandSourceStack source, ServerPlayer player, ServerLevel level, BodySpec body, CubeFace face, int x, int z) {
		if (Math.abs(x) >= body.halfWidth() || Math.abs(z) >= body.halfWidth()) {
			source.sendFailure(Words.command("tp.outside", body.name(), -body.halfWidth(), body.halfWidth() - 1));
			return 0;
		}

		// Stand on the ground, or on the water if it is a lake (moons hold none).
		FaceTransform transform = body.faceTransform(face);
		int ground = PlanetTerrain.of(body).groundOffset(face, x, z);
		int y = PlotLayout.SURFACE_Y + (PlanetTerrain.of(body).hasSeas() ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground);
		int px = transform.originX() + x, pz = transform.originZ() + z;

		// (All the chunks there at once: a face's middle is a corner of four, and the server would stand still for one after the other.)
		level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, new ChunkPos(px >> 4, pz >> 4), 2);

		// A tree (or anything else) standing there: land on top of it instead of inside it.
		if (!level.getBlockState(new BlockPos(px, y, pz)).canBeReplaced() || !level.getBlockState(new BlockPos(px, y + 1, pz)).canBeReplaced()) {
			y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, px, pz);
		}

		player.teleportTo(level, px + 0.5, y, pz + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
		source.sendSuccess(() -> x == 0 && z == 0 ? Words.command("tp.face", body.name(), Words.face(face))
				: Words.command("tp.face.at", body.name(), Words.face(face), x, z), true);
		return 1;
	}

	/**
	 * Puts the player on the body's east side, above the ceiling, moving south at exactly the speed
	 * that keeps a circle: an orbit around the body's vertical axis, facing the way they are going.
	 */
	static int orbit(CommandContext<CommandSourceStack> context, double height) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = Here.level(source);
		BodySpec body = level == null ? null : Here.body(context);

		if (body == null) {
			return 0;
		}

		// Round the star, the height counts from where its heat stops, not from its (meaningless) ceiling.
		double radius = (body.isStar() ? body.scorchRadius() : body.ceilingRadius()) + height;

		if (radius > Universe.influenceRadius(body) - 16) {
			source.sendFailure(Words.command("orbit.too_far", body.name(), Math.round(Universe.influenceRadius(body))));
			return 0;
		}

		double speed = GravityField.circularSpeed(body, radius);
		FaceTransform space = body.spaceTransform();

		// Creative flight ignores gravity, so an orbit needs it switched off.
		if (player.getAbilities().flying) {
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		}

		put(player, level, space.originX() + radius, space.originY(), space.originZ(), 0, 0, new Vec3(0, 0, speed));
		source.sendSuccess(() -> Words.command("orbit.success", body.name(), Words.number("%.0f", radius), Words.number("%.1f", speed * 20),
				Words.number("%.0f", GravityField.period(body, radius) / 20)), true);
		return 1;
	}

	// --- To another star, or home --------------------------------------------------------------------

	/** Takes the player to another star's system (by its star's name), or home: to the top of its most temperate planet. */
	static int go(CommandSourceStack source, String name) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		Universe home = Here.home(source), system;

		if (name.equalsIgnoreCase(HOME)) {
			system = home;
		} else {
			Galaxy galaxy = Galaxy.of(home);
			int number = galaxy.byName(name);

			if (number < 0) {
				source.sendFailure(Words.command("no_star", name));
				return 0;
			}

			system = home.systemFor(number);

			if (system == null) {
				source.sendFailure(Words.command("only_in_the_sky", galaxy.name(number)));
				return 0;
			}
		}

		// Its client is told what the system is before it gets there.
		SystemsSent.tell(player, system);
		BodySpec arrival = system.body(SystemGenerator.arrival(system));

		if (arrival.isStar()) {
			spaceAbove(source, player, level, arrival);
		} else {
			int[] dry = GalaxyArrival.dryLanding(arrival);
			land(source, player, level, arrival, CubeFace.POS_Y, dry[0], dry[1]);
		}

		if (!system.isHome()) {
			Galaxy.StarSystem catalog = system.starSystem();
			source.sendSuccess(() -> Words.command("go.success", system.star().name(), Words.star(catalog.kind()),
					Words.number("%.0f", ListCommands.lightYears(Galaxy.of(home).home(), catalog)), Words.blocks(home.geometry().spaceRadius())), false);
		}

		// Where it has come down, from its traits.
		if (!arrival.isStar() && ListCommands.toldByTraits(system, arrival)) {
			BodySpec twin = system.twin(arrival);
			source.sendSuccess(() -> Words.sentences(Words.command("go.arrival", arrival.name(), PlanetDescription.phrase(system.traits(arrival))),
					PlanetDescription.sentences(system.traits(arrival)), twin == null ? null : Words.command("go.twin", twin.name())), false);
		}

		return 1;
	}

	/**
	 * Puts the player out between the stars (Phase 7c), just outside a star's sphere (the way into its system), at rest
	 * and facing it: on the side toward home, or for home's own star, toward the galaxy's center.
	 */
	static int outside(CommandSourceStack source, String name) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		Interstellar map = Interstellar.of(Here.home(source));
		int number = name.equalsIgnoreCase(HOME) ? 0 : map.galaxy().byName(name);

		if (number < 0) {
			source.sendFailure(Words.command("no_star", name));
			return 0;
		}

		if (!map.reachable(number)) {
			source.sendFailure(Words.command("only_in_the_sky", map.galaxy().name(number)));
			return 0;
		}

		Vector3d place = map.place(number, new Vector3d());
		Vector3d toward = number == 0 ? map.toWorld(new Vector3d(), new Vector3d()) : map.place(0, new Vector3d());
		Vector3d out = toward.sub(place).normalize();
		Vector3d at = new Vector3d(place).fma(map.edge() + SPHERE_GAP, out);
		put(player, level, at.x, at.y, at.z, yawBack(out), pitchBack(out), Vec3.ZERO);
		source.sendSuccess(() -> Words.command("go.outside", SPHERE_GAP, map.galaxy().name(number)), true);
		return 1;
	}

	/** The way to look back along {@code out}. */
	private static float yawBack(Vector3d out) {
		return (float) Math.toDegrees(Math.atan2(out.x, -out.z));
	}

	private static float pitchBack(Vector3d out) {
		return (float) Math.toDegrees(Math.asin(out.y));
	}

	// --- To the black hole ---------------------------------------------------------------------------

	/** To the Nether's band, so far from the black hole toward home's gateway, facing it. */
	static int blackHole(CommandSourceStack source, double distance) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel nether = GalaxyWorlds.level(source.getServer(), Galaxies.number(source.getLevel()), Galaxies.Part.NETHER);
		ServerLevel stars = Here.galaxyLevel(source);

		if (nether == null || stars == null || !UniverseDimension.is(stars)) {
			source.sendFailure(Words.command("no_nether"));
			return 0;
		}

		NetherGateways gateways = NetherGateways.of(UniverseDimension.universe(stars));
		Vector3dc hole = gateways.blackHole();
		Vector3d home = gateways.place(0, new Vector3d());
		Vector3d back = new Vector3d(home.x - hole.x(), 0, home.z - hole.z()).normalize();
		double x = hole.x() + back.x * distance, z = hole.z() + back.z * distance;
		player.teleportTo(nether, x, hole.y(), z, Set.of(), yawBack(back), 0, true);
		source.sendSuccess(() -> Words.command("blackhole.nether", Words.number("%.0f", distance), Words.number("%.0f", Math.hypot(x - home.x, z - home.z))), false);
		return 1;
	}

	/**
	 * Out between the stars, so far from the galaxy's black hole (see GalacticCenter), toward home's star, facing it, at
	 * rest.
	 */
	static int blackHoleInSpace(CommandSourceStack source, double distance) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		Interstellar map = Interstellar.of(UniverseDimension.universe(level));
		Vector3dc hole = map.blackHole();
		Vector3d back = map.place(0, new Vector3d()).sub(hole).normalize();
		Vector3d at = new Vector3d(hole).fma(distance, back);
		put(player, level, at.x, at.y - player.getBbHeight() / 2, at.z, yawBack(back), pitchBack(back), Vec3.ZERO);
		source.sendSuccess(() -> Words.command("blackhole.space", Words.blocks(distance)), false);
		return 1;
	}
}
