package dev.outercraft.client;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * The star system this client is in (Phase 7b): the one whose plots the camera is in, from the systems the server has
 * sent ({@link Universe#register}). What is drawn (the bodies, the belt, the star and its light, the galaxy's sky as
 * seen from there) is this system's. Kept apart from {@link Universe#layout()}, which is always the home system, so
 * that in single player the server, which shares it, is not moved along with the client.
 *
 * <p>Out between the stars (Phase 7c, {@link Interstellar}), past every star's sphere, it is no system's:
 * {@link #interstellar()}, and {@link #current()} stays the last one's, of which nothing is drawn there. In a star's
 * sphere it is that star's system (Phase 7c.3).
 *
 * <p>Worked out on the client's thread each tick; read from anywhere.
 */
public final class ClientSystem {
	private static volatile @Nullable Universe here;
	private static volatile boolean between;

	static {
		WorldMemory.ofClient(() -> {
			here = null;
			between = false;
		});
	}

	private ClientSystem() {
	}

	/** The system the client is in: home's until it is somewhere else it has been sent. */
	public static Universe current() {
		Universe home = Universe.layout(), known = here;

		// Another world's, from before.
		return known != null && known.systemFor(0) == home ? known : home;
	}

	/** Whether the camera is out between the stars. */
	public static boolean interstellar() {
		return between;
	}

	/** Whether a place is out between the stars, past every star's sphere, in the universe (a camera's, this frame). */
	public static boolean interstellarAt(Vec3 at) {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.level != null && UniverseDimension.is(minecraft.level) && Interstellar.isIn(at.x, at.y, at.z)
				&& Interstellar.of(Universe.layout()).within(at.x, at.y, at.z) < 0;
	}

	/**
	 * Where a camera is in the galaxy (parsecs, the galaxy's axes): between the stars (in a star's sphere
	 * or not), its place; in a planet's or moon's space or on its ground, as far from its star as it is.
	 */
	public static Vector3d inGalaxy(Vec3 camera, Vector3d into) {
		if (Interstellar.isIn(camera.x, camera.y, camera.z)) {
			return Interstellar.of(Universe.layout()).galaxyAt(camera.x, camera.y, camera.z, into);
		}

		// In a system: as far from its star as the camera is, as the system is out there (Phase 7c.2), so that
		// crossing its edge the place goes on smoothly.
		Universe system = current();
		system.starSystem().position(into);
		Minecraft minecraft = Minecraft.getInstance();
		Galaxy galaxy = Galaxy.of(system);
		Frame frame = system.frameAt(camera.x, camera.y, camera.z);

		if (frame == null || galaxy == null || minecraft.level == null) {
			return into;
		}

		double t = UniverseClock.time(minecraft.level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vector3d fromStar = frame.plotToSpace(new Vector3d(camera.x, camera.y, camera.z), t, new Vector3d());

		if (!frame.body().isStar()) {
			Vector3d body = new Vector3d();
			system.stateOf(frame.body(), t, body, null);
			fromStar.add(body);
		}

		fromStar.div(Interstellar.of(Universe.layout()).blocksPerParsec());
		return into.add(galaxy.toSpace().transformTranspose(fromStar));
	}

	/**
	 * Where a camera is between the stars, in the world (Phase 7c.3): out between the stars, there; in a
	 * planet's or moon's space or on its ground, as far from its system's star's place there as it is from the star.
	 * Null where that is not known.
	 */
	public static @Nullable Vector3d betweenStars(Vec3 camera, Vector3d into) {
		if (Interstellar.isIn(camera.x, camera.y, camera.z)) {
			return into.set(camera.x, camera.y, camera.z);
		}

		Universe system = current();
		Minecraft minecraft = Minecraft.getInstance();
		Frame frame = system.frameAt(camera.x, camera.y, camera.z);
		Interstellar map = Interstellar.of(Universe.layout());

		if (frame == null || minecraft.level == null || !map.reachable(system.system())) {
			return null;
		}

		double t = UniverseClock.time(minecraft.level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		frame.plotToSpace(new Vector3d(camera.x, camera.y, camera.z), t, into);

		if (!frame.body().isStar()) {
			Vector3d body = new Vector3d();
			system.stateOf(frame.body(), t, body, null);
			into.add(body);
		}

		return into.add(map.place(system.system()));
	}

	/** Works out where the camera is. Client thread, each tick. */
	public static void tick(Minecraft minecraft) {
		Entity camera = minecraft.getCameraEntity() != null ? minecraft.getCameraEntity() : minecraft.player;

		if (camera == null || minecraft.level == null) {
			here = null;
			between = false;
			return;
		}

		Universe home = Universe.layout();
		Frame frame = home.frameAt(camera.getX(), camera.getY(), camera.getZ());
		between = UniverseDimension.is(minecraft.level) && Interstellar.isIn(camera.getX(), camera.getY(), camera.getZ()) && frame == null;

		if (frame != null) {
			Universe in = home.systemFor(frame.body().system());

			if (in != null) {
				here = in;
			}
		}
	}
}
