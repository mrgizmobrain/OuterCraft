package dev.outercraft.debug;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

/**
 * The server's load, as {@code /oc perf} reports it (the performance pass, 2026-12-19): its tick time, and since the last
 * {@code /oc perf reset} OuterCraft's hooks' share of it ({@link Costs}) and the traffic each way (only to a real
 * connection: a single-player game's own is not sent as bytes). A diagnostic, so in English.
 */
public final class PerfReport {
	private PerfReport() {
	}

	public static String of(MinecraftServer server) {
		long[] ticks = server.getTickTimesNanos();
		long worst = 0;

		for (long tick : ticks) {
			worst = Math.max(worst, tick);
		}

		return String.format(Locale.ROOT, "Server: %.2f ms a tick on average, %.2f ms at worst over the last %d ticks; over %.0f s, OuterCraft's hooks:%s%nEntities:%s%nTraffic:%s",
				server.getAverageTickTimeNanos() / 1e6, worst / 1e6, ticks.length, Costs.seconds(), Costs.report("server"),
				entities(server), Costs.traffic("server"));
	}

	/** The entities in each level, most of a kind first (a pile of items or falling blocks is a load of its own). */
	private static String entities(MinecraftServer server) {
		StringBuilder text = new StringBuilder();

		for (ServerLevel level : server.getAllLevels()) {
			Map<String, Integer> kinds = new HashMap<>();
			int all = 0;

			for (Entity entity : level.getAllEntities()) {
				kinds.merge(EntityType.getKey(entity.getType()).getPath(), 1, Integer::sum);
				all++;
			}

			if (all > 0) {
				text.append(String.format(Locale.ROOT, "%n    %s: %d", level.dimension().identifier(), all));
				kinds.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6)
						.forEach(kind -> text.append(", ").append(kind.getValue()).append(' ').append(kind.getKey()));
			}
		}

		return text.toString();
	}
}
