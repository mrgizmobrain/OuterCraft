package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.BitSet;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.Universe;

/** The shape clouds have up close: heaped and puffed near the camera, plain cells farther off and toward a face's edges. */
class CloudPuffsTest {
	private static final CloudShell CRADLE = CloudShell.of(Universe.forSeed(42, 1.5).home());

	@Test
	void shapeFadesWithDistance() {
		assertEquals(1, CloudPuffs.share(0));
		assertEquals(1, CloudPuffs.share(CloudPuffs.FULL));
		assertEquals(0, CloudPuffs.share(CloudPuffs.REACH));
		assertEquals(0, CloudPuffs.share(10 * CloudPuffs.REACH));
		assertTrue(CloudPuffs.share(150) > CloudPuffs.share(200));
	}

	private static CloudPuffs.Columns columns(Vector3d eye, float rain) {
		int n = CRADLE.cells(), across = n * CloudPuffs.ACROSS;
		BitSet all = new BitSet();
		all.set(0, n * n);
		CloudPuffs.Columns columns = new CloudPuffs.Columns();
		columns.room(across * across);
		CRADLE.columns(CubeFace.POS_Y, 0, 0, n, n, 0, rain, eye, all, columns);
		return columns;
	}

	/** Seen from far off, each column is as its cell is drawn there: nothing, or a flat slab as thick as the cell is cloudy. */
	@Test
	void farOffTheyArePlainCells() {
		CloudPuffs.Columns columns = columns(new Vector3d(0, 5000, 0), 0);
		int n = CRADLE.cells(), across = n * CloudPuffs.ACROSS;

		for (int i = 0; i < across; i++) {
			for (int j = 0; j < across; j++) {
				float cover = CRADLE.cover(CubeFace.POS_Y, i / CloudPuffs.ACROSS, j / CloudPuffs.ACROSS, 0, 0);
				assertEquals(0, columns.bottom[i * across + j], 1e-6);
				assertEquals(CloudShell.THICK * cover, columns.top[i * across + j], 1e-4);
			}
		}
	}

	/** From under them: higher in a cloud's middle than a plain cell, thin at its rim, no higher than there is room for, and plain where the next face's begin. */
	@Test
	void upCloseTheyHeapUp() {
		double half = CRADLE.bottom();
		CloudPuffs.Columns columns = columns(new Vector3d(0, half - 40, 0), 0.5f);
		int n = CRADLE.cells(), across = n * CloudPuffs.ACROSS, middle = 0, clouds = 0;
		double step = CRADLE.cellSize() / CloudPuffs.ACROSS, heaped = 0, thin = 0;
		boolean ragged = false;

		for (int i = 0; i < across; i++) {
			for (int j = 0; j < across; j++) {
				int c = i * across + j, edge = Math.min(Math.min(i, j), across - 1 - Math.max(i, j));
				double x = -half + (i + 0.5) * step, z = -half + (j + 0.5) * step;

				if (edge < CloudPuffs.ACROSS) {
					assertEquals(0, columns.share[c], "a face's outermost cells are plain");
				}

				assertTrue(columns.top[c] <= CloudShell.THICK + CloudPuffs.HEAP + CloudPuffs.PUFF + 1e-6, "too high: " + columns.top[c]);
				assertTrue(columns.bottom[c] >= -CloudPuffs.SAG - 1e-6, "too low: " + columns.bottom[c]);

				if (Math.hypot(x, z) < 60 && columns.isCloud(c)) {
					clouds++;

					if (columns.deep[c] > 0.6) {
						middle++;
						heaped += columns.top[c];
					} else if (columns.whole[c] < 0.5) {
						thin++;
						assertTrue(columns.top[c] - columns.bottom[c] < CloudShell.THICK, "a rim should be thin: " + columns.bottom[c] + " to " + columns.top[c]);
					}

					// Within one cell, columns differ.
					ragged |= i % CloudPuffs.ACROSS > 0 && Math.abs(columns.top[c] - columns.top[c - across]) > 0.5;
				}
			}
		}

		System.out.printf("Clouds up close: %d columns within 60 blocks, %d deep in cloud and %.1f high on average, %.0f at rims%n", clouds, middle, heaped / Math.max(1, middle), thin);
		assertTrue(clouds > 0 && ragged, "clouds up close should not be flat");
		assertTrue(middle == 0 || heaped / middle > CloudShell.THICK + 1.5, "clouds should heap up in their middle: " + heaped / middle);
	}
}
