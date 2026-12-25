package dev.outercraft.command;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ColumnPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.debug.Costs;
import dev.outercraft.debug.PerfReport;
import dev.outercraft.environment.Impacts;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.text.Words;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.GalacticCenter;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.EditableStructures;

/**
 * The {@code /oc} command family: tools for getting around and inspecting the universe.
 *
 * <ul>
 *   <li>{@code /oc where} — which body and frame you are in, your position relative to the body, and how orbital the physics is there</li>
 *   <li>{@code /oc system} — every body: what it circles, how far out, how long a lap takes, how far it is from you</li>
 *   <li>{@code /oc tp <body> [face [x z]|space]} — teleport to a face (its middle, or face coordinates as F3 shows them), or to just above the ceiling (operators only)</li>
 *   <li>{@code /oc tp <cluster|station|satellite> [space]} — teleport into a cluster of the asteroid belt, a space station or a satellite, near its edge, or to space just outside it, moving with it (operators only)</li>
 *   <li>{@code /oc orbit <body> [height]} — put yourself in a circular orbit that many blocks above the ceiling (operators only)</li>
 *   <li>{@code /oc time} — the time of day where you are; {@code /oc time skip <ticks>} and {@code /oc time until <sunrise|noon|sunset|midnight>} move the whole solar system forward (operators only)</li>
 *   <li>{@code /oc eclipse} — the next eclipse seen from where you are; {@code /oc eclipse until <start|peak>} moves the solar system forward to it (operators only)</li>
 *   <li>{@code /oc stars} — the stars nearest you, and which of them can be gone to</li>
 *   <li>{@code /oc go <star|home> [outside]} — to another star's system, or to just outside it (operators only)</li>
 *   <li>{@code /oc galaxy} — which galaxy you are in ({@link GalaxyCommands})</li>
 *   <li>{@code /oc blackhole [distance|space [distance]]} — to the black hole at the galaxy's center, in the Nether or out between the stars (operators only)</li>
 *   <li>{@code /oc room} — the sealed room you are in: its size, plants and air</li>
 *   <li>{@code /oc terraform [body]} — how far life grown on a world (the one the player is on, if none is named) has taken it toward breathable air, in
 *       numbers; {@code /oc terraform <body> <percent>} sets it (operators only)</li>
 *   <li>{@code /oc impact} — calls a meteor down somewhere round you (away from players and bases); {@code /oc impact at <x> <z>} onto that column (operators only)</li>
 *   <li>{@code /oc structures} — lays out OuterCraft's own structures over the player for editing, each with a structure block
 *       set to save it (operators only; see {@link EditableStructures})</li>
 *   <li>{@code /oc planet traits <body>} and {@code /oc perf [reset]} — diagnostics: a world's traits, and the server's load (operators only)</li>
 * </ul>
 */
public final class OuterCraftCommands {
	/** Default height above the ceiling for {@code /oc orbit}. */
	private static final double DEFAULT_ORBIT_HEIGHT = 32;

	private static final SuggestionProvider<CommandSourceStack> BODY_NAMES = (context, builder) -> {
		Universe system = Here.system(context.getSource());
		return SharedSuggestionProvider.suggest(Stream.concat(system.bodies().stream().map(BodySpec::name), system.plots().stream().map(p -> p.name()))
				.map(name -> name.toLowerCase(Locale.ROOT)), builder);
	};

	/** The stars whose systems can be gone to ({@link Galaxy#reachable}), and home. */
	private static final SuggestionProvider<CommandSourceStack> STAR_NAMES = (context, builder) -> {
		Galaxy galaxy = Galaxy.of(Here.home(context.getSource()));
		return SharedSuggestionProvider.suggest(Stream.concat(Stream.of(TravelCommands.HOME),
				galaxy.names().subList(0, galaxy.reachable()).stream().map(n -> n.toLowerCase(Locale.ROOT))), builder);
	};

	private static final SuggestionProvider<CommandSourceStack> FACE_NAMES = (context, builder) ->
			SharedSuggestionProvider.suggest(Stream.concat(Arrays.stream(CubeFace.ALL).map(CubeFace::friendlyName), Stream.of(TravelCommands.SPACE)), builder);

	private OuterCraftCommands() {
	}

	// --- The tree of commands ------------------------------------------------------------------------

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("oc")
				.then(Commands.literal("where").executes(context -> where(context.getSource())))
				.then(Commands.literal("system").executes(context -> ListCommands.system(context.getSource())))
				.then(Commands.literal("stars").executes(context -> ListCommands.stars(context.getSource())))
				.then(Commands.literal("room").executes(context -> room(context.getSource())))
				.then(Commands.literal("planet")
						.then(Commands.literal("traits")
								.then(Commands.argument("body", StringArgumentType.word()).suggests(BODY_NAMES)
										.executes(OuterCraftCommands::traits))))
				.then(terraformTree())
				.then(timeTree())
				.then(eclipseTree())
				.then(teleportTree())
				.then(orbitTree())
				.then(goTree())
				.then(GalaxyCommands.tree())
				.then(blackHoleTree())
				.then(impactTree())
				.then(perfTree())
				.then(forOperators("structures").executes(context -> structures(context.getSource()))));
	}

	/** A command only operators (and those with cheats on) may use. */
	private static LiteralArgumentBuilder<CommandSourceStack> forOperators(String name) {
		return Commands.literal(name).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> teleportTree() {
		return forOperators("tp")
				.then(Commands.argument("body", StringArgumentType.word()).suggests(BODY_NAMES)
						.executes(context -> TravelCommands.teleport(context, CubeFace.POS_Y.friendlyName(), 0, 0))
						.then(Commands.argument("face", StringArgumentType.word()).suggests(FACE_NAMES)
								.executes(context -> TravelCommands.teleport(context, StringArgumentType.getString(context, "face"), 0, 0))
								.then(Commands.argument("x", IntegerArgumentType.integer())
										.then(Commands.argument("z", IntegerArgumentType.integer())
												.executes(context -> TravelCommands.teleport(context, StringArgumentType.getString(context, "face"),
														IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "z")))))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> orbitTree() {
		return forOperators("orbit")
				.then(Commands.argument("body", StringArgumentType.word()).suggests(BODY_NAMES)
						.executes(context -> TravelCommands.orbit(context, DEFAULT_ORBIT_HEIGHT))
						.then(Commands.argument("height", DoubleArgumentType.doubleArg(2, 50000))
								.executes(context -> TravelCommands.orbit(context, DoubleArgumentType.getDouble(context, "height")))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> goTree() {
		return forOperators("go")
				.then(Commands.argument("star", StringArgumentType.word()).suggests(STAR_NAMES)
						.executes(context -> TravelCommands.go(context.getSource(), StringArgumentType.getString(context, "star")))
						.then(Commands.literal("outside")
								.executes(context -> TravelCommands.outside(context.getSource(), StringArgumentType.getString(context, "star")))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> blackHoleTree() {
		return forOperators("blackhole")
				.executes(context -> TravelCommands.blackHole(context.getSource(), 250))
				.then(Commands.argument("distance", DoubleArgumentType.doubleArg(10, 4000))
						.executes(context -> TravelCommands.blackHole(context.getSource(), DoubleArgumentType.getDouble(context, "distance"))))
				.then(Commands.literal("space")
						.executes(context -> TravelCommands.blackHoleInSpace(context.getSource(), 200_000))
						.then(Commands.argument("distance", DoubleArgumentType.doubleArg(GalacticCenter.HORIZON + 500, 29_000_000))
								.executes(context -> TravelCommands.blackHoleInSpace(context.getSource(), DoubleArgumentType.getDouble(context, "distance")))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> timeTree() {
		return Commands.literal("time")
				.executes(context -> TimeCommands.time(context.getSource()))
				.then(forOperators("skip")
						.then(Commands.argument("ticks", IntegerArgumentType.integer(1))
								.executes(context -> TimeCommands.skip(context.getSource(), IntegerArgumentType.getInteger(context, "ticks")))))
				.then(forOperators("until")
						.then(Commands.argument("moment", StringArgumentType.word())
								.suggests((context, builder) -> SharedSuggestionProvider.suggest(TimeCommands.MOMENTS.keySet(), builder))
								.executes(context -> TimeCommands.until(context.getSource(), StringArgumentType.getString(context, "moment")))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> eclipseTree() {
		return Commands.literal("eclipse")
				.executes(context -> TimeCommands.eclipse(context.getSource(), null))
				.then(forOperators("until")
						.then(Commands.literal("start").executes(context -> TimeCommands.eclipse(context.getSource(), TimeCommands.EclipseMoment.START)))
						.then(Commands.literal("peak").executes(context -> TimeCommands.eclipse(context.getSource(), TimeCommands.EclipseMoment.PEAK))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> impactTree() {
		return forOperators("impact")
				.executes(context -> impact(context.getSource(), null))
				.then(Commands.literal("at")
						.then(Commands.argument("column", ColumnPosArgument.columnPos())
								.executes(context -> impact(context.getSource(), ColumnPosArgument.getColumnPos(context, "column")))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> terraformTree() {
		return Commands.literal("terraform")
				.executes(context -> terraformHere(context.getSource()))
				.then(Commands.argument("body", StringArgumentType.word()).suggests(BODY_NAMES)
						.executes(context -> terraform(context, -1))
						.then(Commands.argument("percent", DoubleArgumentType.doubleArg(0, 100))
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.executes(context -> terraform(context, DoubleArgumentType.getDouble(context, "percent")))));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> perfTree() {
		return forOperators("perf")
				.executes(context -> perf(context.getSource()))
				.then(Commands.literal("reset").executes(context -> {
					Costs.reset();
					context.getSource().sendSuccess(() -> Words.command("perf.reset"), false);
					return 1;
				}));
	}

	// --- Where one is --------------------------------------------------------------------------------

	/** Which body and frame the source is in, where in it, and how orbital the physics is there. */
	private static int where(CommandSourceStack source) {
		if (Here.level(source) == null) {
			return 0;
		}

		Vector3d plot = new Vector3d(source.getPosition().x, source.getPosition().y, source.getPosition().z);
		Universe system = Here.system(source);
		Frame frame = system.frameAt(plot.x, plot.y, plot.z);

		if (frame == null) {
			Component place = Interstellar.isIn(plot.x, plot.y, plot.z) ? betweenTheStars(Interstellar.of(Here.home(source)), plot) : Words.command("where.nowhere");
			source.sendSuccess(() -> place, false);
			return 1;
		}

		if (!system.isHome()) {
			source.sendSuccess(() -> Words.command("where.other_system", system.star().name()).withStyle(ChatFormatting.GRAY), false);
		}

		Component place = frame.isPlot() ? inCluster(frame, plot) : inBody(frame, plot);
		source.sendSuccess(() -> place, false);
		return 1;
	}

	private static Component betweenTheStars(Interstellar map, Vector3d plot) {
		Vector3d at = map.galaxyAt(plot.x, plot.y, plot.z, new Vector3d());
		int near = map.nearest(plot.x, plot.y, plot.z);
		return Words.sentences(Words.command("where.between_stars", Words.blocks(Math.hypot(at.x, at.z)), Words.blocks(Math.hypot(map.galaxy().home().x(), map.galaxy().home().z()))),
				near < 0 ? null : Words.command("where.nearest_star", map.galaxy().name(near), Words.star(map.galaxy().systems().get(near).kind()),
						Words.blocks(map.place(near, new Vector3d()).distance(plot) - map.edge())));
	}

	private static Component inCluster(Frame frame, Vector3d plot) {
		Vector3d at = frame.transform().plotToBody(plot, new Vector3d());
		return Words.command("where.cluster", frame.plot().name(), frame.body().name(), position(at), Words.number("%.0f", at.length()), frame.plot().reach());
	}

	private static Component inBody(Frame frame, Vector3d plot) {
		BodySpec body = frame.body();
		Vector3d at = frame.transform().plotToBody(plot, new Vector3d());
		Component physics = Words.command("where.physics", Words.number("%.0f", at.length()), Words.number("%.0f", body.ceilingRadius()),
				Words.number("%.0f", 100 * GravityField.blend(body, at.x, at.y, at.z)));

		if (frame.isSpace()) {
			return Words.sentences(Words.command("where.space", body.name(), position(at)), physics,
					Words.command("where.circular", Words.number("%.1f", GravityField.circularSpeed(body, at.length()) * 20)),
					body.isStar() ? null : Words.command("where.reach", body.name(), Words.number("%.0f", Universe.influenceRadius(body))));
		}

		CubeFace face = frame.face(), owner = CubeFace.owner(at.x, at.y, at.z);
		return Words.sentences(Words.command("where.face", body.name(), Words.face(face), face.axisLabel(), position(at),
				Words.number("%.1f", GravityField.altitude(body, at.x, at.y, at.z))), physics,
				owner == face ? null : Words.command("where.past_edge", Words.face(owner)));
	}

	private static String position(Vector3d at) {
		return Words.number("%.1f %.1f %.1f", at.x, at.y, at.z);
	}

	/** Says what sealed room the player is in, if any (see {@link SealedRooms}): its size, plants and air. */
	private static int room(CommandSourceStack source) {
		ServerLevel level = Here.level(source);
		Entity entity = source.getEntity();

		if (level == null || entity == null) {
			return 0;
		}

		source.sendSuccess(() -> SealedRooms.describe(SealedRooms.roomAt(level, BlockPos.containing(entity.getEyePosition()))), false);
		return 1;
	}

	/** {@code /oc planet traits <body>}: a world's traits, one to a line (for testing the generator). */
	private static int traits(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		BodySpec body = Here.body(context);

		if (body == null) {
			return 0;
		}

		if (body.isStar()) {
			source.sendFailure(Words.command("traits.star", body.name()));
			return 0;
		}

		PlanetTraits world = Here.system(source).traits(body);
		source.sendSuccess(() -> Component.literal(body.name() + ":").withStyle(ChatFormatting.AQUA), false);

		for (String line : PlanetDescription.lines(world)) {
			source.sendSuccess(() -> Component.literal("  " + line), false);
		}

		return 1;
	}

	// --- Terraforming --------------------------------------------------------------------------------

	/** Says how far the world the source is on (or over) has been terraformed. */
	private static int terraformHere(CommandSourceStack source) {
		Frame here = Here.level(source) == null ? null : Here.system(source).frameAt(source.getPosition().x, source.getPosition().y, source.getPosition().z);

		if (here == null || here.isPlot()) {
			source.sendFailure(Words.command("terraform.nowhere"));
			return 0;
		}

		return terraform(source, here.body(), -1);
	}

	/** Says how far a world has been terraformed, after setting it to {@code percent} if that is not negative. */
	private static int terraform(CommandContext<CommandSourceStack> context, double percent) {
		BodySpec body = Here.level(context.getSource()) == null ? null : Here.body(context);
		return body == null ? 0 : terraform(context.getSource(), body, percent);
	}

	private static int terraform(CommandSourceStack source, BodySpec body, double percent) {
		PlanetTraits world = Here.system(source).traits(body);

		if (!Terraforming.terraformable(world)) {
			source.sendFailure(Words.command(world == null ? "terraform.star" : world.giant() ? "terraform.giant" : "terraform.breathable", body.name()));
			return 0;
		}

		if (percent >= 0) {
			Terraforming.set(source.getServer(), body, percent / 100);
		}

		source.sendSuccess(() -> terraformed(body, world), percent >= 0);
		return 1;
	}

	/** How far life grown on a world has taken it toward breathable air, what its air is now, and what comes next. */
	private static Component terraformed(BodySpec body, PlanetTraits world) {
		double progress = Terraforming.progress(body), need = Terraforming.treesNeeded(body);
		MutableComponent text = Words.command("terraform", body.name(), Words.number("%.1f", Math.floor(1000 * progress) / 10),
				Words.number("%.1f", Terraforming.grown(body)), Words.number("%.1f", need)).append("\n").append(Words.aboutAir(LocalAir.air(body)));

		if (progress >= 1) {
			return text;
		}

		boolean thin = world.air() != PlanetType.Air.THIN && progress < Terraforming.THIN_AT;
		boolean rain = !thin && progress < Terraforming.WET_AT && !Terraforming.wet(world, progress);
		double next = thin ? Terraforming.THIN_AT : rain ? Terraforming.WET_AT : 1;
		return text.append("\n").append(Words.command("terraform.next." + (thin ? "thin" : rain ? "rain" : "breathable"),
				Math.round(100 * next), Words.number("%.1f", (next - progress) * need)));
	}

	// --- For testing ---------------------------------------------------------------------------------

	/**
	 * Calls a meteor down: somewhere round the player, where a natural one could come down (away from
	 * players and, while the game rule says so, bases), or onto a given column.
	 */
	private static int impact(CommandSourceStack source, @Nullable ColumnPos column) {
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		ServerPlayer player = source.getPlayer();

		if (column == null && player == null) {
			source.sendFailure(Words.command("impact.no_place"));
			return 0;
		}

		BlockPos site = column == null ? Impacts.pickSite(level, player, level.getRandom()) : Impacts.ground(level, column.x(), column.z());

		if (site == null) {
			source.sendFailure(Words.command(column == null ? "impact.nowhere" : "impact.no_ground"));
			return 0;
		}

		if (!Impacts.start(level, site, level.getRandom())) {
			source.sendFailure(Words.command("impact.no_face"));
			return 0;
		}

		long distance = Math.round(source.getPosition().distanceTo(Vec3.atCenterOf(site)));
		source.sendSuccess(() -> Words.command("impact.success", distance, site.getX(), site.getY(), site.getZ()), true);
		return 1;
	}

	/** Lays out OuterCraft's own structures for editing, 30 blocks over the source, along +x. */
	private static int structures(CommandSourceStack source) {
		BlockPos start = BlockPos.containing(source.getPosition()).above(30);
		List<Component> lines = EditableStructures.layOut(source.getLevel(), start);
		source.sendSuccess(() -> Words.command("structures"), true);
		lines.forEach(line -> source.sendSuccess(() -> line, false));
		return lines.size();
	}

	/** The server's load ({@link PerfReport}), also written to the log. */
	private static int perf(CommandSourceStack source) {
		String text = PerfReport.of(source.getServer());
		OuterCraft.LOGGER.info("{}", text);
		source.sendSuccess(() -> Component.literal(text), false);
		return 1;
	}
}
