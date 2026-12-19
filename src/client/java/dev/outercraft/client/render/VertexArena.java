package dev.outercraft.client.render;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;

/**
 * One graphics buffer holding many meshes' vertices, so that many can be drawn in one call (see
 * {@link DistantBodies}' far ground; the performance pass, 2026-12-19: each patch of far ground had its own buffer
 * and its own draw, and a shader pack sets up its program again for every draw call, which cost milliseconds a
 * frame). It grows as needed, keeping what is in it where it is. What is let go of is free again only from the next
 * frame ({@link #releaseLetGo}), after anything drawn with it in this one; when nothing is left in it, the buffer goes.
 * When less than half of it is in use, what is in it is moved together into a smaller buffer ({@link #compact}), so it
 * doesn't keep the graphics memory of its busiest moment.
 */
final class VertexArena {
	/**
	 * A mesh's place in it: from {@code offset}, {@code bytes} long, each vertex {@code stride} bytes. The place moves
	 * when the arena is compacted (between frames): ask for it when drawing.
	 */
	static final class Range {
		private long offset;
		private final long bytes;
		private final int stride;

		private Range(long offset, long bytes, int stride) {
			this.offset = offset;
			this.bytes = bytes;
			this.stride = stride;
		}

		long offset() {
			return offset;
		}

		long bytes() {
			return bytes;
		}

		int stride() {
			return stride;
		}

		/** Its first vertex, counted from the buffer's start (what is added to its quads' indices). */
		int baseVertex() {
			return (int) (offset / stride);
		}
	}

	/** The least it grows by (bytes). */
	private static final long LEAST_GROWTH = 8L << 20;

	private final String name;
	private @Nullable GpuBuffer buffer;
	/** Its free stretches: where each starts, how long it is (bytes); stretches next to each other are joined. */
	private final TreeMap<Long, Long> free = new TreeMap<>();
	private final List<Range> letGo = new ArrayList<>();
	/** What is in it (to move when compacting). */
	private final Set<Range> held = Collections.newSetFromMap(new IdentityHashMap<>());
	private long used;
	/** How many times it has been compacted (for the tests). */
	private int compactions;

	VertexArena(String name) {
		this.name = name;
	}

	/** The buffer (null while nothing is in it). It changes as it grows: ask for it when drawing. */
	@Nullable GpuBuffer buffer() {
		return buffer;
	}

	/** How many bytes it holds, and how big it is. */
	long used() {
		return used;
	}

	long size() {
		return buffer == null ? 0 : buffer.size();
	}

	int compactions() {
		return compactions;
	}

	/**
	 * Puts vertices into it, {@code stride} bytes each, starting on a whole quad (four vertices), so that a vertex's
	 * number counted from the buffer's start tells its corner of a quad as it did in a buffer of its own (shaders,
	 * a pack's among them, may ask {@code gl_VertexID % 4}).
	 */
	Range put(ByteBuffer vertices, int stride) {
		long bytes = vertices.remaining();
		long at = take(bytes, stride * 4);

		if (at < 0) {
			grow(bytes + stride * 4);
			at = take(bytes, stride * 4);
		}

		RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(at, bytes), vertices);
		used += bytes;
		Range range = new Range(at, bytes, stride);
		held.add(range);
		return range;
	}

	/** Lets go of a mesh's place, free again from the next frame. */
	void letGo(@Nullable Range range) {
		if (range != null) {
			letGo.add(range);
		}
	}

	/**
	 * Frees what was let go of until now (once a frame, before anything is drawn or put in); with nothing left in it,
	 * the buffer goes, and with less than half of a big one in use, it is compacted.
	 */
	void releaseLetGo() {
		for (Range range : letGo) {
			if (held.remove(range)) {
				release(range.offset, range.bytes);
				used -= range.bytes;
			}
		}

		letGo.clear();

		if (used == 0 && buffer != null) {
			DistantBodies.retire(buffer);
			buffer = null;
			free.clear();
		} else if (buffer != null && buffer.size() > 4 * LEAST_GROWTH && used < buffer.size() / 2) {
			compact();
		}
	}

	/**
	 * Moves everything in it, packed together in the order it lies, into a new buffer a quarter bigger than what it
	 * holds (or {@link #LEAST_GROWTH} bigger), and lets the old one go. Copies stay on the graphics card.
	 */
	private void compact() {
		List<Range> inOrder = new ArrayList<>(held);
		inOrder.sort((a, b) -> Long.compare(a.offset, b.offset));
		long[] to = new long[inOrder.size()];
		long at = 0;

		for (int i = 0; i < to.length; i++) {
			long unit = inOrder.get(i).stride * 4L;
			to[i] = at = (at + unit - 1) / unit * unit;
			at += inOrder.get(i).bytes;
		}

		long size = at + Math.max(used / 4, LEAST_GROWTH);

		if (size >= buffer.size()) {
			return;
		}

		GpuBuffer made = RenderSystem.getDevice().createBuffer(() -> name, GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_COPY_SRC, size);
		var encoder = RenderSystem.getDevice().createCommandEncoder();

		for (int i = 0; i < to.length; i++) {
			Range range = inOrder.get(i);
			encoder.copyToBuffer(buffer.slice(range.offset, range.bytes), made.slice(to[i], range.bytes));
			range.offset = to[i];
		}

		DistantBodies.retire(buffer);
		buffer = made;
		free.clear();

		if (at < size) {
			free.put(at, size - at);
		}

		compactions++;
	}

	/** Where a stretch of {@code bytes} starting on a multiple of {@code unit} was taken from the free ones; -1 if none is long enough. */
	private long take(long bytes, int unit) {
		for (Map.Entry<Long, Long> stretch : free.entrySet()) {
			long start = stretch.getKey(), end = start + stretch.getValue();
			long aligned = (start + unit - 1) / unit * unit;

			if (aligned + bytes <= end) {
				free.remove(start);

				if (aligned > start) {
					free.put(start, aligned - start);
				}

				if (aligned + bytes < end) {
					free.put(aligned + bytes, end - aligned - bytes);
				}

				return aligned;
			}
		}

		return -1;
	}

	private void release(long offset, long bytes) {
		Map.Entry<Long, Long> before = free.floorEntry(offset);

		if (before != null && before.getKey() + before.getValue() == offset) {
			free.remove(before.getKey());
			offset = before.getKey();
			bytes += before.getValue();
		}

		Long after = free.remove(offset + bytes);

		if (after != null) {
			bytes += after;
		}

		free.put(offset, bytes);
	}

	/** Makes it bigger by at least {@code atLeast} bytes (by half again, or more), copying what it holds to the same places. */
	private void grow(long atLeast) {
		long old = size();
		long size = old + Math.max(Math.max(atLeast, LEAST_GROWTH), old / 2);
		GpuBuffer made = RenderSystem.getDevice().createBuffer(() -> name, GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_COPY_SRC, size);

		if (buffer != null) {
			RenderSystem.getDevice().createCommandEncoder().copyToBuffer(buffer.slice(0, old), made.slice(0, old));
			DistantBodies.retire(buffer);
		}

		buffer = made;
		release(old, size - old);
	}
}
