package dev.outercraft.galaxy;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Home's End, the space between galaxies (Phase 7f), each tick: those there told of the galaxies round them (their
 * glows, and whether the ways into them are open), and the galaxies' dragons on their islands kept going
 * ({@link GalaxyFights}). (Until 2026-12-17 one flew into a glow and came out in its galaxy's own End; now each galaxy's
 * island and dragon are here, among the outer islands, under its glow.)
 */
public final class EndCrossings {
	/** How often (ticks) those in home's End are told of the galaxies round them. */
	private static final int TELL_EVERY = 40;

	private EndCrossings() {
	}

	/** Each tick of an End. */
	public static void tick(ServerLevel level) {
		Galaxies.Place place = Galaxies.place(level.dimension());

		if (place == null || place.part() != Galaxies.Part.END || place.galaxy() != 0 || !dev.outercraft.universe.UniverseDimension.is(level.getServer().overworld())) {
			return;
		}

		// What the glows are, to those here, every few seconds (and as they come).
		if (level.getGameTime() % TELL_EVERY == 0) {
			GalaxyGatePayload told = new GalaxyGatePayload(Galaxies.shapeSeed(level.getServer().overworld().getSeed()), GalaxyGate.open(level.getServer()));
			level.players().forEach(player -> net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, told));
		}

		GalaxyFights.tick(level);
	}

	/** Come into home's End: told of the galaxies round it at once. */
	public static void cameInto(ServerPlayer player) {
		if (Galaxies.place(player.level().dimension()) instanceof Galaxies.Place place && place.galaxy() == 0 && place.part() == Galaxies.Part.END
				&& dev.outercraft.universe.UniverseDimension.is(player.level().getServer().overworld())) {
			net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
					new GalaxyGatePayload(Galaxies.shapeSeed(player.level().getServer().overworld().getSeed()), GalaxyGate.open(player.level().getServer())));
		}
	}
}
