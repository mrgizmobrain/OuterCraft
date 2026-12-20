package dev.outercraft.environment;

import java.util.Arrays;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AirFlowTest {
	private static final Vector3d OUT = new Vector3d(1, 0, 0);

	private static double[] at(double x, double y, double z, double pressure) {
		Vector3d flow = new Vector3d();
		double hold = AirFlow.at(new Vector3d(x, y, z), OUT, pressure, flow);
		return new double[] {flow.x, flow.y, flow.z, hold, flow.length()};
	}

	/** Straight through the break from across the room to well outside: no jump in the air's speed or hold anywhere, fastest at the break. */
	@Test
	void smoothFromAcrossTheRoomThroughTheBreakAndOut() {
		double[] before = at(-10, 0, 0, 1);
		double fastest = 0, fastestAt = 0;

		for (double x = -10 + 0.05; x <= 14; x += 0.05) {
			double[] now = at(x, 0, 0, 1);
			assertTrue(Math.abs(now[4] - before[4]) < 0.1, "the air's speed should change smoothly, not jump, at " + x + ": " + before[4] + " then " + now[4]);
			assertTrue(Math.abs(now[3] - before[3]) < 0.05, "the air's hold should change smoothly at " + x + ": " + before[3] + " then " + now[3]);

			if (now[4] > 1e-9) {
				assertTrue(now[0] > 0, "on the line the air should head out at " + x);
			}

			if (now[4] > fastest) {
				fastest = now[4];
				fastestAt = x;
			}

			before = now;
		}

		assertEquals(AirFlow.AT_BREAK, fastest, 0.02, "the air should be fastest at the break");
		assertEquals(0, fastestAt, 0.1, "the air should be fastest at the break, not at " + fastestAt);
		assertTrue(at(-6, 0, 0, 1)[4] < AirFlow.AT_BREAK / 3, "across the room the air should be gentle: " + at(-6, 0, 0, 1)[4]);
		assertEquals(0, at(13, 0, 0, 1)[3], 1e-9, "the jet should end some way out");
	}

	/** Near the break off its line, inside, the air brings what it carries onto the line, to go through the break and not against its side. */
	@Test
	void nearTheBreakTheAirHeadsOntoItsLine() {
		for (double[] off : new double[][] {{0.4, 0}, {-0.4, 0}, {0, 0.7}, {0, -0.9}}) {
			double[] flow = at(-0.6, off[0], off[1], 1);
			assertTrue(flow[0] > 0, "the air should head out");
			assertTrue(flow[1] * off[0] <= 0 && flow[2] * off[1] <= 0, "the air should head back onto the line: " + Arrays.toString(flow));
		}
	}

	/** Outside, beside the jet, and behind the wall, the air does not reach. */
	@Test
	void outsideOnlyInFront() {
		assertTrue(at(1, 0, 0, 1)[3] > 0.3, "just outside the break the air should still hold hard");
		assertEquals(0, at(1, 4, 0, 1)[3], 1e-9, "well beside the jet the air should not reach");
	}

	/** As the room's air runs out, the air holds less and less, to nothing. */
	@Test
	void weakerAsTheAirRunsOut() {
		assertTrue(at(-2, 0, 0, 0.5)[3] < at(-2, 0, 0, 1)[3], "with less air left the hold should be weaker");
		assertEquals(0, at(-2, 0, 0, 0)[3], 1e-9, "with no air left nothing should be carried");
	}

	/** Carried a while, a thing goes as the air does. */
	@Test
	void carriedAtTheAirsSpeed() {
		Vector3d v = new Vector3d();
		Vector3d flow = new Vector3d(1, 0, 0);

		for (int tick = 0; tick < 30; tick++) {
			AirFlow.carry(v, flow, 0.3);
		}

		assertEquals(1, v.x, 1e-3);
	}
}
