package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import io.netty.buffer.Unpooled;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;

class UniversePayloadTest {
	@BeforeAll
	static void startMinecraft() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void aClientIsToldEverythingIncludingTheBelt() {
		Universe universe = Universe.forSeed(-987654321L, 1.5);
		UniversePayload sent = new UniversePayload(universe);
		assertEquals(0, sent.system());
		assertFalse(sent.plots().isEmpty());
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		UniversePayload.CODEC.encode(buf, sent);
		UniversePayload received = UniversePayload.CODEC.decode(buf);

		assertEquals(sent, received);
		assertEquals(0, buf.readableBytes());
		Universe rebuilt = received.universe();
		assertEquals(universe.plots(), rebuilt.plots());
		assertEquals(universe.plotsAround(universe.star()), rebuilt.plotsAround(rebuilt.star()));
		assertEquals(universe.rules(), rebuilt.rules());
	}

	/** Twin planets (Phase 9) come through as a pair, so a client has them where the server does and like what they are there. */
	@Test
	void aClientIsToldOfTwins() {
		Universe universe = Universe.forSeed(424_242L, 1.5, 1, SystemGenerator.RULES_CURRENT);
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		UniversePayload.CODEC.encode(buf, new UniversePayload(universe));
		Universe rebuilt = UniversePayload.CODEC.decode(buf).universe();
		assertEquals(0, buf.readableBytes());
		assertEquals(universe.bodies(), rebuilt.bodies());
		List<BodySpec> twins = rebuilt.bodies().stream().filter(BodySpec::isTwin).toList();
		assertEquals(2, twins.size());

		for (BodySpec twin : twins) {
			assertEquals(universe.traits(twin), rebuilt.traits(twin));
			Vector3d here = new Vector3d(), there = new Vector3d();
			universe.stateOf(twin, 1_234_567, here, null);
			rebuilt.stateOf(twin, 1_234_567, there, null);
			assertEquals(here, there);
			assertEquals(SolarTime.dayLength(universe, twin), SolarTime.dayLength(rebuilt, twin));
		}
	}
}
