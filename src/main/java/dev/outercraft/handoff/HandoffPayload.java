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
 * <p>Riding something they steer (a boat), it is the vehicle that crosses, with everyone on it: then
 * the position and speed are the vehicle's, with its own yaw, and the yaw and pitch the player's.
 *
 * @param toBody index of the body whose frame the player moved to
 * @param toFrame {@link dev.outercraft.universe.Frame#id()} of the frame the player moved to
 * @param vehicle whether it is the vehicle the player steers that has crossed
 */
public record HandoffPayload(int toBody, int toFrame, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch, boolean vehicle,
		float vehicleYaw) implements CustomPacketPayload {
	public static final Type<HandoffPayload> TYPE = new Type<>(OuterCraft.id("handoff"));

	public static final StreamCodec<FriendlyByteBuf, HandoffPayload> CODEC = StreamCodec.ofMember(HandoffPayload::write, HandoffPayload::new);

	/** A player crossing on their own. */
	public HandoffPayload(int toBody, int toFrame, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) {
		this(toBody, toFrame, x, y, z, vx, vy, vz, yaw, pitch, false, 0);
	}

	private HandoffPayload(FriendlyByteBuf buf) {
		this(buf.readVarInt(), buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat(), buf.readFloat(),
				buf.readBoolean(), buf.readFloat());
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeVarInt(toBody);
		buf.writeVarInt(toFrame);
		buf.writeDouble(x).writeDouble(y).writeDouble(z);
		buf.writeDouble(vx).writeDouble(vy).writeDouble(vz);
		buf.writeFloat(yaw).writeFloat(pitch);
		buf.writeBoolean(vehicle);
		buf.writeFloat(vehicleYaw);
	}

	@Override
	public Type<HandoffPayload> type() {
		return TYPE;
	}
}
