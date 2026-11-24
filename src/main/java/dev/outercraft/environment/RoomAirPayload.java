package dev.outercraft.environment;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/** The air of the sealed room round a player (see {@link SealedRooms}): an {@code Air}'s ordinal, or -1 for none of a room's. */
public record RoomAirPayload(int air) implements CustomPacketPayload {
	public static final Type<RoomAirPayload> TYPE = new Type<>(OuterCraft.id("room_air"));

	public static final StreamCodec<FriendlyByteBuf, RoomAirPayload> CODEC = ByteBufCodecs.VAR_INT.<FriendlyByteBuf>cast().map(RoomAirPayload::new, RoomAirPayload::air);

	@Override
	public Type<RoomAirPayload> type() {
		return TYPE;
	}
}
