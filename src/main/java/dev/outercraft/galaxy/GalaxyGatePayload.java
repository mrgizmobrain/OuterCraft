package dev.outercraft.galaxy;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * What a client in home's End is told of the galaxies round it (Phase 7f): the seed their places and shapes come from,
 * and whether the ways into them are open yet. Sent as one comes into home's End and every few seconds while there.
 */
public record GalaxyGatePayload(long shapeSeed, boolean open) implements CustomPacketPayload {
	public static final Type<GalaxyGatePayload> TYPE = new Type<>(OuterCraft.id("galaxy_gate"));

	public static final StreamCodec<FriendlyByteBuf, GalaxyGatePayload> CODEC = StreamCodec.ofMember((payload, buf) -> {
		buf.writeLong(payload.shapeSeed());
		buf.writeBoolean(payload.open());
	}, buf -> new GalaxyGatePayload(buf.readLong(), buf.readBoolean()));

	@Override
	public Type<GalaxyGatePayload> type() {
		return TYPE;
	}
}
