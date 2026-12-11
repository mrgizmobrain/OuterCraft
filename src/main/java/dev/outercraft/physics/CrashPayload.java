package dev.outercraft.physics;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Sent by a client when its player hits something fast enough to be hurt ({@link SpacePhysics#checkCrash}):
 * players move themselves, so only their own game knows when they hit something, and how hard.
 */
public record CrashPayload(float damage) implements CustomPacketPayload {
	public static final Type<CrashPayload> TYPE = new Type<>(OuterCraft.id("crash"));

	public static final StreamCodec<FriendlyByteBuf, CrashPayload> CODEC = StreamCodec.ofMember(
			(payload, buf) -> buf.writeFloat(payload.damage()), buf -> new CrashPayload(buf.readFloat()));

	/** No crash hurts more than this (a few times enough to kill anything). */
	private static final float MOST = 1000;

	@Override
	public Type<CrashPayload> type() {
		return TYPE;
	}

	/** On the server: hurts the player, if they are somewhere a crash can happen. */
	public static void onCrash(ServerPlayer player, CrashPayload payload) {
		if (!UniverseDimension.is(player.level()) || !(payload.damage() > 0)) {
			return;
		}

		Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());

		if (frame != null && !frame.isSpace()) {
			player.hurtServer(player.level(), player.damageSources().flyIntoWall(), Math.min(payload.damage(), MOST));
		}
	}
}
