package dev.outercraft.players;

import java.util.function.BiConsumer;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import dev.outercraft.OuterCraft;

/** Sent by a client as its player joins and whenever they change it: whether they have planets drawn as balls ({@link RoundPlayers}). */
public record RoundPayload(boolean round) implements CustomPacketPayload {
	public static final Type<RoundPayload> TYPE = new Type<>(OuterCraft.id("round"));
	public static final StreamCodec<FriendlyByteBuf, RoundPayload> CODEC = StreamCodec.of((buf, payload) -> buf.writeBoolean(payload.round()), buf -> new RoundPayload(buf.readBoolean()));

	static void register(BiConsumer<ServerPlayer, RoundPayload> heard) {
		PayloadTypeRegistry.serverboundPlay().register(TYPE, CODEC);
		ServerPlayNetworking.registerGlobalReceiver(TYPE, (payload, context) -> heard.accept(context.player(), payload));
	}

	@Override
	public Type<RoundPayload> type() {
		return TYPE;
	}
}
