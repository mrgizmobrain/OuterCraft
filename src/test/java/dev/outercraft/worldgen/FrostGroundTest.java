package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.TerrainRecipe.Frost;

/** What frozen worlds' bare ground is of: in patches, with layers in its crags, and as much of each block as in the speckle it was. */
class FrostGroundTest {
	private record World(BodySpec body, PlanetTraits traits) {
	}

	/** A frozen world of each kind of ground, by these rules. */
	private static Map<Frost, World> worlds(int rules) {
		Map<Frost, World> found = new EnumMap<>(Frost.class);

		for (long seed = 1; seed < 200 && found.size() < Frost.values().length; seed++) {
			Universe universe = Universe.forSeed(seed, 1.5, 1, rules);

			for (BodySpec body : universe.bodies()) {
				PlanetTraits world = universe.traits(body);

				if (world != null && world.frozen() && world.terrain() != null && world.terrain().variety() != null) {
					found.putIfAbsent(world.terrain().variety().frost(), new World(body, world));
				}
			}
		}

		assertEquals(Frost.values().length, found.size(), "all kinds of frozen ground among the first worlds: " + found.keySet());
		return found;
	}

	/** How much of a crag, of the ground under its top and of the bare top itself is each block, over the whole world. */
	private static Map<FrostGround.Block, Double> shares(FrostGround ground, BodySpec body, int what) {
		Map<FrostGround.Block, Double> shares = new EnumMap<>(FrostGround.Block.class);
		Random random = new Random(5);
		int r = body.halfWidth(), count = 60_000;

		for (int i = 0; i < count; i++) {
			int x = random.nextInt(2 * r) - r, z = random.nextInt(2 * r) - r, y = r + random.nextInt(30) - 4;
			FrostGround.Block block = what == 0 ? ground.cragAt(x, y, z) : what == 1 ? ground.underAt(x, y, z, 2) : ground.topAt(x, y, z, 0);
			shares.merge(block, 1.0 / count, Double::sum);
		}

		return shares;
	}

	@Test
	void asMuchOfEachBlockAsBefore() {
		Map<Frost, World> now = worlds(SystemGenerator.RULES_LAYERED), before = worlds(SystemGenerator.RULES_VARIED);

		for (Frost kind : Frost.values()) {
			World world = now.get(kind), old = before.get(kind);
			assertEquals(old.body, world.body, "the same worlds by both rules");
			FrostGround layered = FrostGround.of(world.body, world.traits);
			assertNotNull(layered);

			if (kind == Frost.SNOW) {
				assertNull(FrostGround.of(old.body, old.traits), "snow was the generator's own");
				Map<FrostGround.Block, Double> crag = shares(layered, world.body, 0), top = shares(layered, world.body, 2);
				System.out.println("Snow: crags " + crag + ", top " + top);
				assertEquals(0.45, crag.get(FrostGround.Block.PACKED_ICE), 0.05);
				assertEquals(0.43, crag.get(FrostGround.Block.STONE), 0.05);
				assertEquals(0.79, top.get(FrostGround.Block.SNOW), 0.05);
				continue;
			}

			// (One of each body is kept, whichever rules it was asked for by first: two bodies, then.)
			FrostGround speckled = FrostGround.of(copy(old.body), old.traits);
			assertNotNull(speckled);

			for (int what = 0; what < 3; what++) {
				Map<FrostGround.Block, Double> were = shares(speckled, old.body, what), are = shares(layered, world.body, what);
				System.out.println(kind + " " + (what == 0 ? "crags" : what == 1 ? "under" : "top") + ": were " + were + ", are " + are);

				for (FrostGround.Block block : FrostGround.Block.values()) {
					assertEquals(were.getOrDefault(block, 0.0), are.getOrDefault(block, 0.0), 0.06, kind + ", " + what + ": " + block);
				}
			}
		}
	}

	/** The same body, but not the same key: with another name. */
	private static BodySpec copy(BodySpec b) {
		return new BodySpec(b.index(), b.name() + "'", b.halfWidth(), b.seed(), b.terrainAmplitude(), b.kind(), b.orbit(), b.scale(), b.influence(), b.mu(), b.spin(), b.orbits(),
				b.system(), b.galaxy(), b.twin());
	}

	/** Along a crag the same block goes on for some way; up it, another comes within a few blocks. On open ground patches are as wide both ways. */
	@Test
	void cragsAreLayeredAndGroundLiesInPatches() {
		worlds(SystemGenerator.RULES_LAYERED).forEach((kind, world) -> {
			FrostGround ground = FrostGround.of(world.body, world.traits);
			assertNotNull(ground);
			Random random = new Random(9);
			int r = world.body.halfWidth(), count = 20_000, along = 0, up = 0, patch = 0, chance = 0;

			for (int i = 0; i < count; i++) {
				int x = random.nextInt(2 * r - 20) - r + 10, z = random.nextInt(2 * r - 20) - r + 10, y = r + random.nextInt(30);
				FrostGround.Block here = ground.cragAt(x, y, z);
				along += here == ground.cragAt(x + 4, y, z) ? 1 : 0;
				up += here == ground.cragAt(x, y + 4, z) ? 1 : 0;
				chance += here == ground.cragAt(random.nextInt(2 * r) - r, r + random.nextInt(30), random.nextInt(2 * r) - r) ? 1 : 0;
				patch += ground.topAt(x, y, z, 0) == ground.topAt(x + 4, y, z, 0) ? 1 : 0;
			}

			System.out.printf("%s: the same block 4 along a crag %.2f, 4 up it %.2f, anywhere %.2f; 4 along open ground %.2f%n", kind, along / (double) count, up / (double) count,
					chance / (double) count, patch / (double) count);
			assertTrue(along > 0.72 * count, kind + ": layers should run on: " + along);
			assertTrue(up < 0.5 * (along + chance) + 0.03 * count, kind + ": layers should be thin: " + up + " against " + along + " along and " + chance + " by chance");
			assertTrue(patch > 0.7 * count, kind + ": open ground should lie in patches: " + patch);
		});
	}
}
