package dev.outercraft.universe;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/** How far the universe's time is ahead of the game's tick counter; sent on joining and whenever the system is fast-forwarded. */
public record UniverseClockPayload(long skipped) implements CustomPacketPayload {
	public static final Type<UniverseClockPayload> TYPE = new Type<>(OuterCraft.id("universe_clock"));

	public static final StreamCodec<FriendlyByteBuf, UniverseClockPayload> CODEC = StreamCodec.ofMember(
			(payload, buf) -> buf.writeVarLong(payload.skipped()), buf -> new UniverseClockPayload(buf.readVarLong()));

	@Override
	public Type<UniverseClockPayload> type() {
		return TYPE;
	}
}
