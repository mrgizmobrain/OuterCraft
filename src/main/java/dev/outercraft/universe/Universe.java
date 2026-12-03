package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.physics.GravityField;

/**
 * Every celestial body in a world, and where each one is at any moment.
 *
 * <p>The bodies come from the world seed ({@link SystemGenerator}). The server builds them from the
 * seed; clients are sent the result (never the seed) and use that.
 *
 * <p>Bodies turn ({@link Spin}), but the space round each of them does not: every body's space has
 * the same fixed axes. A body's position is therefore all that differs between its space and its
 * parent's, which keeps moving from one body's region to another a matter of adding a position and a
 * velocity. Only going down to a body's ground, which turns with it, needs its turn as well.
 */
public final class Universe {
	private record Key(long seed, double scale, double orbits, int rules) {
	}

	private static final Map<Key, Universe> CACHE = new ConcurrentHashMap<>();

	/** The universe this game is playing in: set by the server when the world loads, and on clients when told. */
	private static volatile @Nullable Universe current;

	private final long seed;
	private final double scale;
	private final List<BodySpec> bodies;
	private final List<List<BodySpec>> children;
	private final List<Belt> belts;
	private final List<OrbitingPlot> plots;
	private final List<List<OrbitingPlot>> plotsAround;
	/** Each body's type, by index (null for the star). */
	private final List<@Nullable PlanetType> types;

	private Universe(long seed, List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots) {
		this.seed = seed;
		this.bodies = List.copyOf(bodies);
		this.belts = List.copyOf(belts);
		this.plots = List.copyOf(plots);
		this.scale = bodies.isEmpty() ? 1 : bodies.get(0).scale();
		List<List<OrbitingPlot>> around = new ArrayList<>();

		for (int i = 0; i < bodies.size(); i++) {
			around.add(new ArrayList<>());
		}

		for (int i = 0; i < plots.size(); i++) {
			OrbitingPlot plot = plots.get(i);

			if (plot.index() != i || plot.parent() >= bodies.size()) {
				throw new IllegalArgumentException("Orbiting plot " + plot.name() + " is listed at the wrong index or goes round no body");
			}

			around.get(plot.parent()).add(plot);
		}

		this.plotsAround = around.stream().map(List::copyOf).toList();

		if (bodies.stream().anyMatch(b -> b.scale() != scale)) {
			throw new IllegalArgumentException("Every body in a universe must be of the same world size");
		}

		List<List<BodySpec>> kids = new ArrayList<>();

		for (int i = 0; i < bodies.size(); i++) {
			kids.add(new ArrayList<>());
		}

		for (BodySpec body : bodies) {
			if (body.index() != bodies.indexOf(body)) {
				throw new IllegalArgumentException("Body " + body.name() + " is listed at the wrong index");
			}

			if (body.orbit() != null && body.orbit().parent() < bodies.size()) {
				kids.get(body.orbit().parent()).add(body);
			}
		}

		this.children = kids.stream().map(List::copyOf).toList();
		List<@Nullable PlanetType> kinds = new ArrayList<>();

		for (BodySpec body : this.bodies) {
			kinds.add(PlanetType.of(body, body.kind() == BodySpec.Kind.MOON ? parent(body) : null));
		}

		this.types = java.util.Collections.unmodifiableList(kinds);
	}

	/** What kind of world a body of this universe is; null for the star. */
	public @Nullable PlanetType type(BodySpec body) {
		if (holds(body)) {
			return types.get(body.index());
		}

		// A body from another universe (a tool's or a test's): typed in the one it is from, if that is known,
		// as a moon's type needs its planet.
		for (Universe other : CACHE.values()) {
			if (other != this && other.holds(body)) {
				return other.types.get(body.index());
			}
		}

		return PlanetType.of(body, null);
	}

	/** Whether this very body is one of this universe's. */
	private boolean holds(BodySpec body) {
		BodySpec same = body.index() < types.size() ? bodies.get(body.index()) : null;
		return same != null && (same == body || same.equals(body));
	}

	/**
	 * The universe for a world seed. Cheap to call repeatedly and safe from any thread: the result is
	 * immutable and cached.
	 */
	public static Universe forSeed(long seed) {
		return forSeed(seed, 1);
	}

	/** The universe for a world seed and world size (see {@link WorldScale}). Cached like {@link #forSeed(long)}. */
	public static Universe forSeed(long seed, double scale) {
		return forSeed(seed, scale, WorldScale.ORBITS_DEFAULT);
	}

	/** The universe for a world seed, world size and orbit size (see {@link WorldScale#ORBITS_DEFAULT}). Cached like {@link #forSeed(long)}. */
	public static Universe forSeed(long seed, double scale, double orbits) {
		return forSeed(seed, scale, orbits, SystemGenerator.RULES_ORIGINAL);
	}

	/**
	 * {@link #forSeed(long, double, double)} by a given set of generation rules (a world's own: {@link SystemGenerator#RULES_CURRENT}).
	 * Without them (tests and tools), the original rules.
	 */
	public static Universe forSeed(long seed, double scale, double orbits, int rules) {
		return CACHE.computeIfAbsent(new Key(seed, scale, orbits, rules), k -> {
			SystemGenerator.Generated system = SystemGenerator.system(k.seed(), k.scale(), k.orbits(), k.rules());
			return new Universe(k.seed(), system.bodies(), system.belts(), system.plots());
		});
	}

	/** A universe made of bodies someone else worked out, with nothing else in orbit. Its seed is unknown, so 0. */
	public static Universe of(List<BodySpec> bodies) {
		return new Universe(0, bodies, List.of(), List.of());
	}

	/** A universe someone else worked out (what a client is sent). Its seed is unknown, so 0. */
	public static Universe of(List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots) {
		return new Universe(0, bodies, belts, plots);
	}

	/** Makes this the universe that {@link #layout()} returns, and its world size the one {@link PlotLayout} lays out. */
	public static void setCurrent(@Nullable Universe universe) {
		current = universe;
		PlotLayout.use(universe == null ? PlotLayout.Geometry.of(1) : PlotLayout.Geometry.of(universe.scale(), universe.orbits()));
	}

	/**
	 * The universe being played in, for code that has no world seed to hand (clients, mixins,
	 * geometry). Before anything has been set, the seed-0 universe: its first three bodies (home
	 * planet, moon and star) are the same in every world, which is enough for tests and tools.
	 */
	public static Universe layout() {
		Universe u = current;
		return u != null ? u : forSeed(0);
	}

	public long seed() {
		return seed;
	}

	/** How far apart its bodies are, as a share of the usual (see {@link WorldScale#ORBITS_DEFAULT}). */
	public double orbits() {
		return bodies.isEmpty() ? WorldScale.ORBITS_DEFAULT : bodies.get(0).orbits();
	}

	/** The world's size (see {@link WorldScale}). */
	public double scale() {
		return scale;
	}

	public List<BodySpec> bodies() {
		return bodies;
	}

	/** The body new players start on. */
	public BodySpec home() {
		return bodies.get(SystemGenerator.HOME);
	}

	public BodySpec star() {
		return bodies.get(SystemGenerator.STAR);
	}

	/** The body with this index, or {@code null} if there is none (including for -1). */
	public BodySpec body(int index) {
		return index >= 0 && index < bodies.size() ? bodies.get(index) : null;
	}

	/** The body this one orbits, or null for the star. */
	public @Nullable BodySpec parent(BodySpec body) {
		return body.orbit() == null ? null : body(body.orbit().parent());
	}

	/** The bodies that orbit this one. */
	public List<BodySpec> children(BodySpec body) {
		return body.index() < children.size() && bodies.get(body.index()) == body ? children.get(body.index()) : List.of();
	}

	/** The body whose face plot contains this block column, or {@code null} (empty space, or the star, which has no ground). */
	public BodySpec bodyAt(int blockX, int blockZ) {
		BodySpec body = body(PlotLayout.bodyIndexAt(blockX, blockZ));
		return body != null && body.hasSurface() ? body : null;
	}

	/** The body whose space plot contains this block column, or {@code null}. */
	public BodySpec spaceBodyAt(int blockX, int blockZ) {
		return body(PlotLayout.spaceBodyIndexAt(blockX, blockZ));
	}

	/** The frame (a face map or a body's space) that this block column belongs to, or {@code null}. */
	public Frame frameAt(int blockX, int blockZ) {
		BodySpec body = bodyAt(blockX, blockZ);

		if (body != null) {
			return new Frame(body, PlotLayout.faceAt(blockX));
		}

		body = spaceBodyAt(blockX, blockZ);

		if (body != null) {
			return new Frame(body, null);
		}

		OrbitingPlot plot = plotAt(blockX, blockZ);
		return plot == null ? null : Frame.of(bodies.get(plot.parent()), plot);
	}

	/** The asteroid belts. */
	public List<Belt> belts() {
		return belts;
	}

	/** Everything in orbit with blocks of its own: the belts' clusters. */
	public List<OrbitingPlot> plots() {
		return plots;
	}

	/** The orbiting plot with this index, or null. */
	public @Nullable OrbitingPlot plot(int index) {
		return index >= 0 && index < plots.size() ? plots.get(index) : null;
	}

	/** The orbiting plots that go round a body. */
	public List<OrbitingPlot> plotsAround(BodySpec body) {
		return body.index() < plotsAround.size() && bodies.get(body.index()) == body ? plotsAround.get(body.index()) : List.of();
	}

	/** The orbiting plot whose part of the world contains this block column, or null. */
	public @Nullable OrbitingPlot plotAt(int blockX, int blockZ) {
		return plot(PlotLayout.orbitingIndexAt(blockX, blockZ));
	}

	public Optional<OrbitingPlot> plotByName(String name) {
		return plots.stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst();
	}

	/** Where an orbiting plot's middle is relative to the star, and how fast it moves, at time {@code t}. Either output may be null. */
	public void stateOf(OrbitingPlot plot, double t, @Nullable Vector3d position, @Nullable Vector3d velocity) {
		BodySpec parent = bodies.get(plot.parent());
		stateOf(parent, t, position, velocity);

		if (position != null) {
			position.add(plot.offset(parent, t, new Vector3d()));
		}

		if (velocity != null) {
			velocity.add(plot.velocity(parent, t, new Vector3d()));
		}
	}

	public Frame frameAt(double x, double z) {
		return frameAt((int) Math.floor(x), (int) Math.floor(z));
	}

	public Optional<BodySpec> byName(String name) {
		String wanted = name.toLowerCase(Locale.ROOT);
		return bodies.stream().filter(b -> b.name().toLowerCase(Locale.ROOT).equals(wanted)).findFirst();
	}

	/**
	 * Radius of a body's region of influence: inside it, only this body's gravity is felt and its
	 * space frame is used; outside it, its parent's. Set from the body's own size so that there is
	 * always room to orbit it (six ceilings for a planet, three for a moon), or wider where its moons
	 * need it (see {@link BodySpec#usualInfluence}). Infinite for the star.
	 */
	public static double influenceRadius(BodySpec body) {
		return body.influence();
	}

	/**
	 * Where a body is relative to the star, and how fast it is going, at time {@code t} (game ticks).
	 * Either output may be null.
	 */
	public void stateOf(BodySpec body, double t, @Nullable Vector3d position, @Nullable Vector3d velocity) {
		if (position != null) {
			position.zero();
		}

		if (velocity != null) {
			velocity.zero();
		}

		Vector3d p = new Vector3d(), v = new Vector3d();

		for (BodySpec b = body; b != null && b.orbit() != null; b = parent(b)) {
			BodySpec parent = parent(b);

			if (parent == null) {
				break;
			}

			b.orbit().stateAt(GravityField.mu(parent), t, position == null ? null : p, velocity == null ? null : v);

			if (position != null) {
				position.add(p);
			}

			if (velocity != null) {
				velocity.add(v);
			}
		}
	}

	/** Where {@code body} is relative to {@code from} (and how fast it moves relative to it) at time {@code t}. */
	public void relativeState(BodySpec body, BodySpec from, double t, @Nullable Vector3d position, @Nullable Vector3d velocity) {
		Vector3d p = position == null ? null : new Vector3d(), v = velocity == null ? null : new Vector3d();
		stateOf(body, t, position, velocity);
		stateOf(from, t, p, v);

		if (position != null) {
			position.sub(p);
		}

		if (velocity != null) {
			velocity.sub(v);
		}
	}
}
