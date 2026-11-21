package dev.outercraft.command;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.Belt;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * The {@code /oc} command family: tools for getting around and inspecting the universe while the
 * mod is being built.
 *
 * <ul>
 *   <li>{@code /oc where} — which body and frame you are in, your position relative to the body, and how orbital the physics is there</li>
 *   <li>{@code /oc system} — every body: what it circles, how far out, how long a lap takes, how far it is from you</li>
 *   <li>{@code /oc tp <body> [face [x z]|space]} — teleport to a face (its middle, or face coordinates as F3 shows them), or to just above the ceiling (operators only)</li>
 *   <li>{@code /oc tp <cluster> [space]} — teleport into a cluster of the asteroid belt, near its edge, or to space just outside it, moving with it (operators only)</li>
 *   <li>{@code /oc orbit <body> [height]} — put yourself in a circular orbit that many blocks above the ceiling (operators only)</li>
 *   <li>{@code /oc time} — the time of day where you are; {@code /oc time skip <ticks>} and {@code /oc time until <sunrise|noon|sunset|midnight>} move the whole solar system forward (operators only)</li>
 *   <li>{@code /oc eclipse} — the next eclipse seen from where you are; {@code /oc eclipse until <start|peak>} moves the solar system forward to it (operators only)</li>
 * </ul>
 */
public final class OuterCraftCommands {
	private static final String SPACE = "space";

	/** How far outside a cluster's reach {@code /oc tp <cluster> space} puts you, in blocks. */
	private static final int SPACE_GAP = 16;

	/** Default height above the ceiling for {@code /oc orbit}. */
	private static final double DEFAULT_ORBIT_HEIGHT = 32;

	private static final SuggestionProvider<CommandSourceStack> BODY_NAMES = (context, builder) ->
			SharedSuggestionProvider.suggest(Stream.concat(universe(context.getSource()).bodies().stream().map(b -> b.name().toLowerCase(Locale.ROOT)),
					universe(context.getSource()).plots().stream().map(p -> p.name().toLowerCase(Locale.ROOT))), builder);

	private static final SuggestionProvider<CommandSourceStack> FACE_NAMES = (context, builder) ->
			SharedSuggestionProvider.suggest(Stream.concat(Arrays.stream(CubeFace.values()).map(CubeFace::friendlyName), Stream.of(SPACE)), builder);

	private OuterCraftCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("oc")
				.then(Commands.literal("where").executes(context -> where(context.getSource())))
				.then(Commands.literal("system").executes(context -> system(context.getSource())))
				.then(Commands.literal("tp")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("body", StringArgumentType.word())
								.suggests(BODY_NAMES)
								.executes(context -> teleport(context, CubeFace.POS_Y.friendlyName(), 0, 0))
								.then(Commands.argument("face", StringArgumentType.word())
										.suggests(FACE_NAMES)
										.executes(context -> teleport(context, StringArgumentType.getString(context, "face"), 0, 0))
										.then(Commands.argument("x", IntegerArgumentType.integer())
												.then(Commands.argument("z", IntegerArgumentType.integer())
														.executes(context -> teleport(context, StringArgumentType.getString(context, "face"),
																IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "z"))))))))
				.then(Commands.literal("orbit")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("body", StringArgumentType.word())
								.suggests(BODY_NAMES)
								.executes(context -> orbit(context, DEFAULT_ORBIT_HEIGHT))
								.then(Commands.argument("height", DoubleArgumentType.doubleArg(2, 50000))
										.executes(context -> orbit(context, DoubleArgumentType.getDouble(context, "height"))))))
				.then(Commands.literal("time")
						.executes(context -> time(context.getSource()))
						.then(Commands.literal("skip")
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.then(Commands.argument("ticks", IntegerArgumentType.integer(1))
										.executes(context -> skip(context.getSource(), IntegerArgumentType.getInteger(context, "ticks")))))
						.then(Commands.literal("until")
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.then(Commands.argument("moment", StringArgumentType.word())
										.suggests((context, builder) -> SharedSuggestionProvider.suggest(MOMENTS.keySet(), builder))
										.executes(context -> until(context.getSource(), StringArgumentType.getString(context, "moment"))))))
				.then(Commands.literal("eclipse")
						.executes(context -> eclipse(context.getSource(), null))
						.then(Commands.literal("until")
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.then(Commands.literal("start").executes(context -> eclipse(context.getSource(), EclipseMoment.START)))
								.then(Commands.literal("peak").executes(context -> eclipse(context.getSource(), EclipseMoment.PEAK))))));
	}

	private enum EclipseMoment {
		START, PEAK
	}

	/**
	 * Tells the next eclipse seen from where the command is run (or the one under way), and with a
	 * moment given, moves the solar system forward to its start or its peak.
	 */
	private static int eclipse(CommandSourceStack source, @Nullable EclipseMoment skipTo) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe universe = universe(source);
		Vec3 at = source.getPosition();
		Frame frame = universe.frameAt(at.x, at.z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			source.sendFailure(Component.literal("Eclipses are looked for from the ground of a body; in space it is always day."));
			return 0;
		}

		BodySpec body = frame.body();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		long now = UniverseClock.time(level);
		BodySpec planet = body.kind() == BodySpec.Kind.MOON ? universe.parent(body) : body;
		double within = 2 * planet.orbit().period(GravityField.mu(universe.parent(planet)));
		Eclipses.Eclipse found = Eclipses.next(universe, body, frame.face(), p, now, within);

		if (found == null) {
			source.sendSuccess(() -> Component.literal("No eclipse can be seen from here in the next " + duration(within) + "."), false);
			return 0;
		}

		source.sendSuccess(() -> Component.literal(describe(found, now)), false);

		if (skipTo == null) {
			return 1;
		}

		double target = skipTo == EclipseMoment.START ? found.start() : found.peak();

		if (target <= now) {
			source.sendFailure(Component.literal(skipTo == EclipseMoment.START ? "It has already started." : "It is already past its peak."));
			return 0;
		}

		return skip(source, (long) Math.ceil(target - now));
	}

	/** An eclipse in words, with its times counted from now. */
	private static String describe(Eclipses.Eclipse e, long now) {
		boolean solar = e.kind() == Eclipses.Kind.SOLAR;
		String kind = (e.total() ? "A total " : "A partial ") + (solar ? "solar" : "lunar") + " eclipse: ";
		String what = solar
				? e.by().name() + (e.total() ? " covers all of " : String.format(Locale.ROOT, " covers up to %.0f%% of ", 100 * e.greatest())) + e.of().name() + "."
				: e.of().name() + (e.total() ? " passes right through " : String.format(Locale.ROOT, " goes up to %.0f%% dark in ", 100 * e.greatest()))
						+ e.by().name() + "'s shadow.";
		String when = e.underWay() ? " It is under way" : " It starts in " + soon(e.start() - now);
		String peak = e.total()
				? String.format(Locale.ROOT, ", total from %s to %s from now", soon(e.totalFrom() - now), soon(e.totalTo() - now))
				: e.peak() >= now ? ", at its deepest in " + soon(e.peak() - now) : ", past its deepest";
		return kind + what + when + peak + ", and is over in " + soon(e.end() - now) + ".";
	}

	/** A short wait in words: seconds under two minutes, else as {@link #duration}. */
	private static String soon(double ticks) {
		double seconds = Math.max(0, ticks) / 20;
		return seconds < 120 ? String.format(Locale.ROOT, "%.0f seconds", seconds) : duration(ticks);
	}

	/** Times of day {@code /oc time until} knows, in the game's day ticks. */
	private static final Map<String, Integer> MOMENTS = Map.of(
			"sunrise", SolarTime.SUNRISE, "noon", SolarTime.NOON, "sunset", SolarTime.SUNSET, "midnight", SolarTime.MIDNIGHT);

	/** The time of day where the command is run, and when it next changes between day and night. */
	private static int time(CommandSourceStack source) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe universe = universe(source);
		long t = UniverseClock.time(level);
		Vec3 at = source.getPosition();
		Frame frame = universe.frameAt(at.x, at.z);
		String clock = String.format(Locale.ROOT, " Universe time %d (%d of it skipped by sleeping or commands).", t, UniverseClock.skipped());

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			source.sendSuccess(() -> Component.literal("In space it is always day: nothing stands between you and the star." + clock), false);
			return 1;
		}

		BodySpec body = frame.body();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double now = SolarTime.dayTicks(universe, body, frame.face(), p.x, p.y, p.z, t);
		boolean day = SolarTime.isDay(now);
		double change = SolarTime.ticksUntil(universe, body, frame.face(), p.x, p.y, p.z, t, day ? SolarTime.SUNSET : SolarTime.SUNRISE);
		String message = String.format(Locale.ROOT, "%s, %s face: %s, %s. The star %s in %.1f minutes; a whole day here lasts %.1f minutes.%s",
				body.name(), frame.face().friendlyName(), SolarTime.clock(now), day ? "day" : "night", day ? "sets" : "rises", change / 20 / 60,
				SolarTime.dayLength(universe, body) / 20 / 60, clock);
		source.sendSuccess(() -> Component.literal(message), false);
		return (int) now;
	}

	/** Moves the whole solar system forward in time. */
	private static int skip(CommandSourceStack source, long ticks) {
		if (universeLevel(source) == null) {
			return 0;
		}

		UniverseClock.skip(source.getServer(), ticks);
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Moved the solar system %d ticks (%.1f minutes) forward.", ticks, ticks / 20.0 / 60)), true);
		time(source);
		return 1;
	}

	/** Moves the whole solar system forward until it is the given time of day where the command is run. */
	private static int until(CommandSourceStack source, String moment) {
		ServerLevel level = universeLevel(source);
		Integer target = MOMENTS.get(moment.toLowerCase(Locale.ROOT));

		if (level == null) {
			return 0;
		}

		if (target == null) {
			source.sendFailure(Component.literal("Unknown time '" + moment + "'. Use sunrise, noon, sunset or midnight."));
			return 0;
		}

		Universe universe = universe(source);
		Vec3 at = source.getPosition();
		Frame frame = universe.frameAt(at.x, at.z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			source.sendFailure(Component.literal("The time of day only changes on the ground; in space it is always day."));
			return 0;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double wait = SolarTime.ticksUntil(universe, frame.body(), frame.face(), p.x, p.y, p.z, UniverseClock.time(level), target);
		return skip(source, (long) Math.ceil(wait) + 1);
	}

	private static Universe universe(CommandSourceStack source) {
		return UniverseDimension.universe(source.getServer().overworld());
	}

	/** The universe dimension, or {@code null} (after telling the player) if this world is not an OuterCraft one. */
	private static ServerLevel universeLevel(CommandSourceStack source) {
		ServerLevel overworld = source.getServer().overworld();

		if (!(overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator)) {
			source.sendFailure(Component.literal("This world was not created with the OuterCraft Universe world type."));
			return null;
		}

		return overworld;
	}

	/** The body named by the command's "body" argument, or {@code null} after telling the player it does not exist. */
	private static BodySpec bodyArgument(CommandContext<CommandSourceStack> context) {
		String name = StringArgumentType.getString(context, "body");
		BodySpec body = universe(context.getSource()).byName(name).orElse(null);

		if (body == null) {
			context.getSource().sendFailure(Component.literal("Unknown body '" + name + "'."));
		}

		return body;
	}

	private static int teleport(CommandContext<CommandSourceStack> context, String faceName, int x, int z) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);
		OrbitingPlot cluster = level == null ? null : universe(source).plotByName(StringArgumentType.getString(context, "body")).orElse(null);

		if (cluster != null && faceName.equalsIgnoreCase(SPACE)) {
			// In the space of the body it goes round, a little outside its reach, moving with it, facing its middle.
			BodySpec parent = universe(source).body(cluster.parent());
			double t = UniverseClock.time(level);
			Vector3d where = cluster.offset(parent, t, new Vector3d()).add(-(cluster.reach() + SPACE_GAP), 0, 0);
			Vector3d speed = cluster.velocity(parent, t, new Vector3d());
			parent.spaceTransform().bodyToPlot(where, where);
			player.teleportTo(level, where.x, where.y, where.z, Set.of(), -90, 0, true);
			player.setDeltaMovement(speed.x, speed.y, speed.z);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
			source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Teleported to space %d blocks from %s's reach, moving with it at %.2f blocks a tick.",
					SPACE_GAP, cluster.name(), speed.length())), true);
			return 1;
		}

		if (cluster != null) {
			// Just inside its reach, at rest beside it, facing its middle.
			FaceTransform middle = cluster.transform();
			double out = (cluster.buildRadius() + cluster.reach()) / 2.0;
			player.teleportTo(level, middle.originX() - out + 0.5, middle.originY() + 0.5, middle.originZ() + 0.5, Set.of(), -90, 0, true);
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
			source.sendSuccess(() -> Component.literal("Teleported to " + cluster.name() + ", a cluster of the asteroid belt (weightless)."), true);
			return 1;
		}

		BodySpec body = level == null ? null : bodyArgument(context);

		if (body == null) {
			return 0;
		}

		if (faceName.equalsIgnoreCase(SPACE) || body.isStar()) {
			// Straight above the middle of the top face, a little outside the ceiling (or, for the star,
			// well clear of its heat). From here you fall back slowly.
			FaceTransform space = body.spaceTransform();
			double height = body.isStar() ? body.scorchRadius() * 2 : body.ceilingRadius() + 16;
			player.teleportTo(level, space.originX() + 0.5, space.originY() + height, space.originZ() + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
			source.sendSuccess(() -> Component.literal("Teleported to space above " + body.name() + "."), true);
			return 1;
		}

		CubeFace face = CubeFace.parse(faceName);

		if (face == null) {
			source.sendFailure(Component.literal("Unknown face '" + faceName + "'. Use top, bottom, east, west, south, north or space."));
			return 0;
		}

		// Face coordinates: the middle of the face is (0, 0), the same as the F3 screen shows.
		if (Math.abs(x) >= body.halfWidth() || Math.abs(z) >= body.halfWidth()) {
			source.sendFailure(Component.literal(body.name() + "'s faces run from -" + body.halfWidth() + " to " + (body.halfWidth() - 1) + "."));
			return 0;
		}

		// Stand on the ground, or on the water if it is a lake.
		FaceTransform transform = body.faceTransform(face);
		int ground = PlanetTerrain.of(body).groundOffset(face, x, z);
		int y = PlotLayout.SURFACE_Y + Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET);
		int px = transform.originX() + x, pz = transform.originZ() + z;

		// A tree (or anything else) standing there: land on top of it instead of inside it.
		if (!level.getBlockState(new BlockPos(px, y, pz)).canBeReplaced() || !level.getBlockState(new BlockPos(px, y + 1, pz)).canBeReplaced()) {
			y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, px, pz);
		}

		player.teleportTo(level, px + 0.5, y, pz + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);

		String where = x == 0 && z == 0 ? "" : " at " + x + ", " + z;
		source.sendSuccess(() -> Component.literal("Teleported to " + body.name() + ", " + face.friendlyName() + " face" + where + "."), true);
		return 1;
	}

	/**
	 * Puts the player on the body's east side, above the ceiling, moving south at exactly the speed
	 * that keeps a circle: an orbit around the body's vertical axis, facing the way they are going.
	 */
	private static int orbit(CommandContext<CommandSourceStack> context, double height) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);
		BodySpec body = level == null ? null : bodyArgument(context);

		if (body == null) {
			return 0;
		}

		// Round the star, the height counts from where its heat stops, not from its (meaningless) ceiling.
		double radius = (body.isStar() ? body.scorchRadius() : body.ceilingRadius()) + height;

		if (radius > Universe.influenceRadius(body) - 16) {
			source.sendFailure(Component.literal("That is outside " + body.name() + "'s reach (" + Math.round(Universe.influenceRadius(body)) + " blocks from its center)."));
			return 0;
		}
		double speed = GravityField.circularSpeed(body, radius);
		FaceTransform space = body.spaceTransform();

		// Creative flight ignores gravity, so an orbit needs it switched off.
		if (player.getAbilities().flying) {
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		}

		player.teleportTo(level, space.originX() + radius, space.originY(), space.originZ(), Set.of(), 0, 0, true);
		player.setDeltaMovement(0, 0, speed);
		// Players move themselves; the speed has to be sent to the client to take effect.
		player.connection.send(new ClientboundSetEntityMotionPacket(player));

		String message = String.format(Locale.ROOT, "Orbiting %s %.0f blocks from its center at %.1f blocks a second; one lap takes %.0f seconds.",
				body.name(), radius, speed * 20, GravityField.period(body, radius) / 20);
		source.sendSuccess(() -> Component.literal(message), true);
		return 1;
	}

	/** One line per body: what it is, what it circles, how far out, how long a lap takes, and where it is now relative to you. */
	private static int system(CommandSourceStack source) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe universe = universe(source);
		double t = UniverseClock.time(level);
		Frame here = universe.frameAt(source.getPosition().x, source.getPosition().z);
		Vector3d you = new Vector3d();

		if (here != null) {
			Vector3d p = here.plotToSpace(new Vector3d(source.getPosition().x, source.getPosition().y, source.getPosition().z), t, new Vector3d());
			universe.stateOf(here.body(), t, you, null);
			you.add(p);
		}

		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "World size %sx: orbits, trips and years take about %.1fx as long as at 1x.",
				new java.math.BigDecimal(universe.scale()).stripTrailingZeros().toPlainString(), WorldScale.speed(universe.scale()))), false);

		for (BodySpec body : universe.bodies()) {
			Vector3d where = new Vector3d();
			universe.stateOf(body, t, where, null);
			String distance = here == null ? "" : String.format(Locale.ROOT, ", %.0f blocks from you", where.distance(you));
			String line;

			if (body.isStar()) {
				line = String.format(Locale.ROOT, "%s: star, %d blocks across, turning once every %s%s", body.name(), 2 * body.halfWidth(),
						duration(body.spin().period()), distance);
			} else {
				BodySpec parent = universe.parent(body);
				String day = (body.kind() == BodySpec.Kind.MOON ? "always the same side toward " + parent.name() + ", " : "")
						+ "a day of " + duration(SolarTime.dayLength(universe, body));
				line = String.format(Locale.ROOT, "%s: %s of %s, %d blocks across, %.0f blocks out, a lap every %s, %s, reach %.0f%s",
						body.name(), body.kind().name().toLowerCase(Locale.ROOT), parent.name(), 2 * body.halfWidth(), body.orbit().semiMajorAxis(),
						duration(body.orbit().period(GravityField.mu(parent))), day, Universe.influenceRadius(body), distance);
			}

			source.sendSuccess(() -> Component.literal(line), false);
		}

		for (Belt belt : universe.belts()) {
			BodySpec star = universe.body(belt.parent());
			List<OrbitingPlot> clusters = universe.plots().stream().filter(p -> p.name().startsWith(belt.name() + "-")).toList();
			OrbitingPlot nearest = null;
			double nearestDistance = Double.POSITIVE_INFINITY;

			for (OrbitingPlot cluster : clusters) {
				Vector3d where = new Vector3d();
				universe.stateOf(cluster, t, where, null);

				if (here != null && where.distance(you) < nearestDistance) {
					nearestDistance = where.distance(you);
					nearest = cluster;
				}
			}

			String near = nearest == null ? "" : String.format(Locale.ROOT, "; the nearest, %s, is %.0f blocks from you", nearest.name(), nearestDistance);
			String line = String.format(Locale.ROOT, "%s Belt: asteroids round %s, %d clusters of rock in %d %s, %.0f blocks out, a lap every %s%s",
					belt.name(), star.name(), clusters.size(), belt.lanes(), belt.lanes() == 1 ? "lane" : "lanes", belt.radius(),
					duration(2 * Math.PI * Math.sqrt(Math.pow(belt.radius(), 3) / GravityField.mu(star))), near);
			source.sendSuccess(() -> Component.literal(line), false);
		}

		return universe.bodies().size();
	}

	/** A number of game ticks as minutes, or hours once it is more than two. */
	private static String duration(double ticks) {
		double minutes = ticks / 20 / 60;

		if (!Double.isFinite(minutes)) {
			return "never";
		}

		return minutes < 120 ? String.format(Locale.ROOT, "%.1f minutes", minutes) : String.format(Locale.ROOT, "%.1f hours", minutes / 60);
	}

	private static int where(CommandSourceStack source) {
		if (universeLevel(source) == null) {
			return 0;
		}

		Vector3d plot = new Vector3d(source.getPosition().x, source.getPosition().y, source.getPosition().z);
		Frame frame = universe(source).frameAt(plot.x, plot.z);

		if (frame == null) {
			source.sendSuccess(() -> Component.literal("You are in empty space (no body's plot here)."), false);
			return 1;
		}

		if (frame.isPlot()) {
			Vector3d fromMiddle = frame.transform().plotToBody(plot, new Vector3d());
			String message = String.format(Locale.ROOT, "%s, a cluster of rock in the asteroid belt round %s: weightless. Position %.1f %.1f %.1f from its middle, %.0f blocks out (its reach ends at %d).",
					frame.plot().name(), frame.body().name(), fromMiddle.x, fromMiddle.y, fromMiddle.z, fromMiddle.length(), frame.plot().reach());
			source.sendSuccess(() -> Component.literal(message), false);
			return 1;
		}

		BodySpec body = frame.body();
		Vector3d inBody = frame.transform().plotToBody(plot, new Vector3d());
		double distance = inBody.length();
		String physics = String.format(Locale.ROOT, " %.0f blocks from the center (ceiling at %.0f); physics %.0f%% orbital.",
				distance, body.ceilingRadius(), 100 * GravityField.blend(body, inBody.x, inBody.y, inBody.z));

		if (frame.isSpace()) {
			String reach = body.isStar() ? "" : String.format(Locale.ROOT, " %s's reach ends %.0f blocks out.", body.name(), Universe.influenceRadius(body));
			String message = String.format(Locale.ROOT, "%s, in space. Position %.1f %.1f %.1f,%s A circular orbit here needs %.1f blocks a second.%s",
					body.name(), inBody.x, inBody.y, inBody.z, physics, GravityField.circularSpeed(body, distance) * 20, reach);
			source.sendSuccess(() -> Component.literal(message), false);
			return 1;
		}

		CubeFace face = frame.face();
		CubeFace owner = CubeFace.owner(inBody.x, inBody.y, inBody.z);
		String message = String.format(Locale.ROOT,
				"%s, %s face (%s). Planet position %.1f %.1f %.1f, altitude %.1f,%s%s",
				body.name(), face.friendlyName(), face.axisLabel(), inBody.x, inBody.y, inBody.z, GravityField.altitude(body, inBody.x, inBody.y, inBody.z), physics,
				owner == face ? "" : " You are past this face's edge: this spot belongs to the " + owner.friendlyName() + " face.");
		source.sendSuccess(() -> Component.literal(message), false);
		return 1;
	}
}
