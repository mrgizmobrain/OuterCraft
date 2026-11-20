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
	private record Key(long seed, double scale) {
	}

	private static final Map<Key, Universe> CACHE = new ConcurrentHashMap<>();

	/** The universe this game is playing in: set by the server when the world loads, and on clients when told. */
	private static volatile @Nullable Universe current;

	private final long seed;
	private final double scale;
	private final List<BodySpec> bodies;
	private final List<List<BodySpec>> children;

	private Universe(long seed, List<BodySpec> bodies) {
		this.seed = seed;
		this.bodies = List.copyOf(bodies);
		this.scale = bodies.isEmpty() ? 1 : bodies.get(0).scale();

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
		return CACHE.computeIfAbsent(new Key(seed, scale), k -> new Universe(k.seed(), SystemGenerator.generate(k.seed(), k.scale())));
	}

	/** A universe made of bodies someone else worked out (what a client is sent). Its seed is unknown, so 0. */
	public static Universe of(List<BodySpec> bodies) {
		return new Universe(0, bodies);
	}

	/** Makes this the universe that {@link #layout()} returns, and its world size the one {@link PlotLayout} lays out. */
	public static void setCurrent(@Nullable Universe universe) {
		current = universe;
		PlotLayout.use(PlotLayout.Geometry.of(universe == null ? 1 : universe.scale()));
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
		return body == null ? null : new Frame(body, null);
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
