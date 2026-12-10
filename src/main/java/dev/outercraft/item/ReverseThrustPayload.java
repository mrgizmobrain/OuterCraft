package dev.outercraft.item;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/** Sent by a client when its player starts or stops firing a Thruster in reverse (see {@link ReverseThrust}). */
public record ReverseThrustPayload(boolean on) implements CustomPacketPayload {
	public static final Type<ReverseThrustPayload> TYPE = new Type<>(OuterCraft.id("reverse_thrust"));

	public static final StreamCodec<FriendlyByteBuf, ReverseThrustPayload> CODEC = StreamCodec.ofMember(
			(payload, buf) -> buf.writeBoolean(payload.on()), buf -> new ReverseThrustPayload(buf.readBoolean()));

	@Override
	public Type<ReverseThrustPayload> type() {
		return TYPE;
	}
}
