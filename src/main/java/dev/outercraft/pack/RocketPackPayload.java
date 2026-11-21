package dev.outercraft.pack;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent by a client when its player presses or lets go of the rocket pack's brake. The server already
 * knows the other keys (every client tells it which movement keys are down), and burns fuel by them.
 */
public record RocketPackPayload(boolean brake) implements CustomPacketPayload {
	public static final Type<RocketPackPayload> TYPE = new Type<>(OuterCraft.id("rocket_pack"));

	public static final StreamCodec<FriendlyByteBuf, RocketPackPayload> CODEC = StreamCodec.ofMember(
			(payload, buf) -> buf.writeBoolean(payload.brake()), buf -> new RocketPackPayload(buf.readBoolean()));

	@Override
	public Type<RocketPackPayload> type() {
		return TYPE;
	}
}
