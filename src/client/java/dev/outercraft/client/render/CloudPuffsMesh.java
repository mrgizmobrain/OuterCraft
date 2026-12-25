package dev.outercraft.client.render;

import java.util.BitSet;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;

import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

import dev.outercraft.environment.CloudPuffs;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Rot90;

/**
 * The clouds round the camera in the shape they have up close (see {@link CloudPuffs}), drawn in place of
 * {@link CloudShellRenderer}'s plain cells there. Worked out off the render thread, again and again as the camera moves and the
 * clouds drift, in steps too small to see.
 *
 * <p>Its quads are in order, the nearest to the camera first: so where a cloud's puffs and sides are one behind the other, only
 * the nearest is drawn, and clouds are as see-through everywhere (with a shader pack too).
 */
final class CloudPuffsMesh {
	/** The cells it stands in for, face by face (numbered as in {@link CloudShellRenderer#covers}); the faces in the order to draw them; and each face's run of quads. */
	private final BitSet[] cells;
	private final int[] order, first, count;
	private final GpuBuffer buffer;

	private CloudPuffsMesh(Built built, GpuBuffer buffer) {
		this.cells = built.cells;
		this.order = built.order;
		this.first = built.first;
		this.count = built.count;
		this.buffer = buffer;
	}

	BitSet cells(int face) {
		return cells[face];
	}

	/** The faces' numbers, in the order to draw them. */
	int[] order() {
		return order;
	}

	int first(int face) {
		return first[face];
	}

	int count(int face) {
		return count[face];
	}

	int longest() {
		int longest = 0;

		for (int quads : count) {
			longest = Math.max(longest, quads);
		}

		return longest;
	}

	GpuBuffer buffer() {
		return buffer;
	}

	void close() {
		buffer.close();
	}

	/** One worked out, but not yet in graphics memory: it has to be uploaded or closed. */
	record Built(BitSet[] cells, int[] order, int[] first, int[] count, BuiltQuads quads) implements AutoCloseable {
		/** Render thread only; null if there is no cloud near. */
		@Nullable CloudPuffsMesh upload() {
			GpuBuffer buffer = quads.upload("OuterCraft clouds up close");
			return buffer == null ? null : new CloudPuffsMesh(this, buffer);
		}

		@Override
		public void close() {
			quads.close();
		}
	}

	/**
	 * Works one out. On any thread.
	 *
	 * @param covers how much cloud each cell holds, as the plain cells round about are drawn by
	 * @param eye the camera, in the body's axes from its center
	 * @param columns room to work in, for one at a time
	 * @param soft whether clouds are more see-through at their rims (a shader pack may draw see-through ones dark)
	 */
	static Built build(CloudShell clouds, float[][] covers, double t, float rain, Vector3d eye, CloudPuffs.Columns columns, boolean soft) {
		CubeFace[] faces = CubeFace.ALL;
		int n = clouds.cells();
		double half = clouds.bottom(), size = clouds.cellSize(), reach = CloudPuffs.REACH;
		BitSet[] cells = new BitSet[faces.length];
		int[] order = order(eye, half), first = new int[faces.length], count = new int[faces.length];
		ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 20);
		Pen pen = new Pen(new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR_NORMAL), clouds, CloudShellRenderer.gray(rain), soft);

		for (int f : order) {
			BitSet near = cells[f] = new BitSet();
			first[f] = pen.quads;
			Vector3d e = faces[f].bodyToLocal().apply(eye, new Vector3d());
			double off = e.y - half, wide = Math.sqrt(Math.max(0, reach * reach - off * off));

			if (wide <= 0) {
				continue;
			}

			// The outermost cells of a face are always plain: they meet the next face's.
			int i0 = Math.max(1, Mth.floor((e.x - wide + half) / size)), i1 = Math.min(n - 2, Mth.floor((e.x + wide + half) / size));
			int j0 = Math.max(1, Mth.floor((e.z - wide + half) / size)), j1 = Math.min(n - 2, Mth.floor((e.z + wide + half) / size));

			for (int i = i0; i <= i1; i++) {
				for (int j = j0; j <= j1; j++) {
					if (e.distanceSquared(-half + (i + 0.5) * size, half, -half + (j + 0.5) * size) < reach * reach) {
						near.set(i * n + j);
					}
				}
			}

			if (!near.isEmpty()) {
				columns.room((i1 - i0 + 1) * (j1 - j0 + 1) * CloudPuffs.ACROSS * CloudPuffs.ACROSS);
				clouds.columns(faces[f], i0, j0, i1 - i0 + 1, j1 - j0 + 1, t, rain, e, near, columns);
				new Face(pen, covers[f], near, columns, n, i0, j0, i1 - i0 + 1, j1 - j0 + 1).draw(faces[f].localToBody(), e);
			}

			count[f] = pen.quads - first[f];
		}

		return new Built(cells, order, first, count, BuiltQuads.of(bytes, pen.builder));
	}

	/** Faces whose layer the camera is over first: one looks through those into the shell, and only then out through others. */
	private static int[] order(Vector3d eye, double half) {
		int[] order = new int[CubeFace.ALL.length];
		int n = 0;

		for (int pass = 0; pass < 2; pass++) {
			for (int f = 0; f < order.length; f++) {
				if (CubeFace.ALL[f].normalX() * eye.x + CubeFace.ALL[f].normalY() * eye.y + CubeFace.ALL[f].normalZ() * eye.z > half == (pass == 0)) {
					order[n++] = f;
				}
			}
		}

		return order;
	}

	/** One face's columns, being drawn. */
	private record Face(Pen pen, float[] covers, BitSet near, CloudPuffs.Columns columns, int n, int i0, int j0, int across, int down) {
		private static final int ACROSS = CloudPuffs.ACROSS;

		/** The nearest columns first: any line of sight goes from column to column away from the camera's own, one step along the face at a time. */
		private void draw(Rot90 toBody, Vector3d eye) {
			double half = pen.clouds.bottom(), step = pen.clouds.cellSize() / ACROSS;
			int eyeI = Mth.floor((eye.x + half) / step), eyeJ = Mth.floor((eye.z + half) / step);
			int fromI = i0 * ACROSS, toI = (i0 + across) * ACROSS - 1, fromJ = j0 * ACROSS, toJ = (j0 + down) * ACROSS - 1;
			int nearest = Math.max(0, Math.max(fromI - eyeI, eyeI - toI)) + Math.max(0, Math.max(fromJ - eyeJ, eyeJ - toJ));
			int farthest = Math.max(Math.abs(fromI - eyeI), Math.abs(toI - eyeI)) + Math.max(Math.abs(fromJ - eyeJ), Math.abs(toJ - eyeJ));
			pen.on(toBody);

			for (int steps = nearest; steps <= farthest; steps++) {
				for (int i = Math.max(fromI, eyeI - steps); i <= Math.min(toI, eyeI + steps); i++) {
					int along = steps - Math.abs(i - eyeI);
					draw(i, eyeJ - along, half, step);

					if (along > 0) {
						draw(i, eyeJ + along, half, step);
					}
				}
			}
		}

		private void draw(int i, int j, double half, double step) {
			if (j < j0 * ACROSS || j >= (j0 + down) * ACROSS || !near.get(i / ACROSS * n + j / ACROSS) || !columns.isCloud(column(i, j))) {
				return;
			}

			double x = -half + i * step, z = -half + j * step;
			pen.column(columns, column(i, j));
			pen.top(x, z, step);
			pen.bottom(x, z, step);
			side(i + 1, j, x + step, z, 0, step, 0);
			side(i - 1, j, x, z, 0, step, 1);
			side(i, j + 1, x, z + step, step, 0, 2);
			side(i, j - 1, x, z, step, 0, 3);
		}

		/** A column's number, by its place along the face. */
		private int column(int i, int j) {
			return (i - i0 * ACROSS) * down * ACROSS + j - j0 * ACROSS;
		}

		/** A column's side toward another: as much of it as that one doesn't cover. */
		private void side(int i, int j, double x, double z, double alongX, double alongZ, int which) {
			int cell = i / ACROSS * n + j / ACROSS;
			float low, high;

			if (near.get(cell)) {
				int c = column(i, j);
				boolean cloud = columns.isCloud(c);
				low = cloud ? columns.bottom[c] : 0;
				high = cloud ? columns.top[c] : 0;
			} else {
				// A plain cell: whole, or as good as none.
				low = 0;
				high = covers[cell] >= CloudShellRenderer.WHOLE ? (float) CloudShell.THICK : 0;
			}

			if (high <= low) {
				pen.side(x, z, alongX, alongZ, pen.low, pen.high, which);
			} else {
				pen.side(x, z, alongX, alongZ, pen.low, Math.min(low, pen.high), which);
				pen.side(x, z, alongX, alongZ, Math.max(high, pen.low), pen.high, which);
			}
		}
	}

	/** Draws quads in a face's axes, turned into the body's. */
	private static final class Pen {
		private final BufferBuilder builder;
		private final CloudShell clouds;
		private final float gray;
		private final boolean soft;
		private int quads;
		private Rot90 toBody;
		private float normalX, normalY, normalZ;
		/** The column being drawn: from where to where it reaches, and its top's and its bottom's shade, which its sides' are made from. */
		private float low, high, share, opacity, topShade, bottomShade;

		private Pen(BufferBuilder builder, CloudShell clouds, float gray, boolean soft) {
			this.builder = builder;
			this.clouds = clouds;
			this.gray = gray;
			this.soft = soft;
		}

		private void on(Rot90 toBody) {
			this.toBody = toBody;
		}

		/** Its creases are a little darker than its puffs, and it is darker under its middle, where it is thickest, than at its rim. */
		private void column(CloudPuffs.Columns columns, int c) {
			low = columns.bottom[c];
			high = columns.top[c];
			share = columns.share[c];
			opacity = CloudShellRenderer.OPACITY * (soft ? 1 - share * RIM_CLEARER * (1 - columns.whole[c]) : 1);
			topShade = CloudShellRenderer.TOP - share * 0.09f * (1 - columns.puff[c]);
			bottomShade = CloudShellRenderer.BOTTOM + share * (0.07f - 0.1f * columns.deep[c] - 0.05f * columns.sag[c]);
		}

		private void top(double x, double z, double step) {
			int color = color(topShade);
			normal(0, 1, 0);
			vertex(x, high, z, color);
			vertex(x, high, z + step, color);
			vertex(x + step, high, z + step, color);
			vertex(x + step, high, z, color);
			quads++;
		}

		private void bottom(double x, double z, double step) {
			int color = color(bottomShade);
			normal(0, -1, 0);
			vertex(x, low, z, color);
			vertex(x + step, low, z, color);
			vertex(x + step, low, z + step, color);
			vertex(x, low, z + step, color);
			quads++;
		}

		/**
		 * Part of a side, toward +x, -x, +z or -z. As if the column were round: from its underside's shade to its top's, and its light by a shader
		 * pack too. (So a small step in a cloud's underside or top is hardly seen, and no bright line.)
		 */
		private void side(double x, double z, double alongX, double alongZ, float from, float to, int which) {
			if (to - from < 0.02f) {
				return;
			}

			float up0 = (from - low) / (high - low), up1 = (to - low) / (high - low);
			int color0 = color(sideShade(up0)), color1 = color(sideShade(up1));

			if (which == 0 || which == 3) {
				sideways(which, up0);
				vertex(x, from, z, color0);
				sideways(which, up1);
				vertex(x, to, z, color1);
				vertex(x + alongX, to, z + alongZ, color1);
				sideways(which, up0);
				vertex(x + alongX, from, z + alongZ, color0);
			} else {
				sideways(which, up0);
				vertex(x, from, z, color0);
				vertex(x + alongX, from, z + alongZ, color0);
				sideways(which, up1);
				vertex(x + alongX, to, z + alongZ, color1);
				vertex(x, to, z, color1);
			}

			quads++;
		}

		private float sideShade(float up) {
			return Mth.lerp(share, CloudShellRenderer.SIDE, Mth.lerp(up, bottomShade, topShade - 0.05f));
		}

		/** Which way a side faces, this far up the column: down, out, or up. */
		private void sideways(int which, float up) {
			float y = share * (2 * up - 1), out = Mth.sqrt(1 - y * y);
			normal(which == 0 ? out : which == 1 ? -out : 0, y, which == 2 ? out : which == 3 ? -out : 0);
		}

		private int color(float shade) {
			int value = Math.round(255 * Math.clamp(shade * gray, 0, 1));
			return ARGB.color(Math.round(255 * opacity), value, value, value);
		}

		private void normal(float x, float y, float z) {
			normalX = (float) toBody.applyX(x, y, z);
			normalY = (float) toBody.applyY(x, y, z);
			normalZ = (float) toBody.applyZ(x, y, z);
		}

		private void vertex(double x, double height, double z, int color) {
			double y = clouds.bottom() + height, bx = toBody.applyX(x, y, z), by = toBody.applyY(x, y, z), bz = toBody.applyZ(x, y, z), k = CloudShellRenderer.domed(clouds, bx, by, bz);
			builder.addVertex((float) (bx * k), (float) (by * k), (float) (bz * k)).setColor(color).setNormal(normalX, normalY, normalZ);
		}
	}

	/** How much more see-through a cloud is at its very rim than where it is whole. */
	private static final float RIM_CLEARER = 0.45f;
}
