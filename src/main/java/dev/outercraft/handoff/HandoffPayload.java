package dev.outercraft.handoff;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent by a client the moment its player changes frame (crosses a cube edge, or the ceiling into or
 * out of space, or from one body's space to another's): "I have moved myself to this frame,
 * here". The client applies the move first so there is no stutter; the server then checks it.
 *
 * @param toBody index of the body whose frame the player moved to
 * @param toFrame {@link dev.outercraft.universe.Frame#id()} of the frame the player moved to
 */
public record HandoffPayload(int toBody, int toFrame, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) implements CustomPacketPayload {
	public static final Type<HandoffPayload> TYPE = new Type<>(OuterCraft.id("handoff"));

	public static final StreamCodec<FriendlyByteBuf, HandoffPayload> CODEC = StreamCodec.ofMember(HandoffPayload::write, HandoffPayload::new);

	private HandoffPayload(FriendlyByteBuf buf) {
		this(buf.readVarInt(), buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat(), buf.readFloat());
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeVarInt(toBody);
		buf.writeVarInt(toFrame);
		buf.writeDouble(x).writeDouble(y).writeDouble(z);
		buf.writeDouble(vx).writeDouble(vy).writeDouble(vz);
		buf.writeFloat(yaw).writeFloat(pitch);
	}

	@Override
	public Type<HandoffPayload> type() {
		return TYPE;
	}
}
