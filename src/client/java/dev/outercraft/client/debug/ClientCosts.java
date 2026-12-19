package dev.outercraft.client.debug;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import dev.outercraft.debug.Costs;

/** The client's hooks timed for the performance pass (see {@link Costs}), wrapped as they are registered. */
public final class ClientCosts {
	private ClientCosts() {
	}

	public static Costs.Meter meter(String name) {
		return Costs.meter("client", name);
	}

	public static ClientTickEvents.EndTick tick(String name, ClientTickEvents.EndTick hook) {
		Costs.Meter meter = meter("tick " + name);
		return minecraft -> {
			long start = meter.start();

			try {
				hook.onEndTick(minecraft);
			} finally {
				meter.stop(start);
			}
		};
	}

	public static ClientTickEvents.StartTick startTick(String name, ClientTickEvents.StartTick hook) {
		Costs.Meter meter = meter("tick " + name);
		return minecraft -> {
			long start = meter.start();

			try {
				hook.onStartTick(minecraft);
			} finally {
				meter.stop(start);
			}
		};
	}

	public static LevelRenderEvents.CollectSubmits submits(String name, LevelRenderEvents.CollectSubmits hook) {
		Costs.Meter meter = meter("frame " + name);
		return context -> {
			long start = meter.start();

			try {
				hook.collectSubmits(context);
			} finally {
				meter.stop(start);
			}
		};
	}

	public static LevelRenderEvents.EndMain endMain(String name, LevelRenderEvents.EndMain hook) {
		Costs.Meter meter = meter("frame " + name);
		return context -> {
			long start = meter.start();

			try {
				hook.endMain(context);
			} finally {
				meter.stop(start);
			}
		};
	}
}
