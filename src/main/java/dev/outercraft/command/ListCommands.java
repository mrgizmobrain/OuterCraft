package dev.outercraft.command;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.physics.GravityField;
import dev.outercraft.text.Words;
import dev.outercraft.universe.Belt;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetClimate;

/** {@code /oc system} and {@code /oc stars}: what is in the star system one is in, and the stars nearest it. */
final class ListCommands {
	/** How many stars {@code /oc stars} lists. */
	private static final int STARS = 12;
	private static final String INDENT = "   ";

	private ListCommands() {
	}

	// --- The system ----------------------------------------------------------------------------------

	/**
	 * The system, a block per body: its name (hover over it for the details), then a line of short
	 * facts. Planets come in order out from the star, each with its moons under it, and the belts last.
	 * Chat's letters are not all the same width, so the facts are a list rather than columns.
	 */
	static int system(CommandSourceStack source) {
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		Universe universe = Here.system(source);
		double t = UniverseClock.time(level);
		Vec3 at = source.getPosition();
		Frame here = universe.frameAt(at.x, at.y, at.z);
		Vector3d you = null;

		if (here != null) {
			Vector3d p = here.plotToSpace(new Vector3d(at.x, at.y, at.z), t, new Vector3d());
			you = new Vector3d();
			universe.stateOf(here.body(), t, you, null);
			you.add(p);
		}

		source.sendSuccess(() -> Words.command("system.header", new BigDecimal(universe.scale()).stripTrailingZeros().toPlainString(),
				Words.number("%.1f", WorldScale.speed(universe.scale()))).withStyle(ChatFormatting.GRAY), false);
		tellBody(source, universe, universe.star(), here, you, t);
		Comparator<BodySpec> outward = Comparator.comparingDouble(b -> b.orbit().semiMajorAxis());
		// Twin planets go round the star as one, so stand together, the first first.
		Comparator<BodySpec> byYear = Comparator.<BodySpec, BodySpec>comparing(universe::aroundStar, outward).thenComparing(BodySpec::isSecondTwin);

		for (BodySpec planet : universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).sorted(byYear).toList()) {
			if (!planet.isSecondTwin()) {
				source.sendSuccess(Component::empty, false);
			}

			tellBody(source, universe, planet, here, you, t);

			for (BodySpec moon : universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.MOON && planet.equals(universe.parent(b))).sorted(outward).toList()) {
				tellBody(source, universe, moon, here, you, t);
			}
		}

		for (Belt belt : universe.belts()) {
			source.sendSuccess(Component::empty, false);
			tellBelt(source, universe, belt, here, you, t);
		}

		return universe.bodies().size();
	}

	/**
	 * One body's lines: its name (with the details on hover), then two short lines of facts: what it is
	 * (kind, size, gravity, day), and where (how far out, its year or month, how far from you); for one of
	 * twin planets a third, about the pair. Short enough not to wrap in chat at its usual width.
	 */
	private static void tellBody(CommandSourceStack source, Universe universe, BodySpec body, @Nullable Frame here, @Nullable Vector3d you, double t) {
		boolean yours = here != null && !here.isPlot() && here.body().equals(body), moon = body.kind() == BodySpec.Kind.MOON;
		int indent = moon ? 1 : 0;
		List<Component> facts = new ArrayList<>(), place = new ArrayList<>(), pair = new ArrayList<>();
		Component across = Words.command("system.across", Words.number("%,d", 2 * body.halfWidth())), details;

		if (body.isStar()) {
			facts.add(Words.command("system.star"));
			facts.add(across);
			facts.add(Words.command("system.turns", Words.briefTime(body.spin().period())));
			details = aboutStar(body);
		} else {
			// What goes round the star: a planet, or of twins the pair, on its first's orbit.
			BodySpec round = moon ? body : universe.aroundStar(body), parent = universe.parent(round), twin = universe.twin(body);
			double year = round.orbit().period(GravityField.mu(parent)), day = SolarTime.dayLength(universe, body), terraformed = Terraforming.progress(body);
			facts.add(Words.command("system.type", Words.world(universe.type(body)), Words.air(LocalAir.air(body))));

			if (terraformed > 0) {
				facts.add(Words.command("system.terraformed", percent(terraformed)));
			}

			facts.add(Words.command("system.gravity", Words.number("%.2f", BodyGravity.factor(body))));
			facts.add(moon || !Double.isFinite(day) ? Words.command("system.faces", parent.name()) : Words.command("system.day", Words.briefTime(day)));
			place.add(across);
			place.add(Words.command("system.out", Words.blocks(round.orbit().semiMajorAxis())));
			place.add(Words.command(moon ? "system.month" : "system.year", Words.briefTime(year)));

			if (twin != null) {
				pair.add(Words.command("system.twin", twin.name()));
				pair.add(Words.command("system.apart", Words.blocks((body.isSecondTwin() ? body : twin).orbit().semiMajorAxis())));
				pair.add(Words.command("system.face_to_face"));
			}

			details = aboutWorld(universe, body, t);
		}

		if (you != null) {
			Vector3d where = new Vector3d();
			universe.stateOf(body, t, where, null);
			place.add(Words.command("system.from_you", Words.blocks(where.distance(you))));
		}

		ChatFormatting color = body.isStar() ? ChatFormatting.GOLD : moon ? ChatFormatting.GRAY : ChatFormatting.AQUA;
		source.sendSuccess(() -> nameLine(Component.literal(body.name()), color, details, yours, indent, mayTeleport(source) ? "/oc tp " + body.name() : null), false);

		for (List<Component> line : List.of(facts, place, pair)) {
			if (!line.isEmpty()) {
				source.sendSuccess(() -> factsLine(line, indent), false);
			}
		}
	}

	/** One belt's lines: its name (with the details on hover), its clusters, where it is, and the cluster nearest you. */
	private static void tellBelt(CommandSourceStack source, Universe universe, Belt belt, @Nullable Frame here, @Nullable Vector3d you, double t) {
		BodySpec around = universe.body(belt.parent());
		List<OrbitingPlot> clusters = universe.plots().stream().filter(p -> p.name().startsWith(belt.name() + "-")).toList();
		OrbitingPlot nearest = null;
		double nearestDistance = Double.POSITIVE_INFINITY;

		for (OrbitingPlot cluster : you == null ? List.<OrbitingPlot>of() : clusters) {
			Vector3d where = new Vector3d();
			universe.stateOf(cluster, t, where, null);

			if (where.distance(you) < nearestDistance) {
				nearestDistance = where.distance(you);
				nearest = cluster;
			}
		}

		boolean inIt = here != null && here.isPlot() && clusters.contains(here.plot());
		double lap = 2 * Math.PI * Math.sqrt(Math.pow(belt.radius(), 3) / GravityField.mu(around));
		Component details = Words.command("system.belt.about", around.name(), Words.blocks(belt.radius()), Words.time(lap));
		String toNearest = nearest == null || !mayTeleport(source) ? null : "/oc tp " + nearest.name();
		source.sendSuccess(() -> nameLine(Words.command("system.belt.name", belt.name()), ChatFormatting.YELLOW, details, inIt, 0, toNearest), false);
		source.sendSuccess(() -> factsLine(List.of(Words.command("system.belt"),
				belt.lanes() == 1 ? Words.command("system.belt.one_lane", clusters.size()) : Words.command("system.belt.lanes", clusters.size(), belt.lanes())), 0), false);
		source.sendSuccess(() -> factsLine(List.of(Words.command("system.out", Words.blocks(belt.radius())), Words.command("system.lap", Words.briefTime(lap))), 0), false);

		if (nearest != null) {
			Component closest = Words.command("system.belt.nearest", nearest.name(), Words.blocks(nearestDistance));
			source.sendSuccess(() -> factsLine(List.of(closest), 0), false);
		}
	}

	// --- What shows on hovering over a name ----------------------------------------------------------

	private static Component aboutStar(BodySpec star) {
		return lines(Words.command("system.about.star", star.name(), Words.number("%,d", 2 * star.halfWidth()), Words.time(star.spin().period())),
				Words.command("system.about.star.heat", Words.blocks(star.scorchRadius()), Words.blocks(star.burnRadius())));
	}

	private static Component aboutWorld(Universe universe, BodySpec body, double t) {
		boolean moon = body.kind() == BodySpec.Kind.MOON;
		BodySpec round = moon ? body : universe.aroundStar(body), parent = universe.parent(round), twin = universe.twin(body);
		PlanetTraits world = universe.traits(body);
		double day = SolarTime.dayLength(universe, body), terraformed = Terraforming.progress(body), gravity = BodyGravity.factor(body);
		List<Component> about = new ArrayList<>();
		about.add(Words.command("system.about.world", body.name(), toldByTraits(universe, body) ? PlanetDescription.phrase(world) : Words.world(world.type()),
				parent.name(), Words.number("%,d", 2 * body.halfWidth())));
		about.add(Words.sentences(Words.aboutAir(LocalAir.air(body)), whatIsThere(universe, body, world, terraformed)));
		about.add(Words.command("system.about.gravity", Words.number("%.2f", gravity)));

		if (terraformed > 0) {
			about.add(Words.command("system.about.terraformed", percent(terraformed)));
		}

		if (twin != null) {
			BodySpec second = body.isSecondTwin() ? body : twin;
			about.add(Words.command("system.about.twin", twin.name(), Words.blocks(second.orbit().semiMajorAxis()),
					Words.time(second.orbit().period(universe.orbitMu(second)))));
			about.add(Words.command("system.about.twin.pull", twin.name(),
					Words.number("%.2f", gravity - BodyGravity.lift(universe, body, new Vector3d(0, body.halfWidth(), 0), CubeFace.POS_Y, t)),
					Words.number("%.2f", gravity - BodyGravity.lift(universe, body, new Vector3d(0, -body.halfWidth(), 0), CubeFace.NEG_Y, t))));
		}

		about.add(Words.command(twin == null ? "system.about.orbit" : "system.about.orbit.twins", Words.blocks(round.orbit().semiMajorAxis()), parent.name(),
				Words.blocks(round.orbit().periapsis()), Words.blocks(round.orbit().apoapsis()), Words.time(round.orbit().period(GravityField.mu(parent)))));
		about.add(moon ? Words.command("system.about.day.moon", parent.name()) : Double.isFinite(day) ? Words.command("system.about.day", Words.time(day))
				: Words.command("system.about.day.endless", parent.name()));
		about.add(Words.command("system.about.reach", Words.blocks(Universe.influenceRadius(body)), Words.blocks(body.ceilingRadius()),
				Words.number("%.1f", GravityField.lowOrbitSpeed(body) * 20)));
		return lines(about.toArray(Component[]::new));
	}

	/** What is on a world: from its traits for one the generator made, else what worlds of its type are like; null for one with nothing to tell. */
	private static @Nullable Component whatIsThere(Universe universe, BodySpec body, PlanetTraits world, double terraformed) {
		if (toldByTraits(universe, body)) {
			return PlanetDescription.sentences(world);
		}

		if (world.livesBelow()) {
			return Words.command("system.about.frozen");
		}

		return switch (world.type()) {
			case GAS_GIANT -> Words.command("system.about.gas_giant");
			case HOTHOUSE -> Words.command("system.about.hothouse");
			case ICY_MOON -> Words.command("system.about.icy_moon");
			case VOLCANIC_MOON -> Words.command("system.about.volcanic_moon");
			case SCORCHED -> Words.command("system.about.scorched");
			case OCEAN -> Words.command("system.about.ocean");
			// A desert's weather, until life grown there makes enough air for rain.
			case DESERT -> Words.command(PlanetClimate.of(universe, body).baseTemperature() < 0 ? "system.about.desert.cold" : "system.about.desert.hot",
					Words.command(Terraforming.wet(world, terraformed) ? "system.about.desert.rain" : "system.about.desert.dust"));
			default -> world.lifeless() ? Words.command("system.about.lifeless") : null;
		};
	}

	/** Whether a body is told by its traits ({@link PlanetDescription}): a planet the generator made, not a giant or Cradle. */
	static boolean toldByTraits(Universe universe, BodySpec body) {
		return universe.rules() >= SystemGenerator.RULES_TRAITS && body.kind() == BodySpec.Kind.PLANET && !body.isCradle() && !universe.traits(body).giant();
	}

	// --- The lines' looks ----------------------------------------------------------------------------

	/**
	 * A name in {@code /oc system}'s list, its details on hover, and a marker if you are there; with {@code teleport} (for
	 * those who may use {@code /oc tp}: asked for on 2026-12-21), clicked it runs that command, taking them there.
	 */
	private static Component nameLine(Component name, ChatFormatting color, Component details, boolean youAreHere, int indent, @Nullable String teleport) {
		Component hover = teleport == null ? details : lines(details, Words.command("system.click").withStyle(ChatFormatting.GREEN));
		MutableComponent line = Component.literal(INDENT.repeat(indent)).append(name.copy().withStyle(style -> {
			style = style.withColor(color).withBold(true).withHoverEvent(new HoverEvent.ShowText(hover));
			return teleport == null ? style : style.withClickEvent(new ClickEvent.RunCommand(teleport));
		}));

		if (youAreHere) {
			line.append(Component.literal("  ").append(Words.command("system.here")).withStyle(ChatFormatting.GREEN));
		}

		return line;
	}

	/** A body's short facts, indented under its name and set apart by dots. */
	private static Component factsLine(List<Component> facts, int indent) {
		MutableComponent line = Component.literal(INDENT.repeat(indent + 1));

		for (int i = 0; i < facts.size(); i++) {
			if (i > 0) {
				line.append(Component.literal("  ·  ").withStyle(ChatFormatting.DARK_GRAY));
			}

			line.append(facts.get(i).copy().withStyle(ChatFormatting.WHITE));
		}

		return line;
	}

	/** One under another. */
	private static Component lines(Component... lines) {
		MutableComponent all = Component.empty();

		for (int i = 0; i < lines.length; i++) {
			all.append(i > 0 ? Component.literal("\n") : Component.empty()).append(lines[i]);
		}

		return all;
	}

	private static int percent(double share) {
		return (int) Math.floor(100 * share);
	}

	/** Whether the source may teleport by {@code /oc tp} (cheats on, or an operator). */
	private static boolean mayTeleport(CommandSourceStack source) {
		return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(source);
	}

	// --- The stars -----------------------------------------------------------------------------------

	/** Lists the stars nearest the system the player is in, and home's if it isn't one of them: their kind, how far, and whether they can be gone to. */
	static int stars(CommandSourceStack source) {
		if (Here.level(source) == null) {
			return 0;
		}

		Universe here = Here.system(source), home = Here.home(source);
		Galaxy galaxy = Galaxy.of(home);
		Interstellar map = Interstellar.of(home);
		Vec3 position = source.getPosition();
		boolean between = Interstellar.isIn(position.x, position.y, position.z) && map.within(position.x, position.y, position.z) < 0;
		Vector3d at = Here.inGalaxy(source);
		int own = between ? -1 : here.starSystem().index();
		List<Galaxy.StarSystem> nearest = new ArrayList<>(galaxy.systems().stream().filter(s -> s.index() != own)
				.sorted(Comparator.comparingDouble(s -> s.position(new Vector3d()).distance(at))).limit(STARS).toList());

		// (The way home, wherever one is.)
		if (own != 0 && nearest.stream().noneMatch(s -> s.index() == 0)) {
			nearest.add(galaxy.home());
		}

		String all = Words.number("%,d", galaxy.systems().size());
		source.sendSuccess(() -> (between ? Words.command("stars.nearest_you", all) : Words.command("stars.nearest", here.star().name(), all))
				.withStyle(ChatFormatting.GRAY), false);

		for (Galaxy.StarSystem star : nearest) {
			Universe system = map.reachable(star.index()) ? home.systemFor(star.index()) : null;
			double parsecs = star.position(new Vector3d()).distance(at);
			String name = galaxy.name(star.index()), lightYears = Words.number("%.1f", Galaxy.LIGHT_YEARS_PER_PARSEC * parsecs);

			if (system == null) {
				source.sendSuccess(() -> Words.command("stars.only_in_the_sky", name, Words.star(star.kind()), lightYears).withStyle(ChatFormatting.DARK_GRAY), false);
				continue;
			}

			long planets = system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).count();
			boolean twins = system.bodies().stream().anyMatch(BodySpec::isTwin);
			String away = Words.blocks(Math.max(0, parsecs * map.blocksPerParsec() - map.edge()));
			source.sendSuccess(() -> Words.command(twins ? "stars.star.twins" : "stars.star", name, Words.star(star.kind()), lightYears, planets, away), false);
		}

		return nearest.size();
	}

	/** How far apart two systems are, in light-years. */
	static double lightYears(Galaxy.StarSystem a, Galaxy.StarSystem b) {
		return Galaxy.LIGHT_YEARS_PER_PARSEC * a.position(new Vector3d()).distance(b.position(new Vector3d()));
	}
}
