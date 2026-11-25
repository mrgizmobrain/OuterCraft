package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class FarChangesTest {
	/** Cradle's size: tiles 3 blocks across, 128 along a face. */
	private static final int R = 192, TILE = BodyLod.tileSize(R, BodyLod.DETAILED), N = 2 * R / TILE;
	private static final int FACE = 2, RED = 0xC03020;

	/** Every column of a rectangle of a face changed, to a color, its ground moved by {@code lift}; blocks counted from the face's corner. */
	private static Map<Integer, int[]> build(int x0, int z0, int wide, int deep, int color, int lift) {
		Map<Integer, int[]> tiles = new HashMap<>();

		for (int x = x0; x < x0 + wide; x++) {
			for (int z = z0; z < z0 + deep; z++) {
				int[] sum = tiles.computeIfAbsent(FarChanges.tile(FACE, x / TILE, z / TILE), k -> new int[5]);
				sum[0]++;
				sum[1] += color >> 16 & 0xFF;
				sum[2] += color >> 8 & 0xFF;
				sum[3] += color & 0xFF;
				sum[4] += lift;
			}
		}

		return tiles;
	}

	private static int index(int i, int j) {
		return (FACE * N + i) * N + j;
	}

	@Test
	void whatCountsAsAChangedColumn() {
		int grass = FarChanges.column(70, 1);
		assertFalse(FarChanges.changed(grass, 70, grass, 70));
		assertFalse(FarChanges.changed(grass, 70, FarChanges.column(71, 1), 71), "a block's height is not a change from afar");
		assertTrue(FarChanges.changed(grass, 70, FarChanges.column(72, 1), 72));
		assertTrue(FarChanges.changed(grass, 70, FarChanges.column(70, 12), 70), "a new color is");
		assertTrue(FarChanges.changed(FarChanges.column(76, 7), 70, FarChanges.column(70, 7), 70), "a forest cleared is");
		assertTrue(FarChanges.changed(grass, -40, FarChanges.column(-38, 1), -38), "below zero too");
		assertEquals(-38, FarChanges.top(FarChanges.column(-38, 1)));
		assertEquals(1, FarChanges.colorId(FarChanges.column(-38, 1)));
	}

	@Test
	void keysHoldTheirParts() {
		int key = FarChanges.tile(4711, 5, 127, 3);
		assertEquals(4711, FarChanges.bodyOf(key));
		assertEquals(FarChanges.tile(5, 127, 3), FarChanges.tileOf(key));
		assertEquals(5, FarChanges.faceOf(FarChanges.tileOf(key)));
		assertEquals(127, FarChanges.iOf(key));
		assertEquals(3, FarChanges.jOf(key));
	}

	@Test
	void aSmallHouseIsUnderTheDetail() {
		assertEquals(0, FarChanges.shown(R, build(100, 100, 7, 7, RED, 5)).length);
		// Even where a few stand close.
		Map<Integer, int[]> village = build(100, 100, 5, 5, RED, 4);
		build(110, 100, 5, 5, RED, 4).forEach((k, v) -> village.merge(k, v, FarChangesTest::sum));
		assertEquals(0, FarChanges.shown(R, village).length);
	}

	@Test
	void aBigBuildShows() {
		int[] shown = FarChanges.shown(R, build(90, 120, 48, 48, RED, 6));
		assertTrue(shown.length > 0);
		Set<Integer> tiles = new HashSet<>();

		for (int k = 0; k < shown.length; k += 3) {
			tiles.add(shown[k]);
			int i = shown[k] % (N * N) / N, j = shown[k] % N;
			assertTrue(i * TILE + TILE > 90 && i * TILE < 138 && j * TILE + TILE > 120 && j * TILE < 168, "a tile shown outside the build: " + i + " " + j);
		}

		// Its middle wholly changed: all of it, its color and how high it stands.
		int middle = index(114 / TILE, 144 / TILE);
		assertTrue(tiles.contains(middle));

		for (int k = 0; k < shown.length; k += 3) {
			if (shown[k] == middle) {
				assertEquals(255, shown[k + 1] >>> 24);
				assertEquals(RED, shown[k + 1] & 0xFFFFFF);
				assertEquals(6, shown[k + 2]);
			}
		}
	}

	@Test
	void aBuildAtAFacesEdgeShows() {
		// The last patch along the face is cut short by its edge, and counts as changed by what it holds.
		int[] shown = FarChanges.shown(R, build(2 * R - 6, 120, 6, 30, RED, 3));
		assertTrue(shown.length > 0, "a build along the face's edge should show");
	}

	@Test
	void undoneIsGone() {
		Map<Integer, int[]> tiles = build(90, 120, 48, 48, RED, 6);
		tiles.replaceAll((k, v) -> new int[5]);
		assertEquals(0, FarChanges.shown(R, tiles).length);
	}

	private static int[] sum(int[] a, int[] b) {
		int[] out = a.clone();

		for (int n = 0; n < out.length; n++) {
			out[n] += b[n];
		}

		return out;
	}
}
