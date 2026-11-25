package dev.outercraft.lod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * What is shown of a body's changed ground on its far model (see {@link FarGround}): the body's index,
 * and the changed tiles as {@link BodyLod#patched} takes them (none: nothing changed, or all undone).
 */
public record FarGroundPayload(int body, int[] changes) implements CustomPacketPayload {
	public static final Type<FarGroundPayload> TYPE = new Type<>(OuterCraft.id("far_ground"));

	public static final StreamCodec<FriendlyByteBuf, FarGroundPayload> CODEC = StreamCodec.of((buf, payload) -> {
		buf.writeVarInt(payload.body());
		buf.writeVarIntArray(payload.changes());
	}, buf -> new FarGroundPayload(buf.readVarInt(), buf.readVarIntArray()));

	@Override
	public Type<FarGroundPayload> type() {
		return TYPE;
	}
}
