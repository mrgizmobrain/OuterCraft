package dev.outercraft.handoff;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent by a client the moment its player crosses between a star system and interstellar space (Phase 7c; see
 * {@link dev.outercraft.universe.Interstellar}): "I have moved myself out of my system, or into this one, here". As
 * with {@link HandoffPayload}, the client moves first and the server checks.
 *
 * @param toSystem the system gone into; -1 for out into interstellar space
 */
public record InterstellarPayload(int toSystem, double x, double y, double z, double vx, double vy, double vz) implements CustomPacketPayload {
	public static final Type<InterstellarPayload> TYPE = new Type<>(OuterCraft.id("interstellar"));

	public static final StreamCodec<FriendlyByteBuf, InterstellarPayload> CODEC = StreamCodec.ofMember(InterstellarPayload::write, InterstellarPayload::new);

	public static final int OUT = -1;

	private InterstellarPayload(FriendlyByteBuf buf) {
		this(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeVarInt(toSystem);
		buf.writeDouble(x).writeDouble(y).writeDouble(z);
		buf.writeDouble(vx).writeDouble(vy).writeDouble(vz);
	}

	@Override
	public Type<InterstellarPayload> type() {
		return TYPE;
	}
}
