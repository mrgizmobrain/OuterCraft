package dev.outercraft.nether;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.Universe;

class NetherGatewaysTest {
	@Test
	void homesGatewayIsInTheMiddle() {
		Vector3d home = NetherGateways.of(Universe.layout()).place(0, new Vector3d());
		assertEquals(0, home.x, 1e-9);
		assertEquals(NetherGateways.MIDDLE, home.y, 1e-9);
		assertEquals(0, home.z, 1e-9);
	}

	@Test
	void noTwoGatewaysAreTooNear() {
		NetherGateways gateways = NetherGateways.of(Universe.layout());
		Vector3d a = new Vector3d(), b = new Vector3d();
		int[] tooNear = {0};
		double[] nearest = {Double.MAX_VALUE};

		for (int system = 0; system < gateways.count(); system++) {
			gateways.place(system, a);
			double radius = gateways.radius(system);
			int self = system;
			gateways.near(a.x, a.z, 2 * NetherGateways.BIGGEST + NetherGateways.APART + 1, other -> {
				if (other == self) {
					return;
				}

				double apart = gateways.place(other, b).distance(a) - radius - gateways.radius(other);
				nearest[0] = Math.min(nearest[0], apart);

				if (apart < NetherGateways.APART - 1e-6) {
					tooNear[0]++;
				}
			});
		}

		assertEquals(0, tooNear[0], "gateways too near each other (nearest gap " + nearest[0] + ")");
		assertTrue(gateways.count() > 1000, "the galaxy's systems all have gateways: " + gateways.count());
	}
}
