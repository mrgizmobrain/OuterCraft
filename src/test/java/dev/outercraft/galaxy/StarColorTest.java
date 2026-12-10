package dev.outercraft.galaxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class StarColorTest {
	@Test
	void homeStarsOwnTemperatureIsWhite() {
		Vector3f same = StarColor.tint(5600, 5600);
		assertEquals(1, same.x, 1e-6);
		assertEquals(1, same.y, 1e-6);
		assertEquals(1, same.z, 1e-6);
	}

	@Test
	void coolStarsAreRedAndHotOnesBlue() {
		Vector3f red = StarColor.tint(3000, 5600), blue = StarColor.tint(20_000, 5600);
		assertEquals(1, red.x, 1e-6);
		assertTrue(red.z < 0.6 && red.y < red.x, "red dwarf " + red);
		assertEquals(1, blue.z, 1e-6);
		assertTrue(blue.x < 0.8 && blue.x < blue.y, "blue giant " + blue);

		for (double t = 1000; t <= 40_000; t *= 1.1) {
			Vector3f c = StarColor.tint(t, 5600);
			assertTrue(c.x > 0 && c.y > 0 && c.z > 0 && Math.max(c.x, Math.max(c.y, c.z)) == 1, t + " K: " + c);
		}
	}
}
