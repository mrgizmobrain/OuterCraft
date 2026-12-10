package dev.outercraft.client.handoff;

import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

import dev.outercraft.handoff.InterstellarPayload;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * The client's side of crossing between a star system and interstellar space (Phase 7c; see {@link Interstellar}).
 *
 * <p>Past its system's edge, its player moves itself out to just where that is out there; out there, far enough into the
 * sphere round a star's place, into its system, once the server has told it what that system is. Out there is full size
 * and laid out in space's axes (Phase 7c.2), so place, view, heading and speed all carry straight over: what one sees
 * goes on just as it was, and getting between the stars is up to one's Thruster or rocket pack, and their fuel. Then the
 * server is told, and checks ({@link dev.outercraft.handoff.InterstellarService}).
 */
public final class ClientInterstellar {
	/** For tests: the last crossing, "out" or the system gone into, and when. */
	public static volatile String lastCrossing = "";
	public static volatile long lastCrossingMillis;

	private ClientInterstellar() {
	}

	/** Called at the end of every client tick, after the player has moved. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;

		if (player == null || level == null || !UniverseDimension.is(level) || !dev.outercraft.client.render.DistantBodies.knowsUniverse() || player.isPassenger()) {
			return;
		}

		Universe home = Universe.layout();
		Interstellar map = Interstellar.of(home);
		double x = player.getX(), y = player.getY(), z = player.getZ();

		if (Interstellar.isIn(x, z)) {
			int system = map.within(x, y, z);
			Universe there = system < 0 ? null : home.systemFor(system);

			// Not yet told what it is: on through the sphere until it is.
			if (there != null) {
				Vector3d from = new Vector3d(x, y, z).sub(map.place(system, new Vector3d()));
				cross(minecraft, player, level, system, Interstellar.into(there.star(), from, new Vector3d()));
			}

			return;
		}

		Frame frame = dev.outercraft.client.ClientSystem.current().frameAt(x, z);

		if (frame != null && Interstellar.pastEdge(frame, x, y, z)) {
			Vector3d out = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
			cross(minecraft, player, level, InterstellarPayload.OUT, map.outOf(frame.body().system(), out, new Vector3d()));
		}
	}

	private static void cross(Minecraft minecraft, LocalPlayer player, ClientLevel level, int system, Vector3d to) {
		var v = player.getDeltaMovement();
		player.snapTo(to.x, to.y, to.z, player.getYRot(), player.getXRot());
		player.setDeltaMovement(v);
		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		ClientPlayNetworking.send(new InterstellarPayload(system, to.x, to.y, to.z, v.x, v.y, v.z));
		lastCrossing = system == InterstellarPayload.OUT ? "out" : Integer.toString(system);
		lastCrossingMillis = System.currentTimeMillis();
		dev.outercraft.client.ClientSystem.tick(minecraft);
	}
}
