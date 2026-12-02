package dev.outercraft.lod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * What some chunks of planets' faces really look like from afar (see {@link RealGround}): for each,
 * its position ({@link net.minecraft.world.level.ChunkPos#pack}) and its summary.
 */
public record RealGroundPayload(long[] chunks, int[][] summaries) implements CustomPacketPayload {
	public static final Type<RealGroundPayload> TYPE = new Type<>(OuterCraft.id("real_ground"));

	public static final StreamCodec<FriendlyByteBuf, RealGroundPayload> CODEC = StreamCodec.of((buf, payload) -> {
		buf.writeVarInt(payload.chunks().length);

		for (int k = 0; k < payload.chunks().length; k++) {
			buf.writeLong(payload.chunks()[k]);
			int[] summary = payload.summaries()[k];

			// Small numbers, some below zero (heights under the nominal surface).
			for (int value : summary) {
				buf.writeVarInt(value << 1 ^ value >> 31);
			}
		}
	}, buf -> {
		int count = buf.readVarInt();
		long[] chunks = new long[count];
		int[][] summaries = new int[count][];

		for (int k = 0; k < count; k++) {
			chunks[k] = buf.readLong();
			int[] summary = new int[RealGround.SIZE];

			for (int v = 0; v < summary.length; v++) {
				int coded = buf.readVarInt();
				summary[v] = coded >>> 1 ^ -(coded & 1);
			}

			summaries[k] = summary;
		}

		return new RealGroundPayload(chunks, summaries);
	});

	@Override
	public Type<RealGroundPayload> type() {
		return TYPE;
	}
}
