package dev.outercraft.handoff;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.CrossFrameCollision;
import dev.outercraft.physics.ForeignCells;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * What is underfoot and overhead by the boundary between two faces, which has a say in whose gravity something keeps there.
 *
 * <p>Underground the boundary leans through the rock at 45 degrees, far inside the planet at mining depth, with nothing to see of it.
 * Taking on the next face's gravity there makes a tunnel a shaft: a player fell all the way back down their own tunnel, over the
 * boundary, was turned back, walked on and fell again, until it killed them (found on 2026-12-27). So in the rock what one stands on
 * stays the floor, however far one digs.
 */
public final class Footing {
	/** How far below the feet (blocks) ground counts as about to be landed on, in the open and underground. */
	public static final double LANDING = 2.5, LANDING_UNDERGROUND = 6;
	/** How far up, in blocks, is looked for rock. */
	private static final int ROOF = 64;
	/** What lies about this near a player, in blocks, keeps to the floor they are on. */
	private static final double NEAR = 16;

	private Footing() {
	}

	/** Whether there is anything to stand on under a box, no farther down than {@code reach}. */
	public static boolean floorBelow(Entity entity, Level level, Universe universe, AABB box, double reach) {
		AABB below = new AABB(box.minX, box.minY - reach, box.minZ, box.maxX, box.minY, box.maxZ);

		if (!level.noBlockCollision(entity, below)) {
			return true;
		}

		// The ground below may be a neighboring face's blocks.
		List<VoxelShape> theirs = new ArrayList<>();
		CrossFrameCollision.collect(level, universe, below, theirs);

		for (VoxelShape shape : theirs) {
			if (!shape.isEmpty() && shape.bounds().intersects(below)) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Whether feet at a place in {@code here}'s map are underground: with something solid overhead (trees aside), up being out of either
	 * that face or {@code there}, so that a tunnel is with its mouth open to the one, and a shaft to the other. Not deep down round the
	 * hollow core, where little pulls anyway.
	 */
	public static boolean underground(Level level, Frame here, CubeFace there, double x, double y, double z) {
		if (!here.isFace() || y - here.transform().originY() < 2 * here.body().coreHalfWidth()) {
			return false;
		}

		Vector3d at = here.transform().plotToBody(new Vector3d(x, y + 0.5, z), new Vector3d());
		return roof(level, here.body(), at, here.face()) || roof(level, here.body(), at, there);
	}

	private static boolean roof(Level level, BodySpec body, Vector3d at, CubeFace up) {
		int x = (int) Math.floor(at.x), y = (int) Math.floor(at.y), z = (int) Math.floor(at.z);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		Vector3i cell = new Vector3i();
		CubeFace face = null;
		FaceTransform map = null;

		for (int i = 1; i <= ROOF; i++) {
			int bx = x + i * up.normalX(), by = y + i * up.normalY(), bz = z + i * up.normalZ();
			CubeFace owner = CubeFace.ownerOfCell(bx, by, bz);

			if (owner != face) {
				face = owner;
				map = body.faceTransform(face);
			}

			map.bodyCellToPlot(bx, by, bz, cell);
			pos.set(cell.x, cell.y, cell.z);
			LevelChunk chunk = level.isOutsideBuildHeight(pos) ? null : level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);

			if (chunk == null) {
				return false;
			}

			BlockState state = chunk.getBlockState(pos);

			if (!state.isAir() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS) && !state.getCollisionShape(level, pos).isEmpty()) {
				return true;
			}
		}

		return false;
	}

	/**
	 * What a player holds on to past a boundary underground: the next face's ladder or vine their feet are in, null if none. In their own
	 * map there is nothing there; but up a shaft they dug and hung with ladders they climb as anywhere.
	 */
	public static @Nullable BlockPos climbs(Player player) {
		Level level = player.level();
		BlockPos feet = player.blockPosition();

		if (!UniverseDimension.is(level) || !ForeignCells.state(level, feet, level.getBlockState(feet)).is(BlockTags.CLIMBABLE)) {
			return null;
		}

		Universe universe = UniverseDimension.of(level);
		BlockPos kept = ForeignCells.kept(feet.getX(), feet.getY(), feet.getZ());
		Frame here = universe.frameAt(feet.getX(), feet.getY(), feet.getZ()), there = kept == null ? null : universe.frameAt(kept.getX(), kept.getY(), kept.getZ());
		return here != null && there != null && here.isFace() && there.isFace() && underground(level, here, there.face(), player.getX(), player.getY(), player.getZ()) ? feet : null;
	}

	/**
	 * Whether something lying about past a boundary keeps to the floor it is on, or about to land on: underground, by a player who does. By its
	 * own map it would slide off down their tunnel, back to the boundary.
	 */
	static boolean liesByAPlayer(ServerLevel level, Universe universe, Frame from, CubeFace to, Entity entity) {
		if (!isLoose(entity)) {
			return false;
		}

		for (ServerPlayer player : level.players()) {
			// (With planets drawn as balls they go over to the next face there, level, and it is that one's down.)
			if (!player.isSpectator() && !RoundPlayers.has(player) && player.distanceToSqr(entity) < NEAR * NEAR) {
				return floorBelow(entity, level, universe, entity.getBoundingBox(), LANDING) && underground(level, from, to, entity.getX(), entity.getY(), entity.getZ());
			}
		}

		return false;
	}

	private static boolean isLoose(Entity entity) {
		return entity instanceof ItemEntity || entity instanceof ExperienceOrb;
	}

	/** On the server: who is digging out a block right now. */
	private static @Nullable Player digger;

	/** While {@code dig} runs, what drops falls as {@code player} does (see {@link #drops}). */
	public static boolean digging(Player player, BooleanSupplier dig) {
		Player before = digger;
		digger = player;

		try {
			return dig.getAsBoolean();
		} finally {
			digger = before;
		}
	}

	/** Something is about to be put into the world: if it drops from a block that a player digs out of the next face's rock underground, it goes into the map they are in. */
	public static void drops(Entity entity) {
		Player player = digger;

		if (player == null || !isLoose(entity) || RoundPlayers.has(player) || entity.level() != player.level() || !UniverseDimension.is(entity.level())) {
			return;
		}

		Universe universe = UniverseDimension.of(entity.level());
		Frame from = universe.frameAt(entity.getX(), entity.getY(), entity.getZ()), to = universe.frameAt(player.getX(), player.getY(), player.getZ());

		if (from == null || to == null || !from.isFace() || !to.isFace() || from.body() != to.body() || from.id() == to.id()
				|| !underground(player.level(), to, from.face(), player.getX(), player.getY(), player.getZ())) {
			return;
		}

		Vector3d at = from.transform().plotToPlot(to.transform(), new Vector3d(entity.getX(), entity.getY(), entity.getZ()), new Vector3d());
		entity.setPos(at.x, at.y, at.z);
		entity.setOldPosAndRot();
	}
}
