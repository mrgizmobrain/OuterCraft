package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.junit.jupiter.api.Test;

class CloudRimsTest {
	private static float[] box(float cover, float right, float left, float far, float near) {
		float[] out = new float[5];
		CloudRims.box(cover, new float[] {right, left, far, near}, out);
		return out;
	}

	private static double area(float[] b) {
		return (1 - b[0] - b[1]) * (1 - b[2] - b[3]);
	}

	@Test
	void aloneItIsASmallBoxInTheMiddle() {
		float[] b = box(0.25f, 0, 0, 0, 0);
		assertEquals(0.25, area(b), 1e-5);

		for (int k = 0; k < 4; k++) {
			assertEquals(0.25, b[k], 1e-5);
		}

		assertEquals(0.5, b[4], 1e-5);
	}

	@Test
	void atARimItReachesOutFromTheCloud() {
		// Cloud on all sides but +x: flush with those, and drawn back from there alone.
		float[] b = box(0.3f, 0, 1, 1, 1);
		assertEquals(0.7, b[0], 1e-5);
		assertEquals(0, b[1] + b[2] + b[3], 1e-6);
		assertEquals(0.3, area(b), 1e-5);
	}

	@Test
	void insideACloudItSinksInsteadOfOpeningAHole() {
		float[] b = box(0.4f, 1, 1, 1, 1);
		assertEquals(1, area(b), 1e-6);
		assertEquals(0.4, b[4], 1e-5);
	}

	@Test
	void besideAnotherWithCloudInItItLeavesNoSlit() {
		float[] b = box(0.9f, 0.8f, 0.4f, 0, 1);
		assertEquals(0, b[0] + b[1] + b[3], 1e-6);
		assertTrue(b[2] > 0);
	}

	@Test
	void anyCellKeepsWithinItsPlaceAndGrowsWithItsCloud() {
		Random random = new Random(5);

		for (int k = 0; k < 20_000; k++) {
			float r = random.nextFloat(), l = random.nextFloat(), f = random.nextFloat(), n = random.nextFloat(), cover = 0.02f + 0.9f * random.nextFloat();
			float[] less = box(cover, r, l, f, n), more = box(cover + 0.05f, r, l, f, n);

			for (float side : less) {
				assertTrue(side >= 0 && side <= 1, () -> r + " " + l + " " + f + " " + n);
			}

			assertTrue(area(less) >= cover - 1e-5 && area(more) >= area(less) - 1e-6 && more[4] >= less[4]);
		}

		// Whole, it fills its place whatever is round it.
		assertEquals(1, area(box(1, 0, 0.5f, 0, 0)), 1e-6);
	}
}
