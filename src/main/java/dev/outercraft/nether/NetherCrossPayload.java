package dev.outercraft.nether;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent by a client the moment its player moves from one of the Nether's layers into another
 * ({@link NetherLayers}): "I have moved myself into this layer, here". The client moves first so there is
 * no stutter; the server then checks it, as with a planet's faces.
 *
 * @param to {@link NetherLayers.Layer#ordinal()} of the layer moved into
 */
public record NetherCrossPayload(int to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) implements CustomPacketPayload {
	public static final Type<NetherCrossPayload> TYPE = new Type<>(OuterCraft.id("nether_cross"));

	public static final StreamCodec<FriendlyByteBuf, NetherCrossPayload> CODEC = StreamCodec.ofMember(NetherCrossPayload::write, NetherCrossPayload::new);

	private NetherCrossPayload(FriendlyByteBuf buf) {
		this(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat(), buf.readFloat());
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeVarInt(to);
		buf.writeDouble(x).writeDouble(y).writeDouble(z);
		buf.writeDouble(vx).writeDouble(vy).writeDouble(vz);
		buf.writeFloat(yaw).writeFloat(pitch);
	}

	@Override
	public Type<NetherCrossPayload> type() {
		return TYPE;
	}
}
