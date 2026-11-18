package dev.outercraft.client.render;

/** Implemented by the client chunk cache (via mixin): the far-away plot chunks it is holding. */
public interface FarChunks {
	/** Packed chunk positions of every chunk kept outside the normal view square. */
	long[] outercraft$farChunkKeys();
}
