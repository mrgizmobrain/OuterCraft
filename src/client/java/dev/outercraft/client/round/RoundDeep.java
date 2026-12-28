package dev.outercraft.client.round;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.handoff.Footing;
import dev.outercraft.math.CubeFace;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.universe.Frame;

/**
 * Going down past the boundary between two faces, in the rock, on a planet drawn as a ball. A tunnel goes on level under the next face; but a
 * shaft has nowhere to go: on a ball each layer is smaller than the one above, so on the way down the walls by an edge closed in on the player,
 * who was squeezed out to and fro between them (found on 2026-12-27). So they stay in the column they dig, and see all as it is, not as a
 * ball, as they do down by the hollow core; down there it looks much the same. Back over the boundary, or out of the rock, the planet
 * is a ball again.
 */
public final class RoundDeep {
	/** Only with this much rock over the boundary, in blocks: nearer the edge one is about to come out on the next face. */
	private static final double ROCK = 4;
	/** This far back inside their own face, in blocks, it is over. */
	private static final double BACK = 2;
	/** It is by going down if they have come no farther toward the edge than this share of how far down, since they last stood. */
	private static final double DOWN = 0.5;
	/** How long the picture takes from the one to the other, in seconds. */
	private static final double TIME = 0.3;

	private static boolean deep;
	private static double share;
	private static long shareAt;
	private static @Nullable Frame stoodIn;
	private static Vec3 stoodAt = Vec3.ZERO;

	static {
		WorldMemory.ofClient(() -> {
			deep = false;
			share = 0;
			stoodIn = null;
		});
	}

	private RoundDeep() {
	}

	/** Whether the player is down there now. */
	public static boolean is() {
		return deep;
	}

	/** How much of the ball there is for that, for this frame: 1 all, 0 none. */
	static double ball() {
		long now = Util.getNanos();
		double step = Math.clamp((now - shareAt) / 1e9 / TIME, 0, 1);
		share = Math.clamp(share + (deep ? step : -step), 0, 1);
		shareAt = now;
		return 1 - share * share * (3 - 2 * share);
	}

	/** Each tick, before they are looked at for having gone over an edge: whether they have come back up, or out. */
	public static void tick(LocalPlayer player, ClientLevel level, Frame frame) {
		if (!deep) {
			return;
		}

		if (!RoundView.isOn() || !frame.isFace()) {
			deep = false;
			return;
		}

		Vector3d at = local(frame, player.position());
		double inside = at.y - Math.max(Math.abs(at.x), Math.abs(at.z));
		deep = inside < BACK && (inside < 0 || Footing.underground(level, frame, nearest(frame, at), player.getX(), player.getY(), player.getZ()));
	}

	/** Whether someone who has just come past the boundary with another face has done so by going down, deep in the rock. Then they stay. */
	public static boolean begins(LocalPlayer player, Frame frame) {
		return begins(player, frame, local(frame, player.position()));
	}

	/** The same for one about to come to a place, given in the axes of their map from the body's middle, where the walls begin to close in on them. */
	static boolean begins(LocalPlayer player, Frame frame, Vector3d at) {
		CubeFace to = nearest(frame, at);
		Vector3d from = local(frame, frame.equals(stoodIn) ? stoodAt : new Vec3(player.xo, player.yo, player.zo));
		Vector3d toward = frame.face().bodyToLocal().apply(new Vector3d(to.normalX(), to.normalY(), to.normalZ()), new Vector3d());
		double down = from.y - at.y;
		deep = down > 0.05 && new Vector3d(at).sub(from).dot(toward) < DOWN * down && RoundPictures.spot(frame.body(), frame.face(), at).width() - at.y >= ROCK
				&& Footing.underground(player.level(), frame, to, player.getX(), player.getY(), player.getZ());
		return deep;
	}

	/** After that: where they stand, if they do. */
	public static void stands(LocalPlayer player, Frame frame) {
		if (player.onGround()) {
			stoodIn = frame;
			stoodAt = player.position();
		}
	}

	private static CubeFace nearest(Frame frame, Vector3d at) {
		Vector3d way = Math.abs(at.x) >= Math.abs(at.z) ? new Vector3d(Math.signum(at.x), 0, 0) : new Vector3d(0, 0, Math.signum(at.z));
		frame.face().localToBody().apply(way, way);
		return CubeFace.owner(way.x, way.y, way.z);
	}

	private static Vector3d local(Frame frame, Vec3 at) {
		return new Vector3d(at.x - frame.transform().originX(), at.y - frame.transform().originY(), at.z - frame.transform().originZ());
	}
}
