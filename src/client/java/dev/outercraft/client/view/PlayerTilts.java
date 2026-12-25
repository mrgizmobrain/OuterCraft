package dev.outercraft.client.view;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import dev.outercraft.WorldMemory;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.players.TiltPayload;
import dev.outercraft.universe.UniverseDimension;

/**
 * Players' tilts as this client knows them (see {@link dev.outercraft.players.Tilts}): its own, told to
 * the server as it changes; and other players', as the server tells them, which their models are
 * turned by, eased from one told tilt to the next over {@link #EASE_TICKS} so they turn smoothly. Its
 * own player's model (seen in third person) is turned by its own tilt.
 */
public final class PlayerTilts {
	/** Other players' tilts, by their entity id: the one shown when the last was told, the last told, and when (game time). */
	private static final Map<Integer, Seen> OTHERS = new ConcurrentHashMap<>();

	private static final class Seen {
		final Quaternionf from = new Quaternionf(), to = new Quaternionf();
		long at;
	}

	/** Another player's model turns from the tilt it was shown with to a newly told one over this many ticks (the most often it is told is every tick). */
	private static final float EASE_TICKS = 2;
	/** A told tilt this far (radians) from the one shown is not eased into but shown at once: they have passed into another frame, whose axes are turned. */
	private static final float JUMP = 1.2f;
	/** A change in the player's own tilt smaller than this (in radians) is not worth telling. */
	private static final float SMALLEST_CHANGE = 0.01f;
	/** The tilt last told, and how many ticks ago. */
	private static final Quaternionf told = new Quaternionf();
	private static int sinceTold;

	static {
		WorldMemory.ofClient(PlayerTilts::reset);
	}

	/** Told at most this often, in ticks, however fast it changes. */
	private static final int EVERY = 1;

	private PlayerTilts() {
	}

	/** Each tick: tells the server the player's own tilt if it has changed enough since it was last told. */
	public static void tick(Minecraft minecraft) {
		sinceTold++;

		if (minecraft.player == null || minecraft.level == null || !UniverseDimension.is(minecraft.level) && !NetherLayers.is(minecraft.level) || sinceTold < EVERY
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

		Minecraft minecraft = Minecraft.getInstance();
		long now = minecraft.level == null ? 0 : minecraft.level.getGameTime();
		Quaternionf told = tilt.upright() ? new Quaternionf() : new Quaternionf(tilt.x(), tilt.y(), tilt.z(), tilt.w()).normalize();
		Seen seen = OTHERS.get(tilt.entity());

		if (seen == null) {
			if (tilt.upright()) {
				return;
			}

			seen = new Seen();
			seen.from.set(told);
			OTHERS.put(tilt.entity(), seen);
		} else {
			Quaternionf shown = shown(seen, now, 0, new Quaternionf());
			seen.from.set(angleBetween(shown, told) > JUMP ? told : shown);
		}

		seen.to.set(told);
		seen.at = now;
	}

	/** The tilt shown for one told so, at a game time and a part of a tick past it. */
	private static Quaternionf shown(Seen seen, long now, float partialTick, Quaternionf out) {
		float t = Math.clamp((now - seen.at + partialTick) / EASE_TICKS, 0, 1);
		return seen.from.slerp(seen.to, t, out);
	}

	/** The angle between two tilts, in radians. */
	private static float angleBetween(Quaternionf a, Quaternionf b) {
		return 2 * (float) Math.acos(Math.min(1, Math.abs(a.dot(b))));
	}

	/** The tilt a player's model is turned by (by their entity id), or null if they are upright. */
	public static @Nullable Quaternionf of(int entity, float partialTick) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.player != null && entity == minecraft.player.getId()) {
			return PlayerOrientation.isUpright() ? null : PlayerOrientation.at(partialTick, new Quaternionf());
		}

		Seen seen = OTHERS.get(entity);

		if (seen == null || minecraft.level == null) {
			return null;
		}

		Quaternionf shown = shown(seen, minecraft.level.getGameTime(), partialTick, new Quaternionf());

		if (shown.x == 0 && shown.y == 0 && shown.z == 0 || seen.to.x == 0 && seen.to.y == 0 && seen.to.z == 0 && angleBetween(shown, seen.to) < 1e-4f) {
			return null;
		}

		return shown;
	}

	/** For tests: another player's tilt as last told, or null if they are upright. */
	public static @Nullable Quaternionf other(int entity) {
		Seen seen = OTHERS.get(entity);
		return seen == null || seen.to.x == 0 && seen.to.y == 0 && seen.to.z == 0 ? null : new Quaternionf(seen.to);
	}

	/** Left the world. */
	private static void reset() {
		OTHERS.clear();
		told.identity();
		sinceTold = 0;
	}
}
