package dev.outercraft.client.render;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;

/** Quads made on a worker thread that are not in graphics memory yet: they have to be uploaded or closed. */
record BuiltQuads(ByteBufferBuilder bytes, @Nullable MeshData data) implements AutoCloseable {
	/** What a builder writing into {@code bytes} has made. On any thread. */
	static BuiltQuads of(ByteBufferBuilder bytes, BufferBuilder builder) {
		return new BuiltQuads(bytes, builder.build());
	}

	/** Puts them in graphics memory and lets go of them here; null if there are none. Render thread only. */
	@Nullable GpuBuffer upload(String name) {
		try (this) {
			return data == null ? null : RenderSystem.getDevice().createBuffer(() -> name, GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
		}
	}

	@Override
	public void close() {
		if (data != null) {
			data.close();
		}

		bytes.close();
	}
}
