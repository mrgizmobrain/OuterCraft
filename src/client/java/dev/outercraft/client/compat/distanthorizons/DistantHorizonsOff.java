package dev.outercraft.client.compat.distanthorizons;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.UniverseDimension;

/**
 * Distant Horizons is kept out of the universe. Its far terrain is built from each block's place in
 * the level, which for a cube planet is its place on a flat map of the faces: drawn as it is, it would
 * lie flat beyond each face's edge instead of folding round the planet, and its world generator would
 * fill in a flat world where the plots are space. In the universe its drawing and its far generation
 * are switched off (through its API, which leaves the player's own settings as they are); elsewhere
 * they are given back. OuterCraft draws the planet's far ground itself.
 */
public final class DistantHorizonsOff {
	private DistantHorizonsOff() {
	}

	/** Whether Distant Horizons is switched off now: for tests. */
	public static volatile boolean off;
	/** Frames Distant Horizons was kept from drawing in the universe: for tests. */
	public static volatile long framesStopped;

	/** For tests: whether Distant Horizons would draw now, by its settings. */
	public static boolean renderingEnabled() {
		IDhApiConfig configs = DhApi.Delayed.configs;
		return configs != null && configs.graphics().renderingEnabled().getValue();
	}

	public static void install() {
		ClientTickEvents.END_CLIENT_TICK.register(DistantHorizonsOff::tick);
		DhApi.events.bind(DhApiBeforeRenderEvent.class, new DhApiBeforeRenderEvent() {
			@Override
			public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
				Minecraft minecraft = Minecraft.getInstance();

				if (minecraft.level != null && UniverseDimension.is(minecraft.level)) {
					event.cancelEvent();
					framesStopped++;
				}
			}
		});
	}

	private static void tick(Minecraft minecraft) {
		boolean inUniverse = minecraft.level != null && UniverseDimension.is(minecraft.level);
		IDhApiConfig configs = DhApi.Delayed.configs;

		if (inUniverse == off || configs == null) {
			return;
		}

		if (inUniverse) {
			configs.graphics().renderingEnabled().setValue(false);
			configs.worldGenerator().enableDistantWorldGeneration().setValue(false);
		} else {
			configs.graphics().renderingEnabled().clearValue();
			configs.worldGenerator().enableDistantWorldGeneration().clearValue();
		}

		off = inUniverse;
		OuterCraft.LOGGER.info("Distant Horizons {} (OuterCraft draws the universe's far ground itself)", inUniverse ? "switched off in the universe" : "given back outside the universe");
	}
}
