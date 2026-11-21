package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VacuumHearingTest {
	@Test
	void whatTouchesYouIsHeardWhereverYouAre() {
		for (boolean onGround : new boolean[] {true, false}) {
			assertTrue(VacuumHearing.loudness(0, false, onGround, false) > 0.5, "your own sounds");
			assertTrue(VacuumHearing.loudness(VacuumHearing.TOUCHING, false, onGround, false) > 0.5, "something touching you");
			assertTrue(VacuumHearing.loudness(4.5, true, onGround, false) > 0.5, "the block your tool is on");
		}
	}

	@Test
	void floatingFreeNothingElseReachesYou() {
		assertEquals(0, VacuumHearing.loudness(VacuumHearing.TOUCHING + 0.5, false, false, false));
		assertEquals(0, VacuumHearing.loudness(5, false, false, true), "not even a blast close by");
	}

	@Test
	void standingOnGroundYouFeelWhatShakesItNearby() {
		double near = VacuumHearing.loudness(4, false, true, false), farther = VacuumHearing.loudness(10, false, true, false);
		assertTrue(near > farther && farther > 0, "fainter the farther: " + near + " then " + farther);
		assertEquals(0, VacuumHearing.loudness(VacuumHearing.THROUGH_GROUND, false, true, false));
		assertTrue(VacuumHearing.loudness(30, false, true, true) > 0, "a blast is felt from farther off");
		assertEquals(0, VacuumHearing.loudness(VacuumHearing.RUMBLE, false, true, true));
	}

	@Test
	void everythingHeardIsQuieterAndLowerThanInAir() {
		for (double distance = 0; distance < 60; distance += 0.5) {
			for (int flags = 0; flags < 8; flags++) {
				double loudness = VacuumHearing.loudness(distance, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0);
				assertTrue(loudness >= 0 && loudness < 1, "loudness " + loudness);
			}
		}

		assertTrue(VacuumHearing.PITCH < 0.6f, "deeper than the game's own lowest pitch, 0.5, allows from a sound's usual pitch of 1");
	}
}
