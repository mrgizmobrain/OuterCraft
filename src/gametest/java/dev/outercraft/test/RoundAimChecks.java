package dev.outercraft.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import org.joml.Intersectiond;
import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.interact.SeamInteraction;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/**
 * Phase 10: whether the crosshair, on a planet drawn as a ball, is on what is drawn under it. That is found here by the other way round:
 * every block about is laid out as it is drawn, corner by corner, and the nearest side a sight line goes through looked for.
 */
final class RoundAimChecks {
	private RoundAimChecks() {
	}

	/** A block's side as it is drawn: two triangles. */
	private record Side(BlockPos block, Vector3d a, Vector3d b, Vector3d c, Vector3d d) {
		/** How far along a line it is come to, or -1. */
		double at(Vector3d from, Vector3d way) {
			double t = Intersectiond.intersectRayTriangle(from, way, a, b, c, 1e-12);
			return t >= 0 ? t : Intersectiond.intersectRayTriangle(from, way, a, c, d, 1e-12);
		}
	}

	private static final int[][] SIDES = {{0, 2, 6, 4}, {1, 3, 7, 5}, {0, 1, 5, 4}, {2, 3, 7, 6}, {0, 1, 3, 2}, {4, 5, 7, 6}};

	/** The sides of all blocks near where the player's feet are, as that place has them drawn. */
	private static List<Side> drawn(Level level, Frame frame, RoundPicture picture, Vector3d eye, double reach) {
		List<Side> out = new ArrayList<>();
		BodySpec body = frame.body();

		for (CubeFace face : CubeFace.ALL) {
			if (face == frame.face().opposite()) {
				continue;
			}

			FaceTransform map = body.faceTransform(face);
			Vector3d here = face.bodyToLocal().apply(eye, new Vector3d());
			int r = body.halfWidth(), wide = 14, high = 9, up = (int) Math.floor(frame.face().bodyToLocal().apply(eye, new Vector3d()).y);
			int middleX = (int) Math.floor(Math.clamp(here.x, -r, r)), middleZ = (int) Math.floor(Math.clamp(here.z, -r, r));

			for (int y = up - high; y <= up + high; y++) {
				for (int x = middleX - wide; x <= middleX + wide; x++) {
					for (int z = middleZ - wide; z <= middleZ + wide; z++) {
						BlockPos pos = new BlockPos(x + map.originX(), y + map.originY(), z + map.originZ());

						if (!map.ownsPlotCell(pos.getX(), pos.getY(), pos.getZ())) {
							continue;
						}

						BlockState state = level.getBlockState(pos);

						if (state.isAir()) {
							continue;
						}

						for (AABB box : state.getShape(level, pos).toAabbs()) {
							Vector3d[] corners = new Vector3d[8];
							boolean near = false;

							for (int i = 0; i < 8; i++) {
								Vector3d corner = new Vector3d(x + ((i & 1) == 0 ? box.minX : box.maxX), y + ((i & 2) == 0 ? box.minY : box.maxY), z + ((i & 4) == 0 ? box.minZ : box.maxZ));
								// (By its own face, whole, also where it stands out over the next one.)
								face.localToBody().apply(corner, corner);
								corners[i] = picture.placeOfBlock(face, corner.x, corner.y, corner.z, new Vector3d());
								near |= corners[i].distance(eye) < reach + 2;
							}

							if (near) {
								for (int[] side : SIDES) {
									out.add(new Side(pos, corners[side[0]], corners[side[1]], corners[side[2]], corners[side[3]]));
								}
							}
						}
					}
				}
			}
		}

		return out;
	}

	/**
	 * How the crosshair did: of so many sight lines how many come to a block, and to one on another face; how often it is on another block than
	 * is drawn there (more than a hair from it), on none though one is drawn, and on one where none is; how far from where it is drawn the
	 * same block is hit at most; and it all in words.
	 */
	record Aim(int hits, int over, int wrong, int missed, int extra, double off, String told) {
		@Override
		public String toString() {
			return told;
		}
	}

	/** Looks about at random from where the player is, and compares what the crosshair is on with what is drawn there. */
	static Aim of(ClientGameTestContext context, int lines) {
		return context.computeOnClient(mc -> of(mc, lines));
	}

	private static Aim of(Minecraft mc, int lines) {
		LocalPlayer player = mc.player;
		RoundView view = RoundView.now();
		Frame frame = ClientSystem.current().frameAt(player.getX(), player.getY(), player.getZ());

		if (view == null || frame == null || !frame.isFace()) {
			throw new AssertionError("The player is not on a planet drawn as a ball");
		}

		FaceTransform map = frame.transform();
		RoundPicture picture = view.picture();
		Vec3 at = player.getEyePosition(1);
		Vector3d eye = map.plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double range = player.blockInteractionRange();
		List<Side> sides = drawn(player.level(), frame, picture, eye, range);
		Random random = new Random(5);
		float yaw = player.getYRot(), pitch = player.getXRot();
		int hits = 0, otherBlock = 0, otherFace = 0, missed = 0, extra = 0, over = 0;
		double worst = 0;
		StringBuilder told = new StringBuilder();
		long spent = 0;

		for (int n = 0; n < lines; n++) {
			player.setYRot(random.nextFloat() * 360 - 180);
			player.setXRot(random.nextFloat() * 170 - 85);
			player.yRotO = player.getYRot();
			player.xRotO = player.getXRot();
			Vec3 look = player.getViewVector(1);
			Vector3d way = map.directionToBody(new Vector3d(look.x, look.y, look.z), new Vector3d()).normalize();
			Side nearest = null;
			double distance = range;

			for (Side side : sides) {
				double t = side.at(eye, way);

				if (t >= 0 && t < distance) {
					distance = t;
					nearest = side;
				}
			}

			long began = System.nanoTime();
			HitResult found = player.raycastHitResult(1, player);
			spent += System.nanoTime() - began;
			BlockPos pos = found.getType() == HitResult.Type.BLOCK ? ((BlockHitResult) found).getBlockPos() : null;
			hits += nearest != null ? 1 : 0;

			if (nearest == null) {
				if (pos != null) {
					extra++;
				}

				continue;
			}

			if (pos == null) {
				missed += distance < range - 0.05 ? 1 : 0;

				if (distance < range - 0.05 && told.length() < 1500) {
					told.append(String.format(Locale.ROOT, "%n missed %s at %.3f, looking %.2f %.2f", local(frame, nearest.block), distance, player.getYRot(), player.getXRot()));
				}

				continue;
			}

			CubeFace of = frame.body().geometry().faceAt(pos.getX());
			over += of != frame.face() ? 1 : 0;
			// Where it was hit, as that is drawn.
			Vector3d hit = frame.body().faceTransform(of).plotToBody(new Vector3d(found.getLocation().x, found.getLocation().y, found.getLocation().z), new Vector3d());
			double off = picture.placeOfBlock(of, hit.x, hit.y, hit.z, new Vector3d()).distance(new Vector3d(way).mul(distance).add(eye));
			BlockPos owner = ((BlockHitResult) SeamInteraction.toOwner(new BlockHitResult(found.getLocation(), ((BlockHitResult) found).getDirection(), nearest.block, false))).getBlockPos();

			if (!pos.equals(owner)) {
				otherBlock++;

				if (off > 0.03) {
					otherFace++;

					if (told.length() < 1500) {
						told.append(String.format(Locale.ROOT, "%n on %s, drawn there is %s: %.3f off at %.3f, looking %.2f %.2f", local(frame, pos), local(frame, owner), off, distance, player.getYRot(), player.getXRot()));
					}
				}
			} else {
				worst = Math.max(worst, off);
			}
		}

		player.setYRot(yaw);
		player.setXRot(pitch);
		player.yRotO = yaw;
		player.xRotO = pitch;
		return new Aim(hits, over, otherFace, missed, extra, worst, String.format(Locale.ROOT, "%d sides; of %d lines %d come to a block, %d of them on another face; on another block %d, %d of those more than a hair off; missed %d, none there %d; the same block at most %.4f off; %.1f µs each%s",
				sides.size(), lines, hits, over, otherBlock, otherFace, missed, extra, worst, spent / 1e3 / lines, told));
	}

	private static String local(Frame frame, BlockPos pos) {
		CubeFace face = frame.body().geometry().faceAt(pos.getX());
		FaceTransform map = frame.body().faceTransform(face);
		return face + " " + (pos.getX() - map.originX()) + " " + (pos.getY() - map.originY()) + " " + (pos.getZ() - map.originZ());
	}

	/** Where things of a kind are, by the server and by the client: each in its face's map from the body's middle, but as high as over the ground at the surface's height. */
	static String tagged(ClientGameTestContext context, TestServerContext server, String kind) {
		String there = server.computeOnServer(s -> all(s.overworld().getAllEntities(), kind));
		return "server: " + there + "; client: " + context.computeOnClient(mc -> all(mc.level.entitiesForRendering(), kind));
	}

	private static String all(Iterable<Entity> entities, String kind) {
		StringBuilder told = new StringBuilder();

		for (Entity entity : entities) {
			if (BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath().equals(kind)) {
				Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());

				if (frame != null) {
					FaceTransform map = frame.transform();
					Vec3 v = entity.getDeltaMovement();
					told.append(String.format(Locale.ROOT, "%s %.2f %.2f %.2f going %.2f %.2f %.2f; ", frame.face(), entity.getX() - map.originX(), entity.getY() - map.originY() - frame.body().halfWidth(),
							entity.getZ() - map.originZ(), v.x, v.y, v.z));
				}
			}
		}

		return told.toString();
	}

	/** Blocks here and there round a place by the edge, on both faces and in the air over them; but none where a player stands who looks at them, 4 to 3 and 1 before the edge and just past it. */
	static String scatter(TestServerContext server, int z) {
		return server.computeOnServer(s -> {
			Level level = s.overworld();
			BodySpec body = Universe.layout().home();
			Random random = new Random(3);
			int set = 0;

			for (int n = 0; n < 90; n++) {
				CubeFace face = random.nextInt(3) == 0 ? CubeFace.POS_X : CubeFace.POS_Y;
				FaceTransform map = body.faceTransform(face);
				int out = body.halfWidth() - 6 + random.nextInt(8), up = body.halfWidth() + random.nextInt(5);
				int along = z - 6 + random.nextInt(12), past = face == CubeFace.POS_X ? body.halfWidth() - out : out - body.halfWidth();
				BlockPos pos = new BlockPos(map.originX() + (face == CubeFace.POS_X ? -out : out), map.originY() + up, map.originZ() + along);
				BlockState state = switch (random.nextInt(4)) {
					case 0 -> Blocks.OAK_FENCE.defaultBlockState();
					case 1 -> Blocks.STONE_SLAB.defaultBlockState();
					default -> Blocks.STONE.defaultBlockState();
				};
				boolean stoodIn = along == z && (past == -4 || past == -1 || past == 0);
				set += !stoodIn && level.getBlockState(pos).isAir() && level.setBlock(pos, state, 2) ? 1 : 0;
			}

			return set + " set";
		});
	}
}
