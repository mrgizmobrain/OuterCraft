package dev.outercraft.client.compat.voxy;

/** For tests: what Voxy is doing. */
public final class VoxyState {
	private VoxyState() {
	}

	/** Whether Voxy's renderer is running (it draws its far terrain only then). */
	public static boolean rendererRunning() {
		return me.cortex.voxy.client.core.IVoxyRenderSystemHolder.getNullable() != null;
	}
}
