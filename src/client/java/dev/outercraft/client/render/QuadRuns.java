package dev.outercraft.client.render;

import java.nio.IntBuffer;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;

/**
 * Runs of quads of one vertex buffer, gathered to be drawn in one call (the performance pass, 2026-12-19: drawn one by one, with a
 * shader pack, which sets up its program again for every draw call, the far ground's took milliseconds a frame; since 2026-12-26
 * the clouds' too). Where the device cannot draw many at once, they are drawn one by one. Render thread only.
 */
final class QuadRuns {
	private static IntBuffer counts = MemoryUtil.memAllocInt(512), bases = MemoryUtil.memAllocInt(512);
	private static PointerBuffer offsets = MemoryUtil.memCallocPointer(512);
	private static int waiting;
	private static @Nullable Boolean together;

	private QuadRuns() {
	}

	static int waiting() {
		return waiting;
	}

	/** A run of quads, {@code indices} of them (six a quad), its first vertex {@code baseVertex} from the buffer's start. */
	static void add(int indices, int baseVertex) {
		if (waiting == counts.capacity()) {
			int more = waiting * 2;
			counts = MemoryUtil.memRealloc(counts, more);
			bases = MemoryUtil.memRealloc(bases, more);
			PointerBuffer grown = MemoryUtil.memCallocPointer(more);
			MemoryUtil.memFree(offsets);
			offsets = grown;
		}

		counts.put(waiting, indices);
		bases.put(waiting, baseVertex);
		waiting++;
	}

	/** Draws what was gathered, in the order it was, in one call where the device can; returns how many runs. */
	static int flush(RenderPass pass) {
		int runs = waiting;

		if (runs == 0) {
			return 0;
		}

		if (together == null) {
			together = RenderSystem.getDevice().getDeviceInfo().features().multiDrawDirectSeparate() && !"false".equals(System.getProperty("outercraft.multidraw"));
		}

		if (together) {
			counts.clear().limit(runs);
			bases.clear().limit(runs);
			offsets.clear().limit(runs);
			pass.multiDrawIndexed(offsets, counts, bases, runs);
			counts.clear();
			bases.clear();
			offsets.clear();
		} else {
			for (int i = 0; i < runs; i++) {
				pass.drawIndexed(counts.get(i), 1, 0, bases.get(i), 0);
			}
		}

		waiting = 0;
		return runs;
	}
}
