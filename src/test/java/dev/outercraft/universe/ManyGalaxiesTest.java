package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.nether.NetherGateways;

/** Several galaxies' universes held and played at once (Phase 7f). */
class ManyGalaxiesTest {
	private static final long WORLD = 424242;

	@BeforeAll
	static void startMinecraft() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@AfterEach
	void forget() {
		Universe.setCurrent(null);
	}

	@Test
	void eachGalaxyItsOwnUniverseHomesUnchanged() {
		Universe home = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT);
		Universe again = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT, 0);
		Universe other = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT, 3);
		assertSame(home, again, "home's galaxy is the world's universe as it always was");
		assertEquals(0, home.galaxy());
		assertEquals(3, other.galaxy());
		assertSame(GalaxyShape.HOME, home.shape());
		assertEquals(GalaxyShape.of(home.shapeSeed(), 3), other.shape());
		assertEquals(home.shapeSeed(), other.shapeSeed(), "one world's galaxies' shapes come from one seed");
		assertNotEquals(home.seed(), other.seed());
		assertNotEquals(home.galaxySeed(), other.galaxySeed());
		Galaxy mine = Galaxy.of(home), theirs = Galaxy.of(other);
		assertNotSame(mine, theirs);
		assertEquals(other.shape(), theirs.shape());

		// Each galaxy's systems are its own.
		Universe far = other.systemFor(5);
		assertEquals(3, far.galaxy());
		assertSame(other, far.systemFor(0));
		assertEquals(theirs.systems().get(5), far.starSystem());

		// And each its own Nether's map, both kept.
		NetherGateways a = NetherGateways.of(home), b = NetherGateways.of(other);
		assertNotSame(a, b);
		assertSame(a, NetherGateways.of(home));
		assertSame(b, NetherGateways.of(far));
	}

	@Test
	void layoutIsWhatIsRunningNow() {
		Universe home = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT);
		Universe other = Universe.forSeed(WORLD, 1, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT, 2);
		Universe.setCurrent(home);
		assertSame(home, Universe.layout());
		assertSame(other, Universe.within(other, Universe::layout));
		assertSame(home, Universe.layout(), "and back after");

		Universe before = Universe.enter(other);
		assertSame(other, Universe.layout());
		assertSame(home, Universe.within(home, Universe::layout), "nested");
		assertSame(other, Universe.layout());
		Universe.leave(before);
		assertSame(home, Universe.layout());
	}

	@Test
	void aClientIsToldWhichGalaxy() {
		Universe other = Universe.forSeed(WORLD, 1.5, WorldScale.ORBITS_DEFAULT, SystemGenerator.RULES_CURRENT, 7);
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		UniversePayload.CODEC.encode(buf, new UniversePayload(other));
		Universe received = UniversePayload.CODEC.decode(buf).universe();
		assertEquals(7, received.galaxy());
		assertEquals(other.shape(), received.shape());
		assertEquals(other.bodies(), received.bodies());
		assertEquals(Galaxy.of(other).systems(), Galaxy.of(received).systems());
	}
}
