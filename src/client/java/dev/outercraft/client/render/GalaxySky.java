package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyPlaces;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;

/**
 * The galaxy in the sky (Phase 7a): every system in the catalog ({@link Galaxy}) as a star, colored by its
 * temperature and as bright as its light reaching the camera makes it, and the unresolved light of all the
 * galaxy's other stars, the Milky Way's band with its glowing core and dark lanes of dust. Worked out in the
 * background into two textures the sky shader reads (see {@code atmosphere.glsl}), in the galaxy's axes:
 *
 * <ul>
 * <li>the stars, in a grid of cells on the six faces of a cube round the camera (a face's cells a block of
 * rows, each cell {@link #SLOTS} pairs of texels of a row): each cell holds up to that many of its brightest stars,
 * each a texel of where in the cell it is, how bright and how hot, and one of how far it is;</li>
 * <li>the Milky Way, by galactic longitude across and the sine of the latitude up (finest along the band).</li>
 * </ul>
 *
 * <p>Near stars shift as you travel ({@link #observer}: in a system as far from its star as the camera is, out between
 * the stars wherever the camera is). Each frame the shader moves each star from where it was worked out by how far the
 * camera has come since ({@link #shift}, Phase 7c.2), by its distance, so they glide smoothly; they are worked out
 * again before any has moved far from its cell, on a background thread of low priority, at most a few times a second;
 * the render thread only uploads what is ready.
 *
 * <p>A star near enough to be drawn as its system (see {@link DistantBodies}) is faded out of the sky as it is drawn
 * in, so that from far off it is a point of the sky and close up its system, with nothing doubled or jumping (Phase 7c.1).
 */
public final class GalaxySky {
	private GalaxySky() {
	}

	/** Cells across each face of the stars' cube, and stars kept a cell (the faintest past that are left to the glow). */
	static final int CELLS = 128, SLOTS = 6;
	/** The distances a star's is coded between (parsecs), by its logarithm in 16 bits. */
	static final double NEAREST_CODED = 1e-3, FARTHEST_CODED = 1e6;
	static final int GLOW_WIDTH = 512, GLOW_HEIGHT = 256;
	/** Steps along each line of sight through the galaxy, for the glow. */
	private static final int GLOW_STEPS = 96;
	/** The temperatures a star's color is coded between. */
	static final double COOLEST = 2500, HOTTEST = 40_000;
	/** The share of stars at least as faint as the faintest shown at its least, and of those as bright as the brightest. */
	private static final double FAINT_QUANTILE = 0.02, BRIGHT_QUANTILE = 0.997;
	/** How bright the faintest star is drawn, as a share of the brightest. */
	private static final double FAINTEST = 0.12;
	/**
	 * About how many stars the sky shows as plainly as it did with 6,000 (Phase 7c.3: with 48,000, all of them at that
	 * would fill the sky); the fainter ones fade out from {@link #FAINTEST} over {@link #FADE_DECADES} tenfold drops in light.
	 */
	private static final int SHOWN = 6000;
	private static final double FADE_DECADES = 1;

	/** The images worked out, filled off the render thread; the glow null if it is the same as before. */
	private record Baked(Galaxy galaxy, Vector3d from, NativeImage stars, @Nullable NativeImage glow, int placed, double nearest, float[] near) {
	}

	/**
	 * How many of the nearest stars are kept out of the cells and drawn where they really are each frame (asked for on
	 * 2026-12-17: flying fast, stars going by "flicker about every second, it looks like they move behind some kind of
	 * cropped area"). The sky shader finds a star in the cells only within a cell of where it was worked out; flown past
	 * fast, the nearest went farther than that before the sky was worked out again, and were gone until it was. Those
	 * shift most; drawn apart, none is ever lost, and the rest shift slowly enough to be worked out again in time.
	 */
	static final int NEAR = 32;
	/** The nearest stars as the shader reads them: per star, its place (parsecs, galaxy axes, from where it was worked out) and brightness, then its heat. */
	private static float[] near = new float[NEAR * 5];

	/** Where the sky is worked out: a few threads of low priority, so that the game (and in single player its server) comes first. */
	private static final ForkJoinPool BAKER = new ForkJoinPool(Math.max(1, Runtime.getRuntime().availableProcessors() / 4), pool -> {
		var thread = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
		thread.setName("OuterCraft sky " + thread.getPoolIndex());
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	}, null, false);
	/** At most this often (nanoseconds) the sky is worked out again while moving. */
	private static final long MIN_BAKE_NANOS = 100_000_000L;
	private static long lastBakeNanos;

	private static @Nullable DynamicTexture stars, glow;
	private static @Nullable Galaxy shown;
	private static @Nullable Vector3d shownFrom;
	/** The nearest star shown, parsecs from where it was worked out. */
	private static double shownNearest = Double.POSITIVE_INFINITY;
	/** How far the camera has come (parsecs, the galaxy's axes) since the stars shown were worked out. Render thread. */
	private static final Vector3d SHIFT = new Vector3d();
	private static @Nullable CompletableFuture<Baked> baking;

	/** For tests: how many stars the sky shows, and how many systems it was worked out from (0 before it is ready). */
	public static volatile int starsPlaced, systemsSeen;
	/** For tests: how many times the stars have been worked out, and the most any star shown has shifted since (radians, at most). */
	public static volatile int bakes;
	public static volatile double mostShift;

	/** Keeps the textures up to date with the universe being played in. On the render thread, each frame the sky is drawn. */
	static void update() {
		if (stars == null || glow == null) {
			// Nothing to show until the first is worked out (made here, before the sky's drawing starts).
			stars = new DynamicTexture(() -> "OuterCraft galaxy stars", 1, 1, true);
			glow = new DynamicTexture(() -> "OuterCraft Milky Way", 1, 1, true);
			stars.upload();
			glow.upload();
		}

		if (baking != null && baking.isDone()) {
			Baked baked = baking.getNow(null);
			baking = null;

			if (baked != null) {
				upload(baked);
			}
		}

		Galaxy galaxy = Galaxy.of(ClientSystem.current());

		if (galaxy == null) {
			SHIFT.zero();
			field = 0;
			return;
		}

		Vector3d from = observer(Minecraft.getInstance().gameRenderer.mainCamera().position());

		if (galaxy != fieldGalaxy || fieldFrom.distanceSquared(from) > 1) {
			fieldGalaxy = galaxy;
			fieldFrom.set(from);
			field = (float) Math.min(FIELD_MOST, galaxy.starsAround(from));
		}

		if (galaxy == shown && shownFrom != null) {
			from.sub(shownFrom, SHIFT);
		} else {
			SHIFT.zero();
		}

		if (baking != null) {
			return;
		}

		long now = System.nanoTime();
		double moved = SHIFT.length();
		mostShift = Math.max(mostShift, moved / shownNearest);

		// Worked out again each little way travelled, before the nearest star has gone far from its cell (one at a time, in
		// the background, a few times a second at most).
		if (galaxy != shown || shownFrom == null || moved > Math.min(RESTARS, SHIFT_MOST * shownNearest) && now - lastBakeNanos >= MIN_BAKE_NANOS) {
			IntPredicate drawn = drawnAsSystems(galaxy, from);
			lastBakeNanos = now;
			baking = CompletableFuture.supplyAsync(() -> bake(galaxy, from, drawn), BAKER).exceptionally(e -> {
				OuterCraft.LOGGER.error("Could not work out the galaxy's sky", e);
				return null;
			});
		}
	}

	/**
	 * Which systems near a place in the galaxy are drawn as systems, not points of the sky: those whose places are within
	 * {@link DistantBodies#SYSTEMS_DRAWN} of it, out here, that the client knows; in a system, its own.
	 */
	private static IntPredicate drawnAsSystems(Galaxy galaxy, Vector3d from) {
		Universe home = Universe.layout();
		double reach = DistantBodies.systemsDrawn() / Interstellar.of(Universe.layout()).blocksPerParsec();
		IntOpenHashSet drawn = new IntOpenHashSet();

		if (!ClientSystem.interstellar()) {
			drawn.add(ClientSystem.current().system());
		}

		Vector3d p = new Vector3d();

		for (Galaxy.StarSystem system : galaxy.systems()) {
			if (system.position(p).distance(from) < reach && home.known(system.index()) != null) {
				drawn.add(system.index());
			}
		}

		return drawn::contains;
	}

	/**
	 * How much of a star the sky shows, by how far it is (parsecs) and whether its system is drawn: none close up, where its
	 * system is drawn instead, fading in from {@link DistantBodies#systemsFade} to {@link DistantBodies#systemsDrawn}
	 * (blocks out here) as the system is faded out.
	 */
	static double skyShare(double parsecs, boolean drawn) {
		if (!drawn) {
			return 1;
		}

		double blocks = parsecs * Interstellar.of(Universe.layout()).blocksPerParsec(), fade = DistantBodies.systemsFade();
		double f = Math.clamp((blocks - fade) / (DistantBodies.systemsDrawn() - fade), 0, 1);
		return f * f * (3 - 2 * f);
	}

	/**
	 * Where in the galaxy the sky is seen from (see {@link dev.outercraft.client.ClientSystem#inGalaxy}): out between the
	 * stars, the camera's place (Phase 7c); in a system, as far from its star as the camera is, as it is out there, so
	 * that the sky moves on smoothly from one to the other (Phase 7c.1).
	 */
	static Vector3d observer(Vec3 camera) {
		return ClientSystem.inGalaxy(camera, new Vector3d());
	}

	/**
	 * The galaxy's countless faint stars all round the sky (asked for on 2026-12-20: "since the galaxy is flat the sides of
	 * the sky that aren't galaxy are pretty bare"): the catalog's systems lie in a slab only as thick as the world is high,
	 * so few are seen off the Milky Way's band, where round a real star the nearest hundreds of parsecs of the disk are
	 * full of them every way. The sky shader draws them from a hash of where they are in the sky (see fieldStars in
	 * atmosphere.glsl), fixed in the galaxy's axes, thicker toward the band, as many as the galaxy's stars are thick where
	 * the camera is ({@link Galaxy#starsAround}): as round home along the arms, more toward the core, fewer out past the
	 * rim, and none out between galaxies, where the others' glows stand alone. Too many and too far for the catalog,
	 * they cannot be flown to.
	 */
	private static float field;
	private static @Nullable Galaxy fieldGalaxy;
	private static final Vector3d fieldFrom = new Vector3d();
	/** The thickest the faint stars are drawn, against round home (the core is far thicker still, but past this they fill the sky). */
	private static final double FIELD_MOST = 4;

	/** How thick the galaxy's faint stars are where the camera is, against round home ({@link #update} first). */
	static float fieldStars() {
		return field;
	}

	/** How far (parsecs) the camera goes before the stars are worked out again at most, and the Milky Way's glow. */
	private static final double RESTARS = 0.25, REGLOW = 20;
	/**
	 * And before the nearest star shown has shifted this far (radians, a third of a cell at a face's edge): the shader
	 * finds a star only within a cell of where it was worked out.
	 */
	private static final double SHIFT_MOST = 0.002;

	/** How far the camera has come (parsecs, the galaxy's axes) since the stars shown were worked out ({@link #update} first). */
	static Vector3d shift() {
		return SHIFT;
	}
	/** Where the Milky Way's glow was last worked out from: it changes little over a few parsecs, and is costly. Baking thread only. */
	private static @Nullable Vector3d lastGlowFrom;
	private static @Nullable Galaxy lastGlowGalaxy;

	/** Space's axes to the galaxy's, for the universe being played in (none if it has no galaxy). */
	static Matrix3d spaceToGalaxy(Matrix3d into) {
		Galaxy galaxy = Galaxy.of(ClientSystem.current());
		return galaxy == null ? into.identity() : into.set(galaxy.toSpace()).transpose();
	}

	/** Gives the sky shader its textures ({@link #update} first, before the pass). */
	static void bind(RenderPass pass) {
		if (stars == null || glow == null) {
			throw new IllegalStateException("the galaxy's sky is drawn before it is updated");
		}

		pass.setUniform("StarCells", stars.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
		pass.setUniform("MilkyWay", glow.getTextureView(),
				RenderSystem.getSamplerCache().getSampler(AddressMode.REPEAT, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, false));
	}

	/** Puts what was worked out into the textures (made the first time at their size, then written over). */
	private static void upload(Baked baked) {
		stars = into(stars, baked.stars(), "OuterCraft galaxy stars");

		if (baked.glow() != null) {
			glow = into(glow, baked.glow(), "OuterCraft Milky Way");
		}

		shown = baked.galaxy();
		shownFrom = baked.from();
		near = baked.near();
		shownNearest = baked.nearest();
		bakes++;
		starsPlaced = baked.placed();
		systemsSeen = baked.galaxy().systems().size();
	}

	private static DynamicTexture into(@Nullable DynamicTexture texture, NativeImage image, String label) {
		if (texture != null && texture.getPixels().getWidth() == image.getWidth() && texture.getPixels().getHeight() == image.getHeight()) {
			texture.setPixels(image);
			texture.upload();
			return texture;
		}

		if (texture != null) {
			texture.close();
		}

		return new DynamicTexture(() -> label, image);
	}

	/** An image of texels (ABGR, rows one after another), filled here, off the render thread. */
	private static NativeImage image(int width, int height, int[] abgr) {
		NativeImage image = new NativeImage(width, height, false);

		for (int i = 0; i < abgr.length; i++) {
			image.setPixelABGR(i % width, i / width, abgr[i]);
		}

		return image;
	}

	private static Baked bake(Galaxy galaxy, Vector3d from, IntPredicate drawn) {
		List<Galaxy.SkyStar> all = galaxy.skyFrom(from, 1e-6);
		List<Galaxy.SkyStar> sky = new ArrayList<>(all.size());
		List<Double> shares = new ArrayList<>(all.size());

		for (Galaxy.SkyStar star : all) {
			double share = skyShare(star.distance(), drawn.test(star.system().index()));

			if (share > 1e-3) {
				sky.add(star);
				shares.add(share);
			}
		}

		int[] starTexels = new int[2 * CELLS * SLOTS * 6 * CELLS];
		double[] levels = levels(sky);

		for (int i = 0; i < levels.length; i++) {
			levels[i] *= shares.get(i);
		}

		// The nearest few drawn apart, where they are (see NEAR); the rest in the cells.
		Integer[] byDistance = IntStream.range(0, sky.size()).boxed().toArray(Integer[]::new);
		Arrays.sort(byDistance, (a, b) -> Double.compare(sky.get(a).distance(), sky.get(b).distance()));
		boolean[] apart = new boolean[sky.size()];
		float[] nearStars = new float[NEAR * 5];
		double nearest = Double.POSITIVE_INFINITY;

		for (int k = 0; k < byDistance.length; k++) {
			int i = byDistance[k];
			Galaxy.SkyStar star = sky.get(i);

			if (k < NEAR) {
				apart[i] = true;
				nearStars[4 * k] = (float) (star.direction().x() * star.distance());
				nearStars[4 * k + 1] = (float) (star.direction().y() * star.distance());
				nearStars[4 * k + 2] = (float) (star.direction().z() * star.distance());
				nearStars[4 * k + 3] = (float) Math.clamp(levels[i], 1 / 255.0, 1);
				nearStars[4 * NEAR + k] = (float) heat(star.system().temperature());
			} else {
				nearest = star.distance();
				break;
			}
		}

		int placed = placeStars(sky, levels, apart, starTexels) + Math.min(NEAR, sky.size());
		NativeImage glowImage = null;

		if (lastGlowGalaxy != galaxy || lastGlowFrom == null || lastGlowFrom.distance(from) > REGLOW) {
			glowImage = image(GLOW_WIDTH, GLOW_HEIGHT, bakeGlow(galaxy, from));
			lastGlowFrom = new Vector3d(from);
			lastGlowGalaxy = galaxy;
		}

		return new Baked(galaxy, from, image(2 * CELLS * SLOTS, 6 * CELLS, starTexels), glowImage, placed, nearest, nearStars);
	}

	/** Which face of the cube round the camera a direction is on, and where on it (each -1 to 1): as the sky shader works it out. */
	static int face(Vector3dc dir, double[] uv) {
		double ax = Math.abs(dir.x()), ay = Math.abs(dir.y()), az = Math.abs(dir.z());

		if (ax >= ay && ax >= az) {
			uv[0] = dir.y() / ax;
			uv[1] = dir.z() / ax;
			return dir.x() > 0 ? 0 : 1;
		} else if (ay >= az) {
			uv[0] = dir.x() / ay;
			uv[1] = dir.z() / ay;
			return dir.y() > 0 ? 2 : 3;
		}

		uv[0] = dir.x() / az;
		uv[1] = dir.y() / az;
		return dir.z() > 0 ? 4 : 5;
	}

	/** How bright each star is drawn (0 to 1), by its light's logarithm between the faint and bright ends of the sky's. */
	static double[] levels(List<Galaxy.SkyStar> sky) {
		double[] logs = sky.stream().mapToDouble(s -> Math.log(Math.max(s.flux(), 1e-300))).toArray();
		double[] sorted = logs.clone();
		Arrays.sort(sorted);

		if (sorted.length == 0) {
			return sorted;
		}

		// The quantiles as they were among the SHOWN brightest.
		double share = Math.min(1, (double) SHOWN / sorted.length);
		double lo = sorted[(int) ((1 - (1 - FAINT_QUANTILE) * share) * (sorted.length - 1))];
		double hi = sorted[(int) ((1 - (1 - BRIGHT_QUANTILE) * share) * (sorted.length - 1))];
		double[] levels = new double[logs.length];

		for (int i = 0; i < logs.length; i++) {
			double f = hi > lo ? Math.clamp((logs[i] - lo) / (hi - lo), 0, 1) : 1;
			// Most stars faint and a few bright, as in a real sky; past the faintest shown, fading out.
			double fade = Math.clamp(1 + (logs[i] - lo) / (FADE_DECADES * Math.log(10)), 0, 1);
			levels[i] = (FAINTEST + (1 - FAINTEST) * f * f) * fade;
		}

		return levels;
	}

	/**
	 * Puts each star in its cell (the brightest few a cell), as the sky shader reads them, each as bright as its level
	 * times its share of the sky ({@link #skyShare}). How many were kept.
	 */
	private static int placeStars(List<Galaxy.SkyStar> sky, double[] levels, boolean[] apart, int[] texels) {
		List<List<Integer>> cells = new ArrayList<>(6 * CELLS * CELLS);

		for (int i = 0; i < 6 * CELLS * CELLS; i++) {
			cells.add(null);
		}

		double[] uv = new double[2];
		int[] cellOf = new int[sky.size()];
		double[][] within = new double[sky.size()][2];

		for (int i = 0; i < sky.size(); i++) {
			if (apart[i]) {
				continue;
			}

			int face = face(sky.get(i).direction(), uv);
			double gx = (uv[0] * 0.5 + 0.5) * CELLS, gy = (uv[1] * 0.5 + 0.5) * CELLS;
			int cx = Math.min((int) Math.floor(gx), CELLS - 1), cy = Math.min((int) Math.floor(gy), CELLS - 1);
			within[i][0] = gx - cx;
			within[i][1] = gy - cy;
			int cell = (face * CELLS + cy) * CELLS + cx;
			cellOf[i] = cell;

			if (cells.get(cell) == null) {
				cells.set(cell, new ArrayList<>(2));
			}

			cells.get(cell).add(i);
		}

		int placed = 0;

		for (int cell = 0; cell < cells.size(); cell++) {
			List<Integer> here = cells.get(cell);

			if (here == null) {
				continue;
			}

			here.sort((a, b) -> Double.compare(levels[b], levels[a]));
			int face = cell / (CELLS * CELLS), cy = cell / CELLS % CELLS, cx = cell % CELLS;

			for (int k = 0; k < Math.min(SLOTS, here.size()); k++) {
				int i = here.get(k);
				int r = Math.clamp((int) (within[i][0] * 256), 0, 255), g = Math.clamp((int) (within[i][1] * 256), 0, 255);
				int b = Math.clamp((int) Math.round(levels[i] * 255), 1, 255);
				int a = (int) Math.round(heat(sky.get(i).system().temperature()) * 255);
				int at = (face * CELLS + cy) * (2 * CELLS * SLOTS) + 2 * (cx * SLOTS + k);
				texels[at] = r | g << 8 | b << 16 | a << 24;
				texels[at + 1] = depth(sky.get(i).distance());
				placed++;
			}
		}

		return placed;
	}

	/** A star's temperature as the shader reads it: its logarithm between the coolest and hottest coded (0 to 1). */
	static double heat(double kelvin) {
		double t = Math.clamp(kelvin, COOLEST, HOTTEST);
		return (Math.log(t) - Math.log(COOLEST)) / (Math.log(HOTTEST) - Math.log(COOLEST));
	}

	/** The nearest stars, drawn apart (see {@link #NEAR}): per star its place and brightness (four each), then each one's heat. */
	static float[] nearStars() {
		return near;
	}

	/** A star's distance (parsecs) as a texel: its logarithm in red (high) and green (low). */
	static int depth(double parsecs) {
		double f = (Math.log(Math.clamp(parsecs, NEAREST_CODED, FARTHEST_CODED)) - Math.log(NEAREST_CODED)) / (Math.log(FARTHEST_CODED) - Math.log(NEAREST_CODED));
		int q = (int) Math.round(f * 65535);
		return q >> 8 | (q & 0xFF) << 8 | 0xFF << 24;
	}

	/** The Milky Way's light by galactic longitude (across) and the sine of latitude (up), as square roots, scaled so its brightest is 1. */
	/** How far round other galaxies are shown as smudges in the sky (lattice cells each way, Phase 7f). */
	private static final int OTHERS = 3;
	/** How bright the nearest other galaxy's smudge is at its middle, as a share of the sky's brightest glow. */
	private static final double SMUDGE = 0.05;

	/**
	 * Other galaxies, faint smudges in the sky (Phase 7f), each the way its place in the End is from this galaxy's, raised or
	 * lowered by its number, smaller and fainter the farther it is, in its kind's color.
	 */
	static void otherGalaxies(float[] rgb, double top) {
		Universe universe = Universe.layout();
		long seed = universe.shapeSeed();
		int here = universe.galaxy();
		Vector3d from = here == 0 ? new Vector3d(0, GalaxyPlaces.HEIGHT, 0)
				: GalaxyPlaces.place(seed, here, new Vector3d());
		int ci = (int) Math.round(from.x / GalaxyPlaces.APART), cj = (int) Math.round(from.z / GalaxyPlaces.APART);
		Vector3d place = new Vector3d(), dir = new Vector3d(), at = new Vector3d();

		for (int i = ci - OTHERS; i <= ci + OTHERS; i++) {
			for (int j = cj - OTHERS; j <= cj + OTHERS; j++) {
				int number = GalaxyPlaces.number(i, j);

				if (number == here) {
					continue;
				}

				if (number == 0) {
					place.set(0, GalaxyPlaces.HEIGHT, 0);
				} else {
					GalaxyPlaces.place(seed, number, place);
				}

				double dx = place.x - from.x, dz = place.z - from.z, distance = Math.hypot(dx, dz);
				long h = (number + 1) * 0xC2B2AE3D27D4EB4FL;
				double elevation = (((h >>> 20) & 0xFFFF) / 65536.0 - 0.5) * 1.6;
				dir.set(dx / distance * Math.cos(elevation), Math.sin(elevation), dz / distance * Math.cos(elevation));
				double radius = Math.clamp(0.08 * GalaxyPlaces.APART / distance, 0.015, 0.09);
				double strength = SMUDGE * top * Math.min(1, GalaxyPlaces.APART / distance);
				GalaxyShape shape = GalaxyShape.of(seed, number);
				float[] color = switch (shape.type()) {
					case BARRED_SPIRAL, SPIRAL -> new float[] {0.85f, 0.88f, 1.0f};
					case ELLIPTICAL -> new float[] {1.0f, 0.8f, 0.55f};
					case IRREGULAR -> new float[] {0.6f, 0.75f, 1.0f};
				};
				// Its texels near it only.
				int jFrom = Math.max(0, (int) Math.floor((Math.sin(Math.max(-1.5, Math.asin(dir.y) - 3 * radius)) + 1) / 2 * GLOW_HEIGHT) - 1);
				int jTo = Math.min(GLOW_HEIGHT - 1, (int) Math.ceil((Math.sin(Math.min(1.5, Math.asin(dir.y) + 3 * radius)) + 1) / 2 * GLOW_HEIGHT) + 1);

				for (int row = jFrom; row <= jTo; row++) {
					double s = (row + 0.5) / GLOW_HEIGHT * 2 - 1, c = Math.sqrt(1 - s * s);

					for (int col = 0; col < GLOW_WIDTH; col++) {
						double lon = (col + 0.5) / GLOW_WIDTH * 2 * Math.PI;
						at.set(c * Math.cos(lon), s, c * Math.sin(lon));
						double angle = at.angle(dir);

						if (angle > 3 * radius) {
							continue;
						}

						double light = strength * Math.exp(-0.5 * (angle / radius) * (angle / radius));
						int texel = (row * GLOW_WIDTH + col) * 3;

						for (int k = 0; k < 3; k++) {
							rgb[texel + k] += (float) (light * color[k]);
						}
					}
				}
			}
		}
	}

	private static int[] bakeGlow(Galaxy galaxy, Vector3d from) {
		float[] rgb = new float[GLOW_WIDTH * GLOW_HEIGHT * 3];
		IntStream.range(0, GLOW_HEIGHT).parallel().forEach(j -> {
			double s = (j + 0.5) / GLOW_HEIGHT * 2 - 1, c = Math.sqrt(1 - s * s);
			Vector3d dir = new Vector3d();

			for (int i = 0; i < GLOW_WIDTH; i++) {
				double lon = (i + 0.5) / GLOW_WIDTH * 2 * Math.PI;
				dir.set(c * Math.cos(lon), s, c * Math.sin(lon));
				double[] light = galaxy.glow(from, dir, GLOW_STEPS);
				int at = (j * GLOW_WIDTH + i) * 3;

				for (int k = 0; k < 3; k++) {
					rgb[at + k] = (float) light[k];
				}
			}
		});

		float[] brightest = new float[GLOW_WIDTH * GLOW_HEIGHT];

		for (int i = 0; i < brightest.length; i++) {
			brightest[i] = Math.max(rgb[3 * i], Math.max(rgb[3 * i + 1], rgb[3 * i + 2]));
		}

		Arrays.sort(brightest);
		double top = Math.max(brightest[(int) (0.998 * (brightest.length - 1))], 1e-30);
		otherGalaxies(rgb, top);
		int[] texels = new int[GLOW_WIDTH * GLOW_HEIGHT];

		for (int i = 0; i < texels.length; i++) {
			int texel = 0xFF000000;

			for (int k = 0; k < 3; k++) {
				texel |= Math.clamp((int) Math.round(Math.sqrt(Math.min(rgb[3 * i + k] / top, 1)) * 255), 0, 255) << (8 * k);
			}

			texels[i] = texel;
		}

		return texels;
	}
}
