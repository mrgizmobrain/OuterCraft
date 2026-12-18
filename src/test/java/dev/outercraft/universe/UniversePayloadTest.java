package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.netty.buffer.Unpooled;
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
}
