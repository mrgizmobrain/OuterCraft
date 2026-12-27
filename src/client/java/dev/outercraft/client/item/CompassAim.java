package dev.outercraft.client.item;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundView;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Where a compass points, across maps (asked for on 2026-12-14): the game's compasses point at a place straight
 * across the map they are in, and only in the same dimension; here a place may be on another face, in space, in
 * another system or in the Nether, which slides. Every place is brought to one common space (the world's circle
 * between the stars, each system's space at its star's place, or the Nether's band, through its gateways), and the
 * needle points the way it is from the holder, in the holder's own map. On a body's ground a plain compass points
 * to the body's north pole.
 */
public final class CompassAim {
	/** How far out along the way to aim the needle at, in blocks (only the way counts). */
	private static final double AIM = 4096;
	/** So far off that only the way there counts. */
	private static final double FAR = 1e7;

	private CompassAim() {
	}

	/** A plain compass held on a body's ground: the way to its north pole, in the face's map; null elsewhere. */
	public static @Nullable BlockPos northPole(ClientLevel level, Vec3 holder) {
		return UniverseDimension.is(level) ? northPole(holder) : null;
	}

	/** {@link #northPole(ClientLevel, Vec3)} for a place in the universe's dimension. */
	public static @Nullable BlockPos northPole(Vec3 holder) {
		Frame frame = Universe.layout().frameAt(holder.x, holder.y, holder.z);

		if (frame == null || !frame.isFace()) {
			return null;
		}

		// The pole is where the spin axis comes out of the body: across each face, the same way.
		Vector3d way = frame.transform().directionToPlot(new Vector3d(Spin.AXIS), new Vector3d()).mul(FAR);
		return aimAlong(holder, way);
	}

	/** Where to aim a compass held at {@code holder} in {@code level} so it points at {@code target}; null to leave it to the game. */
	public static @Nullable BlockPos toward(ClientLevel level, Vec3 holder, GlobalPos target) {
		boolean nether = NetherLayers.is(level);

		if (!nether && !UniverseDimension.is(level) || !known(level, target.dimension())) {
			return null;
		}

		double ticks = level.getGameTime() + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Vec3 at = Vec3.atCenterOf(target.pos());

		if (nether) {
			// Into the Nether's own space, and from there into the holder's layer as it is slid now.
			Vector3d space = netherSpace(level, target.dimension(), at, ticks);

			if (space == null) {
				return null;
			}

			NetherLayers.Layer layer = NetherLayers.layerAt(holder.z);
			Vector3d there = NetherLayers.toMap(layer, space.x, space.y, space.z, ticks, new Vector3d());
			return aimAlong(holder, there.sub(holder.x, holder.y, holder.z));
		}

		Vector3d from = betweenStars(level, level.dimension(), holder, ticks), to = betweenStars(level, target.dimension(), at, ticks);

		if (from == null || to == null) {
			return null;
		}

		Vector3d way = to.sub(from);
		Frame frame = Universe.layout().frameAt(holder.x, holder.y, holder.z);

		if (frame != null) {
			// Space's axes into the holder's map's.
			frame.fromSpace(UniverseClock.time(level) + (ticks - level.getGameTime()), new Matrix3d()).transform(way);
		}

		return aimAlong(holder, way);
	}

	/** Whether a place's dimension is the holder's galaxy's universe or Nether (Phase 7f: not another galaxy's, nor any End). */
	private static boolean known(ClientLevel level, ResourceKey<Level> dimension) {
		Galaxies.Place place = Galaxies.place(dimension);
		return place != null && place.part() != Galaxies.Part.END && place.galaxy() == Galaxies.number(level);
	}

	private static boolean isNether(ResourceKey<Level> dimension) {
		Galaxies.Place place = Galaxies.place(dimension);
		return place != null && place.part() == Galaxies.Part.NETHER;
	}

	/** Out from the holder along {@code way}, across its map (the needle turns about the map's up); on a planet drawn as a ball, along it as that lies there. */
	private static @Nullable BlockPos aimAlong(Vec3 holder, Vector3d way) {
		RoundView round = RoundView.now();
		Frame frame = round == null ? null : Universe.layout().frameAt(holder.x, holder.y, holder.z);

		if (frame != null && frame.isFace() && frame.body() == round.body()) {
			round.asDrawn(frame, holder, way);
		}

		double across = Math.hypot(way.x, way.z);

		if (across < 1e-9) {
			return null;
		}

		return BlockPos.containing(holder.x + way.x / across * AIM, holder.y, holder.z + way.z / across * AIM);
	}

	/** A place, as a place in the world's circle between the stars; null where that is not known. */
	private static @Nullable Vector3d betweenStars(ClientLevel level, ResourceKey<Level> dimension, Vec3 at, double ticks) {
		if (isNether(dimension)) {
			Vector3d space = NetherLayers.toSpace(NetherLayers.layerAt(at.z), at.x, at.y, at.z, ticks, new Vector3d());
			return gateways().fromBand(space, new Vector3d());
		}

		if (Interstellar.isIn(at.x, at.y, at.z) && Universe.layout().frameAt(at.x, at.y, at.z) == null) {
			return new Vector3d(at.x, at.y, at.z);
		}

		Universe home = Universe.layout();
		Frame frame = home.frameAt(at.x, at.y, at.z);
		Universe system = frame == null ? null : home.systemFor(frame.body().system());

		if (system == null) {
			return null;
		}

		double t = UniverseClock.time(level) + (ticks - level.getGameTime());
		Vector3d out = frame.plotToSpace(new Vector3d(at.x, at.y, at.z), t, new Vector3d());

		if (!frame.body().isStar()) {
			Vector3d body = new Vector3d();
			system.stateOf(frame.body(), t, body, null);
			out.add(body);
		}

		Interstellar map = Interstellar.of(home);
		return map.reachable(system.system()) ? out.add(map.place(system.system())) : null;
	}

	/** A place, in the Nether's own space (its band's map); null where that is not known. */
	private static @Nullable Vector3d netherSpace(ClientLevel level, ResourceKey<Level> dimension, Vec3 at, double ticks) {
		if (isNether(dimension)) {
			return NetherLayers.toSpace(NetherLayers.layerAt(at.z), at.x, at.y, at.z, ticks, new Vector3d());
		}

		Vector3d stars = betweenStars(level, dimension, at, ticks);
		return stars == null ? null : gateways().toBand(stars, new Vector3d());
	}

	private static NetherGateways gateways() {
		return NetherGateways.of(Universe.layout());
	}
}
