package dev.outercraft.lod;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3f;

import dev.outercraft.galaxy.StarColor;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.FrostGround;
import dev.outercraft.worldgen.MoonGround;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.WorldLook;

/**
 * A simplified model of a whole body, worked out from its description alone (no chunks needed): each
 * face is a grid of flat-colored tiles following the height of the terrain. This is what a planet
 * looks like from far away. Worked out alone, it knows nothing of what players have built or dug; what
 * has changed in big ways is laid over it ({@link #patched}, see {@link FarGround}).
 *
 * <p>Plain arrays only, so it can be built off the render thread.
 *
 * @param positions x, y, z of every corner of every tile, in the body's own coordinates (four corners per tile)
 * @param colors one ARGB color per tile
 * @param boundingRadius distance from the center to the farthest corner
 */
public record BodyLod(BodySpec body, float[] positions, int[] colors, double boundingRadius) {
	/** Most tiles along one side of a face for the detailed model; bigger bodies get bigger tiles rather than more of them. */
	public static final int DETAILED = 128;

	/** And for the one used while the detailed one's tiles would be smaller than a pixel. */
	public static final int MIDDLE = 64;

	/** Tiles along one side of a face for the model used when a body is only a few pixels across. */
	public static final int COARSE = 16;

	/** What the star looks like: plain glowing light. */
	private static final int STARLIGHT = 0xFFF4D6;

	// Roughly what these look like from above. Land takes its biome's color.
	private static final int SAND = 0xDBCFA3, RED_SAND = 0xBE6630, GRAVEL = 0x8A8580, ICE = 0xB8CCE6, DEEP_WATER = 0x2A4BA6;
	/** Shallow seas; new lakes are drawn in it too (see {@link FarGround}). */
	static final int SHALLOW_WATER = 0x4071D8;
	/** How much darker the deep is than the shallows, as a gray: a world's own tint is darkened there as the plain blue is. */
	private static final int DEEP_SHADE = 0xAAAAAA;
	/** A star's lava sea and its outcrops' rock, seen from afar (Phase 7d): as the blocks look on average, so that they are the same from its ground (since 2026-12-25). */
	public static final int STAR_LAVA = 0xFFD75F14, STAR_ROCK = 0xFF5B2A1E;
	/** A hothouse's lava seas, and the sulfur along their shores. */
	private static final int LAVA = 0xF57A1E, DEEP_LAVA = 0xC9481A, SULFUR = 0xD8C443;

	public int tileCount() {
		return colors.length;
	}

	public int tilesPerFace() {
		return colors.length / CubeFace.ALL.length;
	}

	/** A color times a tint. */
	private static int tinted(int rgb, Vector3f tint) {
		int r = Math.round((rgb >> 16 & 0xFF) * tint.x), g = Math.round((rgb >> 8 & 0xFF) * tint.y), b = Math.round((rgb & 0xFF) * tint.z);
		return r << 16 | g << 8 | b;
	}

	public static BodyLod build(BodySpec body) {
		return build(body, DETAILED);
	}

	/** @param maxTilesPerSide at most this many tiles along one side of each face */
	public static BodyLod build(BodySpec body, int maxTilesPerSide) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = body.isStar() ? null : PlanetClimate.of(Universe.layout(), body);
		int r = body.halfWidth();
		int starlight = body.isStar() ? tinted(STARLIGHT, StarColor.tint(body)) : STARLIGHT;
		int tile = tileSize(r, maxTilesPerSide);
		int n = 2 * r / tile;
		CubeFace[] faces = CubeFace.ALL;
		float[] positions = new float[faces.length * n * n * 4 * 3];
		int[] colors = new int[faces.length * n * n];
		// Every grid corner of one face: x, y, z in body coordinates.
		double[] corners = new double[(n + 1) * (n + 1) * 3];
		int p = 0, c = 0;
		double farthest = 0;

		for (CubeFace face : faces) {
			Rot90 toBody = face.localToBody();

			// Each grid corner is a point of the cube's surface moved out (or in) to the ground there, as
			// the ground is measured from the center: neighboring faces' corners on their shared edge are
			// the same points, so they meet exactly. Lakes are drawn at their water level.
			for (int i = 0; i <= n; i++) {
				for (int j = 0; j <= n; j++) {
					double lx = -r + i * tile, lz = -r + j * tile;
					double sx = toBody.applyX(lx, r, lz), sy = toBody.applyY(lx, r, lz), sz = toBody.applyZ(lx, r, lz);
					int ground = terrain.heightAt(sx, sy, sz);
					double k = (r + (terrain.hasSeas() ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground)) / (double) r;
					int at = (i * (n + 1) + j) * 3;
					corners[at] = sx * k;
					corners[at + 1] = sy * k;
					corners[at + 2] = sz * k;
				}
			}

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					double cx = -r + (i + 0.5) * tile, cz = -r + (j + 0.5) * tile;
					colors[c++] = climate == null ? starColor(body, terrain, toBody.applyX(cx, r, cz), toBody.applyY(cx, r, cz), toBody.applyZ(cx, r, cz), starlight)
							: colorOf(body, terrain, climate, toBody.applyX(cx, r, cz), toBody.applyY(cx, r, cz), toBody.applyZ(cx, r, cz));

					// Counter-clockwise seen from outside the body.
					for (int corner = 0; corner < 4; corner++) {
						int di = corner >> 1, dj = (corner == 1 || corner == 2) ? 1 : 0;
						int at = ((i + di) * (n + 1) + j + dj) * 3;
						double x = corners[at], y = corners[at + 1], z = corners[at + 2];
						positions[p++] = (float) x;
						positions[p++] = (float) y;
						positions[p++] = (float) z;
						farthest = Math.max(farthest, x * x + y * y + z * z);
					}
				}
			}
		}

		return new BodyLod(body, positions, colors, Math.sqrt(farthest));
	}

	/**
	 * A star's tile seen from afar: its lava sea, or an outcrop where one stands there; a star too big for its ground, its
	 * plain light.
	 */
	private static int starColor(BodySpec star, PlanetTerrain terrain, double sx, double sy, double sz, int starlight) {
		if (!star.hasGround()) {
			return 0xFF000000 | starlight;
		}

		int ground = terrain.heightAt(sx, sy, sz);
		return ground > PlanetTerrain.SEA_LEVEL_OFFSET ? STAR_ROCK : STAR_LAVA;
	}

	/**
	 * How many blocks along a side a tile of a body's model is, with at most {@code maxTilesPerSide}
	 * along a face: whole tiles only, so that faces meet exactly at the edges.
	 */
	public static int tileSize(int halfWidth, int maxTilesPerSide) {
		int tile = Math.max(1, (int) Math.ceil(2.0 * halfWidth / maxTilesPerSide));

		while ((2 * halfWidth) % tile != 0) {
			tile++;
		}

		return tile;
	}

	/**
	 * This model with what has changed on the ground laid over it (see {@link FarChanges#shown}): each
	 * changed tile's color mixed toward what is there now, as much as the tile has changed, and the
	 * corners round it raised or lowered as its ground has been. Corners on a face's edges stay put, so
	 * the faces still meet. The model itself is left as it is.
	 *
	 * @param changes for each changed tile, its index, its color now (its alpha how much of it has changed) and how far its ground has moved, in blocks
	 */
	public BodyLod patched(int[] changes) {
		int perFace = tilesPerFace(), n = (int) Math.round(Math.sqrt(perFace));
		int[] newColors = colors.clone();
		float[] newPositions = positions.clone();
		// For each face with ground moved, how far each corner of its grid moves.
		Map<Integer, float[]> lifts = new HashMap<>();
		Set<Integer> moved = new HashSet<>();

		for (int k = 0; k + 2 < changes.length; k += 3) {
			int tile = changes[k];

			if (tile < 0 || tile >= colors.length) {
				continue;
			}

			double share = (changes[k + 1] >>> 24) / 255.0;
			newColors[tile] = 0xFF000000 | mix(colors[tile] & 0xFFFFFF, changes[k + 1] & 0xFFFFFF, share);

			if (changes[k + 2] == 0) {
				continue;
			}

			int f = tile / perFace, i = tile % perFace / n, j = tile % n;
			float[] corners = lifts.computeIfAbsent(f, face -> new float[(n + 1) * (n + 1)]);

			// Each corner is shared by four tiles, and moves by the average of theirs.
			for (int ci = i; ci <= i + 1; ci++) {
				for (int cj = j; cj <= j + 1; cj++) {
					if (ci > 0 && ci < n && cj > 0 && cj < n) {
						corners[ci * (n + 1) + cj] += (float) (changes[k + 2] * share / 4);
					}
				}
			}

			for (int ti = Math.max(0, i - 1); ti <= Math.min(n - 1, i + 1); ti++) {
				for (int tj = Math.max(0, j - 1); tj <= Math.min(n - 1, j + 1); tj++) {
					moved.add(f * perFace + ti * n + tj);
				}
			}
		}

		double farthest = boundingRadius * boundingRadius;

		for (int tile : moved) {
			float[] corners = lifts.get(tile / perFace);
			int i = tile % perFace / n, j = tile % n;

			for (int corner = 0; corner < 4; corner++) {
				int di = corner >> 1, dj = (corner == 1 || corner == 2) ? 1 : 0;
				float lift = corners[(i + di) * (n + 1) + j + dj];

				if (lift == 0) {
					continue;
				}

				// Moved straight out from the center, as the ground is measured.
				int at = (tile * 4 + corner) * 3;
				double x = positions[at], y = positions[at + 1], z = positions[at + 2];
				double k = 1 + lift / Math.max(CubeFace.height(x, y, z), 1);
				newPositions[at] = (float) (x * k);
				newPositions[at + 1] = (float) (y * k);
				newPositions[at + 2] = (float) (z * k);
				farthest = Math.max(farthest, (x * x + y * y + z * z) * k * k);
			}
		}

		return new BodyLod(body, newPositions, newColors, Math.sqrt(farthest));
	}

	/** The color of the ground in the direction of the point (sx, sy, sz) on the cube's surface. */
	private static int colorOf(BodySpec body, PlanetTerrain terrain, PlanetClimate climate, double sx, double sy, double sz) {
		return groundColor(body, terrain, climate, sx, sy, sz, terrain.heightAt(sx, sy, sz));
	}

	/**
	 * The color of the ground seen from above, with its height already known: the top of a column whose
	 * ground is {@code groundOffset} above the nominal surface, (sx, sy, sz) being the point on the cube's
	 * surface in its direction. Opaque ARGB.
	 */
	public static int groundColor(BodySpec body, PlanetTerrain terrain, PlanetClimate climate, double sx, double sy, double sz, int groundOffset) {
		double amplitude = Math.max(1, body.terrainAmplitude());
		WorldLook look = climate.look();
		PlanetTerrain.Ground kind = terrain.hasGrounds() && groundOffset > PlanetTerrain.SEA_LEVEL_OFFSET ? terrain.groundAt(sx, sy, sz) : PlanetTerrain.Ground.PLAIN;
		int form = kind == PlanetTerrain.Ground.PLAIN ? 0 : GroundColors.form(kind, look);

		// Moons: highlands, dark seas and craters (dark floors, bright ejecta), higher ground a little lighter.
		if (terrain.craters() != null) {
			boolean own = body.kind() == BodySpec.Kind.MOON || MoonGround.of(body).varied();
			int rock = own && form != 0 ? form : own ? GroundColors.rock(MoonGround.of(body).colorAt(sx, sy, sz), look) : MoonGround.of(body).colorAt(sx, sy, sz);
			return 0xFF000000 | scale(rock, 0.9 + 0.2 * Math.clamp((groundOffset + amplitude) / (2 * amplitude), 0, 1));
		}

		PlanetBiome biome = climate.surfaceBiomeAt(sx, sy, sz, groundOffset);

		// Seas (frozen over on frozen worlds, lava on hothouses); dry worlds' basins are drawn as ground, only darker.
		if (groundOffset < PlanetTerrain.SEA_LEVEL_OFFSET && terrain.hasSeas()) {
			if (biome == PlanetBiome.FROZEN_WASTE || biome == PlanetBiome.FROZEN_OCEAN) {
				return 0xFF000000 | ICE;
			}

			// Lava: a crust darkening it a little out in the deep.
			if (terrain.seasAreLava()) {
				return 0xFF000000 | mix(LAVA, DEEP_LAVA, Math.min(1, (PlanetTerrain.SEA_LEVEL_OFFSET - groundOffset) / (amplitude * 1.5)));
			}

			double deep = Math.min(1, (PlanetTerrain.SEA_LEVEL_OFFSET - groundOffset) / (amplitude * 0.5));
			return 0xFF000000 | mix(look.water(SHALLOW_WATER, 0xFFFFFF), look.water(DEEP_WATER, DEEP_SHADE), deep);
		}

		// A lava sea's shore: sulfur-crusted.
		if (groundOffset == PlanetTerrain.SEA_LEVEL_OFFSET && terrain.seasAreLava()) {
			return 0xFF000000 | SULFUR;
		}

		if (groundOffset == PlanetTerrain.SEA_LEVEL_OFFSET && terrain.hasSeas()) {
			// The waterline: a beach of whatever the shore is made of.
			return 0xFF000000 | GroundColors.shore(biome, look, switch (biome.surface()) {
				case RED_SAND, RUST -> RED_SAND;
				case GRAVEL, STONE, ROCK, FROST -> GRAVEL;
				default -> SAND;
			});
		}

		// Higher ground a little lighter, so hills read as hills from above.
		FrostGround frost = biome.surface() == PlanetBiome.Surface.FROST ? climate.frost() : null;
		int land = form != 0 ? form : frost != null ? frost.colorAt(sx, sy, sz, groundOffset) : GroundColors.land(biome, look);
		int color = scale(land, 0.92 + 0.16 * Math.min(1, groundOffset / amplitude));

		// Mountain crags are bare rock, gray against snow and grass.
		if (groundOffset >= amplitude && terrain.steepness(sx, sy, sz) >= CRAG_STEEPNESS) {
			color = mix(color, frost != null ? frost.cragColor() : GroundColors.crag(look), 0.65);
		}

		return 0xFF000000 | color;
	}

	/** Mountainsides at least this steep are drawn as bare rock ({@link GroundColors#crag}). */
	private static final double CRAG_STEEPNESS = 1.5;

	static int mix(int a, int b, double t) {
		int red = (int) Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
		int green = (int) Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
		int blue = (int) Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
		return red << 16 | green << 8 | blue;
	}

	private static int scale(int color, double factor) {
		int red = (int) Math.min(255, Math.round(((color >> 16) & 0xFF) * factor));
		int green = (int) Math.min(255, Math.round(((color >> 8) & 0xFF) * factor));
		int blue = (int) Math.min(255, Math.round((color & 0xFF) * factor));
		return red << 16 | green << 8 | blue;
	}
}
