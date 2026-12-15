package dev.outercraft.nether;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.nether.NetherLayers.Layer;

class NetherLayersTest {
	private static final double EPS = 1e-6;

	@Test
	void everyLayersMapGoesToTheSpaceAndBack() {
		double[] times = {0, 1, 12345.5, 20 * 60 * 60 * 24 * 365.0};

		for (Layer layer : Layer.values()) {
			for (double ticks : times) {
				Vector3d map = NetherLayers.toMap(layer, 1234.25, 200, -5678.5, ticks, new Vector3d());
				Vector3d back = NetherLayers.toSpace(layer, map.x, map.y, map.z, ticks, new Vector3d());
				assertEquals(1234.25, back.x, EPS);
				assertEquals(200, back.y, EPS);
				assertEquals(-5678.5, back.z, EPS);
				assertEquals(layer, NetherLayers.layerAt(map.z), "a place in " + layer + "'s map is in its area");
			}
		}
	}

	@Test
	void theFloorAndRoofSlideOppositeWaysAndTheBandStandsStill() {
		Vector3d floor0 = NetherLayers.toSpace(Layer.FLOOR, 0, 50, -NetherLayers.AREA, 0, new Vector3d());
		Vector3d floor1 = NetherLayers.toSpace(Layer.FLOOR, 0, 50, -NetherLayers.AREA, 400, new Vector3d());
		Vector3d roof1 = NetherLayers.toSpace(Layer.ROOF, 0, 50, NetherLayers.AREA, 400, new Vector3d());
		assertEquals(400 * NetherLayers.SLIDE_PER_TICK, floor1.x - floor0.x, EPS);
		assertEquals(-400 * NetherLayers.SLIDE_PER_TICK, roof1.x, EPS);
		assertEquals(0, NetherLayers.slide(Layer.BAND, 400), EPS);
	}

	@Test
	void theRoofIsUpsideDownOverTheBand() {
		// The roof's ground (low in its own map) is high in the space, and its edge with the band is where the band ends.
		assertEquals(NetherLayers.TOP, NetherLayers.toSpace(Layer.ROOF, 0, 0, NetherLayers.AREA, 0, new Vector3d()).y, EPS);
		assertEquals(NetherLayers.ROOF_BOTTOM, NetherLayers.toSpace(Layer.ROOF, 0, NetherLayers.FLOOR_TOP, NetherLayers.AREA, 0, new Vector3d()).y, EPS);
		assertTrue(NetherLayers.turned(Layer.BAND, Layer.ROOF) && NetherLayers.turned(Layer.ROOF, Layer.FLOOR) && !NetherLayers.turned(Layer.FLOOR, Layer.BAND));
	}

	@Test
	void leavingALayerIsNoticedAtItsEdgeOnly() {
		assertNull(NetherLayers.leftFor(0, NetherLayers.FLOOR_TOP - 0.01, -NetherLayers.AREA));
		assertEquals(Layer.BAND, NetherLayers.leftFor(0, NetherLayers.FLOOR_TOP, -NetherLayers.AREA));
		assertNull(NetherLayers.leftFor(0, 200, 0));
		assertEquals(Layer.FLOOR, NetherLayers.leftFor(0, NetherLayers.FLOOR_TOP - 0.01, 0));
		assertEquals(Layer.ROOF, NetherLayers.leftFor(0, NetherLayers.ROOF_BOTTOM, 0));
		assertNull(NetherLayers.leftFor(0, NetherLayers.FLOOR_TOP, NetherLayers.AREA));
		assertEquals(Layer.BAND, NetherLayers.leftFor(0, NetherLayers.FLOOR_TOP + 0.01, NetherLayers.AREA));

		// Handed over, a thing is inside the layer it went into, not straight back out.
		for (Layer from : Layer.values()) {
			for (Layer to : Layer.values()) {
				if (from == to || (from == Layer.FLOOR && to == Layer.ROOF) || (from == Layer.ROOF && to == Layer.FLOOR)) {
					continue;
				}

				double edge = (from == Layer.FLOOR || to == Layer.FLOOR) ? NetherLayers.FLOOR_TOP : NetherLayers.ROOF_BOTTOM;
				// Just over the edge, in the space, on the side of {@code to}.
				double y = to == Layer.FLOOR || (to == Layer.BAND && from == Layer.ROOF) ? edge - 0.01 : edge + 0.01;
				Vector3d inFrom = NetherLayers.toMap(from, 10, y, 10, 99, new Vector3d());
				assertEquals(to, NetherLayers.leftFor(inFrom.x, inFrom.y, inFrom.z), from + " to " + to);
				Vector3d inTo = NetherLayers.between(from, to, inFrom.x, inFrom.y, inFrom.z, 99, new Vector3d());
				assertNull(NetherLayers.leftFor(inTo.x, inTo.y, inTo.z), from + " to " + to + " lands inside");
			}
		}
	}

	@Test
	void velocityAndLookCarryOverThroughTheSpace() {
		// Still in the band, into the floor: the floor slides by, so in its map one moves back against its slide.
		Vector3d v = NetherLayers.velocityBetween(Layer.BAND, Layer.FLOOR, 0, -1, 0, new Vector3d());
		assertEquals(-NetherLayers.SLIDE_PER_TICK, v.x, EPS);
		assertEquals(-1, v.y, EPS);
		// Up out of the band into the roof: up in the space is down in the roof's map.
		Vector3d r = NetherLayers.velocityBetween(Layer.BAND, Layer.ROOF, 0, 1, 2, new Vector3d());
		assertEquals(-1, r.y, EPS);
		assertEquals(-2, r.z, EPS);
		assertEquals(-30, NetherLayers.pitchBetween(Layer.BAND, Layer.ROOF, 30), EPS);
		assertEquals(150, NetherLayers.yawBetween(Layer.BAND, Layer.ROOF, 30), EPS);
	}

	@Test
	void blocksPlacedPastALayersEdgeGoIntoTheLayerTheyAreSeenIn() {
		double ticks = 1000.5;
		// Within its own heights, a block stays where it is.
		net.minecraft.core.BlockPos low = new net.minecraft.core.BlockPos(10, NetherLayers.FLOOR_TOP - 1, -NetherLayers.AREA + 5);
		assertEquals(low, NetherLayers.placeFor(low, ticks));
		// Built up out of the floor: into the band, under the same place in the space.
		net.minecraft.core.BlockPos up = new net.minecraft.core.BlockPos(10, NetherLayers.FLOOR_TOP, -NetherLayers.AREA + 5);
		net.minecraft.core.BlockPos band = NetherLayers.placeFor(up, ticks);
		Vector3d space = NetherLayers.toSpace(Layer.FLOOR, 10.5, NetherLayers.FLOOR_TOP + 0.5, -NetherLayers.AREA + 5.5, ticks, new Vector3d());
		assertEquals(Layer.BAND, NetherLayers.layerAt(band.getZ()));
		assertEquals(net.minecraft.core.BlockPos.containing(space.x, space.y, space.z), band);
		// Down out of the band into the roof's heights: into the roof, turned over.
		net.minecraft.core.BlockPos top = new net.minecraft.core.BlockPos(-7, NetherLayers.ROOF_BOTTOM, 40);
		net.minecraft.core.BlockPos roof = NetherLayers.placeFor(top, ticks);
		assertEquals(Layer.ROOF, NetherLayers.layerAt(roof.getZ()));
		assertTrue(NetherLayers.ownHeight(Layer.ROOF, roof.getY()), "in the roof's own heights: " + roof);
	}

	@Test
	void gravityIsTheGamesInTheTerrainAndNoneInTheBand() {
		assertEquals(1, NetherLayers.gravityAt(60, -NetherLayers.AREA), EPS);
		assertEquals(1, NetherLayers.gravityAt(60, NetherLayers.AREA), EPS);
		assertEquals(0, NetherLayers.gravityAt(60, 0), EPS);
		assertEquals(0.5, NetherLayers.gravityAt(NetherLayers.FLOOR_TOP - NetherLayers.GRAVITY_FADE / 2, -NetherLayers.AREA), EPS);
	}
}
