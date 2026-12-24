package dev.outercraft.client.compat.iris;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.compat.shaderpacks.PackTurn;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.UniverseDimension;

/**
 * The world's axes, and where the camera is in them, as a shader pack is given them (see {@link PackTurn}, which works
 * them out): on the ground the camera's map's, in space turned so that the star stands high, and the last frame's
 * always carried over into this one's. Worked out once as Iris begins a frame ({@link #newFrame}); Iris's values that
 * are in the world's axes are then turned as they are handed to the pack (see the mixins of {@code mixin/iris}). What
 * draws the world keeps to the map's own axes.
 */
public final class PackAxes {
	private static final PackTurn TURN = new PackTurn();
	/** Whether the camera is in the universe; elsewhere everything is left as Iris has it. */
	private static boolean active;

	private PackAxes() {
	}

	/** Iris begins a frame, its camera set. */
	public static void newFrame() {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			active = false;
			TURN.start();
			return;
		}

		active = true;
		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Vector3d at = new Vector3d(camera.x, camera.y, camera.z);
		Vector3f star = ClientSky.starDirection();
		Vector3d toStar = star == null ? null : new Vector3d(star);
		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		double now = System.nanoTime() / 1e9;

		if (frame == null || !frame.isFace()) {
			TURN.inSpace(at, toStar, now);
			return;
		}

		Vector3d place = frame.transform().plotToBody(at, new Vector3d());
		double share = toStar == null ? 0 : GravityField.blend(frame.body(), place.x, place.y, place.z);

		if (share <= 0) {
			TURN.onGround(at);
			return;
		}

		// Up as the time of day has it there (SolarTime.up): from the face's own, the map's y, over to straight at the star.
		Vector3d up = new Vector3d(0, 1 - share, 0).fma(share, toStar);
		TURN.climbing(at, up.lengthSquared() > 1e-9 ? up.normalize() : up.set(toStar), share, now);
	}

	/** The camera has gone from one map into another: {@code turned} is the turn between their axes, {@code here} a place in the old one and {@code there} the same in the new. */
	public static void mapChanged(Matrix3dc turned, Vector3dc here, Vector3dc there) {
		TURN.mapChanged(turned, here, there);
	}

	public static boolean active() {
		return active;
	}

	/** Whether the pack's axes are other than the camera's map's this frame. */
	public static boolean turned() {
		return active && TURN.turned();
	}

	private static Matrix4f asFloats(Matrix3dc turn) {
		return new Matrix4f((float) turn.m00(), (float) turn.m01(), (float) turn.m02(), 0, (float) turn.m10(), (float) turn.m11(), (float) turn.m12(), 0,
				(float) turn.m20(), (float) turn.m21(), (float) turn.m22(), 0, 0, 0, 0, 1);
	}

	/** A view of places from the camera (or shadow camera) in the map's axes, as a view of them in the pack's. */
	public static Matrix4fc view(Matrix4fc ofMap) {
		return turned() ? new Matrix4f(ofMap).mul(asFloats(TURN.turn()).transpose()) : ofMap;
	}

	/** From axes that stay the same whichever map the camera is in to the pack's (see {@link PackTurn#fromSteady}), and a count of its changes. */
	static Matrix4f fromSteady() {
		return asFloats(TURN.fromSteady(new Matrix3d()));
	}

	static int version() {
		return active ? TURN.version() : -1;
	}

	/** Which way is up in the pack's world, in the map's axes. */
	static Vector3d up() {
		return turned() ? TURN.up(new Vector3d()) : new Vector3d(0, 1, 0);
	}

	/** Which way is up at the camera ({@link IrisSky#up}), in the pack's axes: its y, but near an edge. */
	public static Vector3f upAtCamera() {
		if (!active) {
			return new Vector3f(0, 1, 0);
		}

		Vector3d up = direction(new Vector3d(IrisSky.up()));
		return new Vector3f((float) up.x, (float) up.y, (float) up.z);
	}

	/** A direction (or a distance) in the map's axes, in the pack's. */
	public static Vector3d direction(Vector3d inMap) {
		return turned() ? TURN.turn().transform(inMap, new Vector3d()) : inMap;
	}

	/** A place in the map, in the pack's world (as {@link #camera}, but not less any steps). */
	public static Vector3d place(Vector3d inMap) {
		return turned() ? TURN.place(inMap, new Vector3d()) : inMap;
	}

	/**
	 * Where the pack is told the camera is, less whole steps to keep the numbers fine; and the last frame's. (The whole blocks it is told, too, which
	 * Iris itself gives with nothing taken off: the universe lies 21 million blocks out, farther than Complementary holds its colored light to work
	 * at, and with that light on it wrote so across the picture; seen on 2026-12-24.)
	 */
	public static Vector3d camera() {
		return TURN.camera().add(TURN.shift(), new Vector3d());
	}

	public static Vector3d cameraBefore() {
		return TURN.cameraBefore().add(TURN.shift(), new Vector3d());
	}
}
