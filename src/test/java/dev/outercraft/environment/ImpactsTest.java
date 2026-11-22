package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import dev.outercraft.environment.ImpactSites.Kind;
import dev.outercraft.environment.ImpactSites.Obstacle;
import dev.outercraft.worldgen.CraterField;

/** How often meteors come down, where they may, and the craters they dig. */
class ImpactsTest {
	/** Airless bodies get every meteor; air burns most up; a stronger pull draws more in. */
	@Test
	void ratesFollowGravityAndAir() {
		double moon = ImpactRate.impactsPerHour(1, 0), cradle = ImpactRate.impactsPerHour(1, 1), thin = ImpactRate.impactsPerHour(1, 0.37);
		System.out.printf("Impacts an hour near a player: airless %.2f (every %.0f minutes), thin air %.2f, Cradle's air %.3f (every %.1f hours)%n", moon, 60 / moon, thin, cradle,
				1 / cradle);
		assertEquals(3, moon, 1e-9, "on an airless body of the game's gravity, about one every 20 minutes");
		assertEquals(1 / 3.0, thin / moon, 0.01, "thin air lets about a third through");
		assertEquals(1 / 20.0, cradle / moon, 0.002, "Cradle's air lets about one in twenty through");
		assertTrue(1 / cradle > 5 && 1 / cradle < 8, "on Cradle, one every six hours or so");
		assertEquals(2 * ImpactRate.impactsPerHour(0.5, 0), ImpactRate.impactsPerHour(1, 0), 1e-9, "twice the pull, twice the meteors");

		assertEquals(0, ImpactRate.shootingStarsPerHour(1, 0), 1e-9, "no air, no shooting stars");
		double stars = ImpactRate.shootingStarsPerHour(1, 1);
		System.out.printf("Shooting stars an hour on Cradle: %.1f (every %.1f minutes)%n", stars, 60 / stars);
		assertTrue(60 / stars > 1.5 && 60 / stars < 6, "a shooting star every few minutes on Cradle");
		assertEquals(ImpactRate.impactsPerHour(1, 0) / 72_000, ImpactRate.perTick(ImpactRate.impactsPerHour(1, 0)), 1e-12);
	}

	/** Never near a player; sparing bases, never near a bed, respawn point, campfire, lightning rod or a lived-in chunk. */
	@Test
	void sitesKeepAwayFromPlayersAndBases() {
		for (Kind kind : Kind.values()) {
			double reach = kind.reach();
			List<Obstacle> near = List.of(new Obstacle(kind, reach - 1, 0, 0)), far = List.of(new Obstacle(kind, reach + 1, 0, 0));
			assertFalse(ImpactSites.allowed(0, 0, 0, near, 0, true), kind + " just inside its reach");
			assertTrue(ImpactSites.allowed(0, 0, 0, far, 0, true), kind + " just outside its reach");
			// With bases not spared, only players still count.
			assertEquals(kind != Kind.PLAYER, ImpactSites.allowed(0, 0, 0, near, 0, false), kind + " with bases not spared");
		}

		assertEquals(24, Kind.PLAYER.reach());
		assertEquals(48, Kind.HOME.reach());
		assertEquals(32, Kind.FIRE.reach());
		assertFalse(ImpactSites.allowed(0, 0, 0, List.of(), ImpactSites.LIVED_IN, true), "a chunk players have spent an hour in is spared");
		assertTrue(ImpactSites.allowed(0, 0, 0, List.of(), ImpactSites.LIVED_IN - 1, true));
		assertTrue(ImpactSites.allowed(0, 0, 0, List.of(), ImpactSites.LIVED_IN * 10, false), "with bases not spared, lived-in chunks are not");
		// Height counts too: a campfire far below a cliff top is still a campfire nearby.
		assertFalse(ImpactSites.allowed(0, 0, 0, List.of(new Obstacle(Kind.FIRE, 10, -20, 0)), 0, true));
	}

	/** Places tried round a player lie between 48 and 160 blocks away, spread evenly over that ring. */
	@Test
	void candidatesSpreadOverTheRing() {
		Random random = new Random(7);
		double sum = 0, n = 20_000;

		for (int i = 0; i < n; i++) {
			double[] c = ImpactSites.candidate(random.nextDouble(), random.nextDouble());
			double d = Math.hypot(c[0], c[1]);
			assertTrue(d >= ImpactSites.NEAREST - 1e-9 && d <= ImpactSites.FARTHEST + 1e-9, "distance " + d);
			sum += d;
		}

		// Evenly over the area, the mean distance is 2/3 (F^3 - N^3) / (F^2 - N^2).
		double f = ImpactSites.FARTHEST, nr = ImpactSites.NEAREST, mean = 2.0 / 3 * (f * f * f - nr * nr * nr) / (f * f - nr * nr);
		assertEquals(mean, sum / n, 1.5);
	}

	/** A fresh crater: a bowl 0.4 radii deep in the middle, its rim the highest point, ejecta thinning to nothing at two radii. */
	@Test
	void freshCratersAreBowlsWithRims() {
		for (double radius : new double[] {2, 4, 6}) {
			assertEquals(-CraterField.FRESH_DEPTH * radius, CraterField.freshCrater(0, radius), 0.01 * radius, "the middle");
			double rim = CraterField.freshCrater(1, radius);
			assertEquals(CraterField.FRESH_RIM * radius, rim, 1e-9, "the rim's crest");
			assertEquals(0, CraterField.freshCrater(CraterField.EJECTA, radius), 1e-12, "nothing past the ejecta");

			double highest = Double.NEGATIVE_INFINITY, before = CraterField.freshCrater(0, radius);

			for (double x = 0.01; x < CraterField.EJECTA; x += 0.01) {
				double h = CraterField.freshCrater(x, radius);
				highest = Math.max(highest, h);
				assertTrue(Math.abs(h - before) < 0.1 * radius, "no step at " + x + " for radius " + radius);
				before = h;
			}

			assertEquals(rim, highest, 0.02 * radius, "the rim is the highest point");
		}
	}
}
