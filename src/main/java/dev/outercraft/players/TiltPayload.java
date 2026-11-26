package dev.outercraft.players;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * A player's tilt (see {@link Tilts}): the turn from their frame's axes to their own, as a quaternion.
 * Sent by a client for its own player, and by the server for another player ({@code entity} their id;
 * -1 from a client, which can only speak for itself).
 */
public record TiltPayload(int entity, float x, float y, float z, float w) implements CustomPacketPayload {
	public static final Type<TiltPayload> TYPE = new Type<>(OuterCraft.id("tilt"));

	public static final StreamCodec<FriendlyByteBuf, TiltPayload> CODEC = StreamCodec.of((buf, tilt) -> {
		buf.writeVarInt(tilt.entity() + 1);
		buf.writeFloat(tilt.x());
		buf.writeFloat(tilt.y());
		buf.writeFloat(tilt.z());
		buf.writeFloat(tilt.w());
	}, buf -> new TiltPayload(buf.readVarInt() - 1, buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat()));

	/** Whether it is a turn at all: four finite numbers making (about) a unit quaternion. */
	public boolean valid() {
		float length = x * x + y * y + z * z + w * w;
		return Float.isFinite(length) && Math.abs(length - 1) < 0.01f;
	}

	/** Whether it is no turn: the player upright in their frame. */
	public boolean upright() {
		return x == 0 && y == 0 && z == 0;
	}

	@Override
	public Type<TiltPayload> type() {
		return TYPE;
	}
}
