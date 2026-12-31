package dev.outercraft.client.round;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.AtmosphereSky;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.settings.ClientSettings.RoundWorlds;
import dev.outercraft.environment.DayLayers;
import dev.outercraft.interact.RoundAim;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.round.RoundLight;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * Planets drawn as balls (Phase 10), for whoever has them so: what this frame is drawn by. The world stays as it is, blocks on their
 * grid on the six faces of a cube; everything that draws a planet, or something on it, asks here where that goes. It is laid against
 * the map where the player's feet are ({@link RoundPicture}), so what is close by is where the game has it, and the planet turns
 * under whoever walks on it.
 */
public final class RoundView {
	/** Where planets are drawn so ({@link RoundSwitch}), as of this frame; and the one the camera is at, if that is not. */
	private static volatile RoundWorlds where = RoundWorlds.OFF;
	private static volatile @Nullable BodySpec cube;
	private static volatile @Nullable RoundView now;
	/** What is over the ground, and the daylight, go by: the same, but all of the ball also for who is down in a cave, where the ground is a cube ({@link RoundDeep}). */
	private static volatile @Nullable RoundView sky;
	/** Down there up turns at once on the way from one face to the next: how the sky was turned against that, how much of the way from there it has come, and as of when (System.nanoTime). */
	private static final Quaterniond SKY_WAS = new Quaterniond();
	private static final double SKY_TURNS_IN = 0.7;
	private static double skyCome = 1;
	private static long skyAt;
	private static int changes;

	static {
		DayLayers.pictured = RoundView::ticksAt;
		RoundPlayers.onClient = player -> player == Minecraft.getInstance().player && goesAbout();
		RoundAim.onClient = (frame, feet, eyes) -> RoundPictures.of(frame, feet, eyes, where == RoundWorlds.SPACE ? RoundPictures.fromHighUp(frame.body(), feet) : RoundDeep.ball());
		WorldMemory.ofClient(() -> now = sky = null);
	}

	private final Frame frame;
	private final RoundPicture picture;
	private final Matrix3d mapToBody;
	private final Vector3d eye;
	private final Vec3 camera;
	/** Where the game has who it is seen by: near an edge a little off their feet ({@link RoundWalk#between}). */
	private Vec3 viewer = Vec3.ZERO;
	private final RoundBounds bounds;
	private final double time;
	/** Where the eye is on the ball; and where all that is not on the planet is seen from, and how it is turned for that: the same, but where only part of the ball is there. */
	private final Vector3d eyeOnBall, skyEye;
	private final Matrix3d skyTurn;
	/** Which way the star is, in the body's axes; zero at the star itself. */
	private final Vector3d sun;
	private final double height;
	private final RoundHorizon horizon;
	/** The last view of it asked for, and what is seen in that. */
	private final Matrix4f sightOf = new Matrix4f();
	private @Nullable RoundSight sight;
	private @Nullable RoundBeyond beyond;

	private RoundView(Frame frame, double time, RoundPicture picture, Matrix3d mapToBody, Vector3d eye, Vec3 camera, Vector3d sun) {
		this.frame = frame;
		this.time = time;
		this.picture = picture;
		this.mapToBody = mapToBody;
		this.eye = eye;
		this.camera = camera;
		this.sun = sun;
		this.bounds = RoundBounds.of(frame.body(), picture.shape());
		this.eyeOnBall = picture.onBall(eye);
		this.horizon = new RoundHorizon(eyeOnBall, solid());
		double amount = picture.amount(), high = height(picture.shape(), eyeOnBall.length());
		this.height = amount == 1 ? high : Mth.lerp(amount, AtmosphereSky.heightAbove(frame.body(), eye), high);
		this.skyEye = new Vector3d(eye).lerp(eyeOnBall, amount);
		this.skyTurn = amount == 1 ? new Matrix3d(picture.turn()) : new Matrix3d().rotation(new Quaterniond().slerp(new Quaterniond().setFromNormalized(picture.turn()), amount));
	}

	/** What this frame is drawn by, or null while planets are drawn as cubes and where there are none. */
	public static @Nullable RoundView now() {
		return now;
	}

	/**
	 * What everything over the ground of the planet the camera is at is seen by, its clouds too, and what its daylight goes by: null where there is
	 * no ball for that either. Going into a cave the ground becomes a cube, but the hour and the sky stay as they were (asked for on 2026-12-30: near
	 * evening, "the day of the round world turns to night when switching to cube in the cave").
	 */
	public static @Nullable RoundView sky() {
		return sky;
	}

	/** Whether planets are drawn as balls: those in the sky at least. */
	public static boolean isOn() {
		return where != RoundWorlds.OFF;
	}

	/** Whether a body is drawn as a ball now. */
	public static boolean isBall(BodySpec body) {
		return isOn() && body != cube;
	}

	/** Whether the planet the player is on is one to them; from high over it at least, and maybe not from under its ground. */
	static boolean isUnderfoot() {
		return where == RoundWorlds.SURFACE || where == RoundWorlds.ALWAYS || where == RoundWorlds.SPACE && now != null;
	}

	/** Whether they go about on it so now. */
	static boolean goesAbout() {
		RoundView view = now;
		return isUnderfoot() && !RoundDeep.is() && (where != RoundWorlds.SPACE || view != null && view.picture.amount() == 1);
	}

	/**
	 * Called each frame, once it is known where it is seen from.
	 *
	 * @param eyes how high over the viewer's feet they have their eyes, wherever the camera hangs
	 */
	public static void update(ClientLevel level, Vec3 camera, Entity viewer, float partialTicks, double eyes) {
		where = RoundSwitch.where();
		Frame frame = isOn() && UniverseDimension.is(level) && !ClientSystem.interstellarAt(camera) ? ClientSystem.current().frameAt(camera.x, camera.y, camera.z) : null;
		Vec3 feet = frame == null ? Vec3.ZERO : RoundWalk.between(viewer, partialTicks);
		RoundView before = now, seen = frame == null ? null : seen(level, frame, camera, feet, eyes, where == RoundWorlds.SURFACE ? RoundDeep.goOn() : Double.NaN);
		RoundView over = frame != null && where == RoundWorlds.SURFACE && RoundDeep.ball() < 1 ? seen(level, frame, camera, feet, eyes, 1) : seen;
		turnSky(sky, over);
		now = seen;
		sky = over;
		cube = frame != null && seen == null ? frame.body() : null;

		if (seen != null) {
			seen.viewer = viewer.getPosition(partialTicks);
		}

		if ((before == null ? null : before.bounds) != (seen == null ? null : seen.bounds)) {
			changes++;
		}

		if (goesOn(before, seen)) {
			Vector3dc ground = seen.picture.drawnFeet();
			PackTargets.mapChanged.changed(seen.mapToBall().transpose().mul(before.mapToBall()), before.drawnAt(ground), seen.drawnAt(ground));
		}

		RoundUniforms.startFrame();
	}

	/** Down in a cave the camera goes on looking the same way over an edge, and up is another: the sky, laid by that, comes to where it is then little by little. */
	private static void turnSky(@Nullable RoundView before, @Nullable RoundView now) {
		long at = Util.getNanos();
		skyCome = Math.min(skyCome + RoundDeep.seconds(at - skyAt) / SKY_TURNS_IN, 1);
		skyAt = at;

		if (now == null || !RoundDeep.is()) {
			skyCome = 1;
			return;
		}

		if (before != null && before.body() == now.body() && before.frame.isFace() && now.frame.isFace() && before.frame.face() != now.frame.face()) {
			SKY_WAS.setFromNormalized(new Matrix3d(before.skyTurn).mul(new Matrix3d(now.skyTurn).transpose()));
			skyCome = 0;
		}

		if (skyCome < 1) {
			now.skyTurn.set(new Matrix3d().rotation(new Quaterniond().slerp(SKY_WAS, 1 - smooth(skyCome))).mul(now.skyTurn));
		}
	}

	/**
	 * Whether the camera goes about on one planet drawn as a ball from the one frame to the next, over an edge or not. Shader packs that take the last picture
	 * into the next one are told how the ball has turned under it since, as they are of a change of maps elsewhere.
	 */
	private static boolean goesOn(@Nullable RoundView before, @Nullable RoundView now) {
		return before != null && now != null && before.frame.face() != null && now.frame.face() != null && before.body() == now.body();
	}

	/** Whether going from one frame of the universe to another is all told by that. */
	public static boolean goesOn(Frame from, Frame to) {
		return now != null && from.isFace() && to.isFace() && from.body() == to.body();
	}

	/** Where something on the ball is drawn, in the camera's map. */
	private Vector3d drawnAt(Vector3dc onBall) {
		Vector3d at = picture.laid().transform(new Vector3d(onBall).sub(picture.drawnFeet())).add(picture.feet()).sub(eye);
		return mapToBody.transformTranspose(at).add(camera.x, camera.y, camera.z);
	}

	/** How often things have come to be drawn elsewhere other than by going about: what was in view may not be any more. */
	public static int changes() {
		return changes;
	}

	private static @Nullable RoundView seen(ClientLevel level, Frame frame, Vec3 camera, Vec3 feetAt, double eyes, double much) {
		BodySpec body = frame.body();
		double t = UniverseClock.time(level) + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
		// (Space's axes to the map's undone, after the body's turn in space.)
		Matrix3d mapToBody = frame.fromSpace(t, new Matrix3d()).mul(body.spin().toSpace(t, new Matrix3d())).transpose();
		Vector3d eye = inBody(frame, t, camera), feet = inBody(frame, t, feetAt);
		double ball = where == RoundWorlds.SPACE ? RoundPictures.fromHighUp(body, feet) : Double.isNaN(much) ? 1 : much;
		RoundPicture picture = RoundPictures.of(frame, feet, eyes, ball);
		return picture == null ? null : new RoundView(frame, t, picture, mapToBody, eye, camera, SolarTime.sunInBody(ClientSystem.current(), body, t, new Vector3d()));
	}

	private static Vector3d inBody(Frame frame, double t, Vec3 at) {
		Vector3d place = new Vector3d(at.x, at.y, at.z);
		return frame.face() != null ? frame.transform().plotToBody(place, place) : frame.body().spin().toBody(frame.plotToSpace(place, t, place), t, place);
	}

	private static double smooth(double x) {
		x = Math.clamp(x, 0, 1);
		return x * x * (3 - 2 * x);
	}

	/** The frame the camera is in: one of the body's faces, its space, or a plot that goes round it. */
	public Frame frame() {
		return frame;
	}

	public BodySpec body() {
		return frame.body();
	}

	/** How that body is drawn, in its own coordinates. */
	public RoundPicture picture() {
		return picture;
	}

	/** Where the sections of it are drawn. */
	public RoundBounds bounds() {
		return bounds;
	}

	/**
	 * Which sides of a section's blocks can be seen as it is drawn: a bit for each of its map's axes, x, y and z, for those that face
	 * that way, then for each those that face the other way.
	 */
	public int sidesSeen(CubeFace face, int x, int y, int z) {
		if (picture.amount() < 1 || picture.upright() != null) {
			return 63;
		}

		float[] lie = bounds.sides(face, x, y, z);
		double wayX = eyeOnBall.x - lie[0], wayY = eyeOnBall.y - lie[1], wayZ = eyeOnBall.z - lie[2], away = Math.sqrt(wayX * wayX + wayY * wayY + wayZ * wayZ);
		int seen = 0;

		for (int axis = 0; axis < 3; axis++) {
			int way = RoundBounds.WAY + axis * 3;
			double toward = wayX * lie[way] + wayY * lie[way + 1] + wayZ * lie[way + 2], least = -lie[RoundBounds.REACHES + axis] - lie[RoundBounds.CHANGES + axis] * away;
			seen |= (toward > least ? 1 : 0) << axis | (-toward > least ? 8 : 0) << axis;
		}

		return seen;
	}

	/** Where the camera is on the ball, from its middle, in the body's axes and the ball's own size. */
	public Vector3dc eyeOnBall() {
		return eyeOnBall;
	}

	/** What is in view of it, by a matrix from places round the camera in its map's axes to the view's clip space. Render thread. */
	public RoundSight sight(Matrix4fc cull) {
		if (sight == null || !sightOf.equals(cull)) {
			sightOf.set(cull);
			sight = new RoundSight(this, cull);
		}

		return sight;
	}

	/** What lies beyond the edges near the camera, which is over a face. Render thread. */
	RoundBeyond beyond() {
		if (beyond == null) {
			beyond = new RoundBeyond(this);
		}

		return beyond;
	}

	/** What the planet hides from the camera. */
	public RoundHorizon horizon() {
		return horizon;
	}

	/** What the planet hides from the camera of what is over its ground: also from down in that. */
	public RoundHorizon skyline() {
		RoundShape shape = RoundPictures.shape(body());
		RoundShape.Spot spot = new RoundShape.Spot();
		Vector3d at = frame.face() == null ? shape.find(eye.x, eye.y, eye.z, spot).at : shape.find(frame.face(), eye.x, eye.y, eye.z, spot).at;
		return new RoundHorizon(at, body().hasSurface() ? Math.min(RoundHorizon.underGround(shape, PlanetTerrain.of(body()).maxDepth()), at.length() - 1) : 0);
	}

	/** The ball under all of the planet's ground, which hides what is past the horizon; none while not all of the ball is there, or where there is no ground. */
	private double solid() {
		RoundShape shape = picture.shape();
		return body().hasSurface() && picture.amount() == 1 ? RoundHorizon.underGround(shape, PlanetTerrain.of(body()).maxDepth()) : 0;
	}

	/** How far from the ball's middle what is so many blocks over the body's half-width is drawn, over the middle of a face. */
	public static double radius(RoundShape shape, double height) {
		return shape.find(CubeFace.POS_Y, 0, shape.halfWidth() + height, 0, new RoundShape.Spot()).at.length();
	}

	/** The other way round: how high, in blocks, what is this far from the middle is. */
	private static double height(RoundShape shape, double radius) {
		double low = -shape.halfWidth(), high = Math.max(radius, shape.halfWidth()) * 2;
		RoundShape.Spot spot = new RoundShape.Spot();

		for (int i = 0; i < 40; i++) {
			double middle = (low + high) / 2;

			if (shape.find(CubeFace.POS_Y, 0, shape.halfWidth() + middle, 0, spot).at.length() < radius) {
				low = middle;
			} else {
				high = middle;
			}
		}

		return (low + high) / 2;
	}

	/** How high over the body's half-width the camera is, as it looks, in blocks. */
	public double height() {
		return height;
	}

	/** Which way the star is, in the body's axes; zero at the star itself. */
	public Vector3dc sun() {
		return sun;
	}

	/** How far, 0 to 1, the planet is lit as those in the sky are, not as its ground is for who stands on it: more the higher up. */
	public double fromAfar() {
		return picture.amount() * smooth((eyeOnBall.length() / (RoundShape.BALL * body().halfWidth()) - 1.1) / 0.7);
	}

	/** Which way up is at a place of the body for the time of day there: out of the ball, and toward the star as gravity's up turns to the middle. */
	public Vector3d up(CubeFace face, Vector3dc place) {
		Vector3d up = RoundLight.up(picture.shape().find(face, place.x(), place.y(), place.z(), new RoundShape.Spot()).way, picture.amount());
		double space = GravityField.blend(body(), place.x(), place.y(), place.z());
		return space == 0 ? up : up.lerp(sun, space).normalize();
	}

	/** What time of day it looks like at a place; none of this one's business (NaN) but on the planet the camera is on. */
	private static double ticksAt(Vec3 place) {
		RoundView view = sky;

		if (view == null || view.frame.face() == null || view.sun.lengthSquared() == 0) {
			return Double.NaN;
		}

		Frame there = place.equals(view.camera) ? view.frame : ClientSystem.current().frameAt(place.x, place.y, place.z);

		if (there == null || there.face() == null || there.body() != view.body()) {
			return Double.NaN;
		}

		Vector3d at = there.transform().plotToBody(new Vector3d(place.x, place.y, place.z), new Vector3d());
		return at.lengthSquared() == 0 ? Double.NaN : RoundLight.ticks(view.up(there.face(), at), view.sun);
	}

	// ---- What is not on the planet: seen from the camera's place on the ball, and turned as that is laid. ----

	/** Turns the camera's map's axes to the same as all that is not on the planet is drawn in. */
	public Matrix3d skyTurn() {
		return new Matrix3d(mapToBody).transpose().mul(skyTurn).mul(mapToBody);
	}

	/** Where in the camera's map all that is seen from. */
	public Vec3 skyCamera() {
		Vector3d moved = mapToBody.transformTranspose(new Vector3d(skyEye).sub(eye));
		return camera.add(moved.x, moved.y, moved.z);
	}

	/** The same from the body's middle, in its own axes. */
	public Vector3dc skyEye() {
		return skyEye;
	}

	/** Turns the camera's map's axes to the ball's own, which are the body's. */
	public Matrix3d mapToBall() {
		return new Matrix3d(skyTurn).transpose().mul(mapToBody);
	}

	/** Where the ball's middle is drawn from the camera, in its map's axes. */
	public Vector3d middle() {
		return mapToBody.transformTranspose(picture.middle(new Vector3d()).sub(eye));
	}

	/** Where it is seen from, in the camera's map. */
	public Vec3 camera() {
		return camera;
	}

	/** The same in the body's own coordinates. */
	public Vector3dc eye() {
		return eye;
	}

	/** Whether a place from the camera is who it is seen by. */
	public boolean isViewer(Vector3dc place) {
		return place.distanceSquared(viewer.x - camera.x, viewer.y - camera.y, viewer.z - camera.z) < 1e-8;
	}

	/** Turns the camera's map's axes to the body's. */
	public Matrix3dc mapToBody() {
		return mapToBody;
	}

	/**
	 * Where a place in the universe's maps is from the camera, in the camera's own map's axes: also one on another face of the planet or
	 * over it. Null if it is not at the planet the camera is at, or on something that goes round that.
	 */
	public @Nullable Vector3d fromCamera(double x, double y, double z) {
		return fromCamera(null, x, y, z);
	}

	/** The face of the planet whose block this is; null for one that is not at the planet the camera is at. */
	public @Nullable CubeFace faceAt(BlockPos pos) {
		Frame there = ClientSystem.current().frameAt(pos.getX(), pos.getY(), pos.getZ());
		return there == null || there.body() != body() ? null : there.face();
	}

	/** The same for a place that is known to be in the map of a face of the planet (null: it isn't). */
	@Nullable Vector3d fromCamera(@Nullable CubeFace face, double x, double y, double z) {
		if (face != null) {
			return mapToBody.transformTranspose(inBody(body().frame(face), time, new Vec3(x, y, z)).sub(eye));
		}

		int r = body().halfWidth();

		if (frame.face() == null || Math.abs(x - frame.transform().originX()) > r || Math.abs(z - frame.transform().originZ()) > r) {
			Frame there = ClientSystem.current().frameAt(x, y, z);

			if (there == null || there.body() != body() || there.isPlot()) {
				return null;
			}

			if (!there.equals(frame)) {
				return mapToBody.transformTranspose(inBody(there, time, new Vec3(x, y, z)).sub(eye));
			}
		}

		return new Vector3d(x, y, z).sub(camera.x, camera.y, camera.z);
	}

	/**
	 * Which way something is from a place on the planet, as both are drawn, to who stands there.
	 *
	 * @param frame the face the place is on, and {@code from} where that is in the world's maps
	 * @param way that by the world's maps, and as it is drawn: both in the axes of the map the place is in
	 */
	public Vector3d asDrawn(Frame frame, Vec3 from, Vector3d way) {
		Vector3d at = inBody(frame, time, from), to = frame.transform().directionToBody(way, new Vector3d()).add(at), drawn = new Vector3d();
		Quaterniond turned = new Quaterniond();
		picture.thing(at.x, at.y, at.z, turned, drawn);
		turned.transformInverse(picture.place(to.x, to.y, to.z, to).sub(drawn));
		return frame.transform().directionToPlot(to, way);
	}

	/** Turns the axes of the map a place is in to the camera's own map's. */
	public Matrix3dc axesAt(double x, double y, double z) {
		Frame there = ClientSystem.current().frameAt(x, y, z);
		return there == null || there.equals(frame) ? new Matrix3d() : axes(there);
	}

	/** Turns a frame's map's axes to the camera's own map's. */
	public Matrix3dc axes(Frame there) {
		return frame.fromSpace(time, new Matrix3d()).mul(there.fromSpace(time, new Matrix3d()).transpose());
	}

	/** From places round the camera, in its map's axes, to places in the body. */
	public Matrix4d mapToBody(Matrix4d out) {
		return out.translation(eye).mul(new Matrix4d(mapToBody));
	}
}
