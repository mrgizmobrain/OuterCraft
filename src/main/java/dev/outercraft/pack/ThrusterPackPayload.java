package dev.outercraft.pack;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent by a client when its player presses or lets go of the thruster pack's brake. The server already
 * knows the other keys (every client tells it which movement keys are down), and burns fuel by them.
 */
public record ThrusterPackPayload(boolean brake) implements CustomPacketPayload {
	public static final Type<ThrusterPackPayload> TYPE = new Type<>(OuterCraft.id("thruster_pack"));

	public static final StreamCodec<FriendlyByteBuf, ThrusterPackPayload> CODEC = StreamCodec.ofMember(
			(payload, buf) -> buf.writeBoolean(payload.brake()), buf -> new ThrusterPackPayload(buf.readBoolean()));

	@Override
	public Type<ThrusterPackPayload> type() {
		return TYPE;
	}
}
