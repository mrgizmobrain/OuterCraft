package dev.outercraft.client.view;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import dev.outercraft.players.TiltPayload;
import dev.outercraft.universe.UniverseDimension;

/**
 * Players' tilts as this client knows them (see {@link dev.outercraft.players.Tilts}): its own, told to
 * the server as it changes; and other players', as the server tells them, which their models are
 * turned by. Its own player's model (seen in third person) is turned by its own tilt.
 */
public final class PlayerTilts {
	/** Other players' tilts, by their entity id. */
	private static final Map<Integer, Quaternionf> OTHERS = new ConcurrentHashMap<>();
	/** A change in the player's own tilt smaller than this (in radians) is not worth telling. */
	private static final float SMALLEST_CHANGE = 0.01f;
	/** The tilt last told, and how many ticks ago. */
	private static final Quaternionf told = new Quaternionf();
	private static int sinceTold;
	/** Told at most this often, in ticks, however fast it changes. */
	private static final int EVERY = 2;

	private PlayerTilts() {
	}

	/** Each tick: tells the server the player's own tilt if it has changed enough since it was last told. */
	public static void tick(Minecraft minecraft) {
		sinceTold++;

		if (minecraft.player == null || minecraft.level == null || !UniverseDimension.is(minecraft.level) || sinceTold < EVERY
				|| !ClientPlayNetworking.canSend(TiltPayload.TYPE)) {
			return;
		}

		Quaternionf tilt = PlayerOrientation.tilt(new Quaternionf());
		boolean upright = tilt.x == 0 && tilt.y == 0 && tilt.z == 0;
		boolean wasUpright = told.x == 0 && told.y == 0 && told.z == 0;

		if (upright == wasUpright && (upright || Math.abs(tilt.dot(told)) > Math.cos(SMALLEST_CHANGE / 2))) {
			return;
		}

		told.set(tilt);
		sinceTold = 0;
		ClientPlayNetworking.send(new TiltPayload(-1, tilt.x, tilt.y, tilt.z, tilt.w));
	}

	/** The server tells another player's tilt. */
	public static void heard(TiltPayload tilt) {
		if (!tilt.valid()) {
			return;
		}

		if (tilt.upright()) {
			OTHERS.remove(tilt.entity());
		} else {
			OTHERS.put(tilt.entity(), new Quaternionf(tilt.x(), tilt.y(), tilt.z(), tilt.w()));
		}
	}

	/** The tilt a player's model is turned by (by their entity id), or null if they are upright. */
	public static @Nullable Quaternionf of(int entity, float partialTick) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.player != null && entity == minecraft.player.getId()) {
			return PlayerOrientation.isUpright() ? null : PlayerOrientation.at(partialTick, new Quaternionf());
		}

		return OTHERS.get(entity);
	}

	/** For tests: another player's tilt as told, or null. */
	public static @Nullable Quaternionf other(int entity) {
		return OTHERS.get(entity);
	}

	/** Left the world. */
	public static void reset() {
		OTHERS.clear();
		told.identity();
		sinceTold = 0;
	}
}
