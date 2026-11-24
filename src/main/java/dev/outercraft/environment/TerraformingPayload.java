package dev.outercraft.environment;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * How much has grown on bodies being terraformed, in trees' worth by body index ({@link Terraforming}):
 * all of it on joining, then whichever bodies changed, once a second at most.
 */
public record TerraformingPayload(Map<Integer, Double> grown) implements CustomPacketPayload {
	public static final Type<TerraformingPayload> TYPE = new Type<>(OuterCraft.id("terraforming"));

	public static final StreamCodec<FriendlyByteBuf, TerraformingPayload> CODEC = ByteBufCodecs.<FriendlyByteBuf, Integer, Double, Map<Integer, Double>>map(HashMap::new,
			ByteBufCodecs.VAR_INT, ByteBufCodecs.DOUBLE).map(TerraformingPayload::new, TerraformingPayload::grown);

	@Override
	public Type<TerraformingPayload> type() {
		return TYPE;
	}
}
