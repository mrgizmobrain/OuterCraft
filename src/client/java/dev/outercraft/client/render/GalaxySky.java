package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.texture.DynamicTexture;

import dev.outercraft.OuterCraft;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.universe.Universe;

/**
 * The galaxy in the sky (Phase 7a): every system in the catalog ({@link Galaxy}) as a star, colored by its
 * temperature and as bright as its light reaching the camera makes it, and the unresolved light of all the
 * galaxy's other stars, the Milky Way's band with its glowing core and dark lanes of dust. Worked out in the
 * background into two textures the sky shader reads (see {@code atmosphere.glsl}), in the galaxy's axes:
 *
 * <ul>
 * <li>the stars, in a grid of cells on the six faces of a cube round the camera (a face's cells a block of
 * rows, each cell {@link #SLOTS} texels of a row): each cell holds up to that many of its brightest stars, each
 * a texel of where in the cell it is, how bright and how hot;</li>
 * <li>the Milky Way, by galactic longitude across and the sine of the latitude up (finest along the band).</li>
 * </ul>
 *
 * <p>They are worked out again when the place the sky is seen from changes (home for now; in 7c, wherever
 * between the stars the camera is, so near stars shift as you travel).
 */
public final class GalaxySky {
	private GalaxySky() {
	}

	/** Cells across each face of the stars' cube, and stars kept a cell (the faintest past that are left to the glow). */
	static final int CELLS = 256, SLOTS = 6;
	static final int GLOW_WIDTH = 512, GLOW_HEIGHT = 256;
	/** Steps along each line of sight through the galaxy, for the glow. */
	private static final int GLOW_STEPS = 96;
	/** The temperatures a star's color is coded between. */
	static final double COOLEST = 2500, HOTTEST = 40_000;
	/** The share of stars at least as faint as the faintest shown at its least, and of those as bright as the brightest. */
	private static final double FAINT_QUANTILE = 0.02, BRIGHT_QUANTILE = 0.997;
	/** How bright the faintest star is drawn, as a share of the brightest. */
	private static final double FAINTEST = 0.12;

	private record Baked(Galaxy galaxy, Vector3d from, int[] stars, int[] glow, int placed) {
	}

	private static @Nullable DynamicTexture stars, glow;
	private static @Nullable Galaxy shown;
	private static @Nullable Vector3d shownFrom;
	private static @Nullable CompletableFuture<Baked> baking;

	/** For tests: how many stars the sky shows, and how many systems it was worked out from (0 before it is ready). */
	public static volatile int starsPlaced, systemsSeen;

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

		Galaxy galaxy = Galaxy.of(Universe.layout());

		if (galaxy == null || baking != null) {
			return;
		}

		Vector3d from = observer(galaxy);

		if (galaxy != shown || !from.equals(shownFrom)) {
			baking = CompletableFuture.supplyAsync(() -> bake(galaxy, from)).exceptionally(e -> {
				OuterCraft.LOGGER.error("Could not work out the galaxy's sky", e);
				return null;
			});
		}
	}

	/** Where in the galaxy the sky is seen from: home's system (7c moves it between the stars). */
	static Vector3d observer(Galaxy galaxy) {
		return galaxy.home().position(new Vector3d());
	}

	/** Space's axes to the galaxy's, for the universe being played in (none if it has no galaxy). */
	static Matrix3d spaceToGalaxy(Matrix3d into) {
		Galaxy galaxy = Galaxy.of(Universe.layout());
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

	private static void upload(Baked baked) {
		DynamicTexture newStars = new DynamicTexture(() -> "OuterCraft galaxy stars", CELLS * SLOTS, 6 * CELLS, false);
		fill(newStars.getPixels(), baked.stars());
		newStars.upload();
		DynamicTexture newGlow = new DynamicTexture(() -> "OuterCraft Milky Way", GLOW_WIDTH, GLOW_HEIGHT, false);
		fill(newGlow.getPixels(), baked.glow());
		newGlow.upload();

		if (stars != null) {
			stars.close();
		}

		if (glow != null) {
			glow.close();
		}

		stars = newStars;
		glow = newGlow;
		shown = baked.galaxy();
		shownFrom = baked.from();
		starsPlaced = baked.placed();
		systemsSeen = baked.galaxy().systems().size();
	}

	private static void fill(@Nullable NativeImage image, int[] abgr) {
		if (image == null) {
			return;
		}

		int width = image.getWidth();

		for (int i = 0; i < abgr.length; i++) {
			image.setPixelABGR(i % width, i / width, abgr[i]);
		}
	}

	private static Baked bake(Galaxy galaxy, Vector3d from) {
		List<Galaxy.SkyStar> sky = galaxy.skyFrom(from);
		int[] starTexels = new int[CELLS * SLOTS * 6 * CELLS];
		int placed = placeStars(sky, starTexels);
		return new Baked(galaxy, from, starTexels, bakeGlow(galaxy, from), placed);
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

		double lo = sorted[(int) (FAINT_QUANTILE * (sorted.length - 1))], hi = sorted[(int) (BRIGHT_QUANTILE * (sorted.length - 1))];
		double[] levels = new double[logs.length];

		for (int i = 0; i < logs.length; i++) {
			double f = hi > lo ? Math.clamp((logs[i] - lo) / (hi - lo), 0, 1) : 1;
			// Most stars faint and a few bright, as in a real sky.
			levels[i] = FAINTEST + (1 - FAINTEST) * f * f;
		}

		return levels;
	}

	/** Puts each star in its cell (the brightest few a cell), as the sky shader reads them. How many were kept. */
	private static int placeStars(List<Galaxy.SkyStar> sky, int[] texels) {
		double[] levels = levels(sky);
		List<List<Integer>> cells = new ArrayList<>(6 * CELLS * CELLS);

		for (int i = 0; i < 6 * CELLS * CELLS; i++) {
			cells.add(null);
		}

		double[] uv = new double[2];
		int[] cellOf = new int[sky.size()];
		double[][] within = new double[sky.size()][2];

		for (int i = 0; i < sky.size(); i++) {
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
				double t = Math.clamp(sky.get(i).system().temperature(), COOLEST, HOTTEST);
				int a = (int) Math.round((Math.log(t) - Math.log(COOLEST)) / (Math.log(HOTTEST) - Math.log(COOLEST)) * 255);
				texels[(face * CELLS + cy) * (CELLS * SLOTS) + cx * SLOTS + k] = r | g << 8 | b << 16 | a << 24;
				placed++;
			}
		}

		return placed;
	}

	/** The Milky Way's light by galactic longitude (across) and the sine of latitude (up), as square roots, scaled so its brightest is 1. */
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
