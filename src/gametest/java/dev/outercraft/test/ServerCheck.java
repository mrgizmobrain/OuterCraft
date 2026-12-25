package dev.outercraft.test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.CommandSource;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import dev.outercraft.OuterCraft;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.HarshStart;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.ThereNow;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * 6f milestone 3: a real dedicated server (a process of its own, with no client code at all), run by
 * {@code gradlew runServerCheck}. With {@code -Doutercraft.serverCheck=<size>}, once it has started it
 * checks its new world was made that size (as {@code outercraft-world-size} in its
 * {@code server.properties} says), makes the ground in the middle of every body's top face and checks
 * it is there, checks that what the commands say comes out in words, logs {@link #PASSED} or {@link #FAILED}
 * and stops. Without it, it does nothing. With {@code -Pprints} as well, it prints fingerprints of what chunks are made of (see
 * {@link ChunkPrints}). With {@code -Pharsh}, the world is one with a harsh start ({@link HarshStart}), and its spawn is looked at.
 */
public final class ServerCheck implements DedicatedServerModInitializer {
	public static final String PASSED = "OUTERCRAFT SERVER CHECK PASSED", FAILED = "OUTERCRAFT SERVER CHECK FAILED";

	@Override
	public void onInitializeServer() {
		String size = System.getProperty("outercraft.serverCheck", "");

		if (size.isEmpty()) {
			return;
		}

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			List<String> problems = new ArrayList<>();
			boolean prints = Boolean.getBoolean("outercraft.chunkPrints");

			try {
				check(server, Double.parseDouble(size), problems);
				checkTexts(server, problems);
				checkStart(server, problems);
				checkWaitedForFirst(server, problems);

				if (prints) {
					ChunkPrints.print(server);
				}
			} catch (RuntimeException e) {
				OuterCraft.LOGGER.error("Server check: failed with an exception", e);
				problems.add(e.toString());
			}

			OuterCraft.LOGGER.info(problems.isEmpty() ? PASSED : FAILED + ": " + String.join("; ", problems));

			if (prints) {
				// (At once: saving the many thousands of chunks begun round those printed takes minutes, and the next check's world is a new one.)
				Runtime.getRuntime().halt(problems.isEmpty() ? 0 : 1);
			}

			server.halt(false);
		});
	}

	/** The world begins on Cradle, or, asked for a harsh start in {@code server.properties}, where that says. */
	private static void checkStart(MinecraftServer server, List<String> problems) {
		if (!(server.overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator)) {
			return;
		}

		boolean harsh = Boolean.getBoolean("outercraft.serverCheck.harsh");
		HarshStart.Place place = harsh ? HarshStart.of(generator.universe()) : null;
		BlockPos spawn = server.getRespawnData().pos();
		Frame frame = generator.universe().frameAt(spawn.getX(), spawn.getY(), spawn.getZ());
		String begins = frame == null ? "nowhere" : frame.body().name(), should = harsh ? place == null ? "no harsh world" : place.body().name() : "Cradle";
		OuterCraft.LOGGER.info("Server check: the world begins on {}", begins);

		if (generator.harshStart() != harsh || !begins.equals(should)) {
			problems.add("the world should begin on " + should + ", not on " + begins + " (a harsh start: " + generator.harshStart() + ")");
		}
	}

	/**
	 * With many chunks asked for, one the server stands still for is made before most of them (the one a player is teleported to waited
	 * for all of them, up to 23 seconds in play-tests until 2026-12-24); and those being made count as not there ({@link ThereNow}), so
	 * that nothing looking round waits for them.
	 */
	private static void checkWaitedForFirst(MinecraftServer server, List<String> problems) {
		ServerLevel level = server.overworld();
		Universe universe = UniverseDimension.universe(level);

		if (universe == null) {
			return;
		}

		FaceTransform bottom = universe.home().faceTransform(CubeFace.NEG_Y), east = universe.home().faceTransform(CubeFace.POS_X);
		ChunkPos middle = new ChunkPos(bottom.originX() >> 4, bottom.originZ() >> 4);
		int radius = 5, all = (2 * radius + 1) * (2 * radius + 1);
		level.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_SPAWN, middle, radius);
		boolean asked = level.hasChunk(middle.x(), middle.z()), there = ThereNow.is(level, bottom.originX(), bottom.originZ());
		long start = System.nanoTime();
		level.getChunk(east.originX() >> 4, east.originZ() >> 4);
		double took = (System.nanoTime() - start) / 1e6;
		int made = 0;

		for (int dx = -radius; dx <= radius; dx++) {
			for (int dz = -radius; dz <= radius; dz++) {
				made += ThereNow.is(level, (middle.x() + dx) * 16, (middle.z() + dz) * 16) ? 1 : 0;
			}
		}

		level.getChunkSource().removeTicketWithRadius(TicketType.PLAYER_SPAWN, middle, radius);
		OuterCraft.LOGGER.info("Server check: with {} chunks asked for (by the game's count there already: {}, really: {}), another waited for came in {} ms, {} of them before it",
				all, asked, there, Math.round(took), made);

		if (there) {
			problems.add("a chunk only asked for should not count as there");
		}

		if (made > all / 2) {
			problems.add("a chunk the server waits for should come before most of those asked for earlier: " + made + " of " + all + " came first");
		}
	}

	/** The server reads OuterCraft's texts itself, with no client code there to do it: else its console would show their keys. */
	private static void checkTexts(MinecraftServer server, List<String> problems) {
		List<String> said = new ArrayList<>();
		CommandSource console = new CommandSource() {
			@Override
			public void sendSystemMessage(Component message) {
				said.add(message.getString());
			}

			@Override
			public boolean acceptsSuccess() {
				return true;
			}

			@Override
			public boolean acceptsFailure() {
				return true;
			}

			@Override
			public boolean shouldInformAdmins() {
				return false;
			}
		};

		for (String command : List.of("oc system", "oc stars", "oc time", "oc galaxy", "oc terraform cradle")) {
			said.clear();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSource(console), command);
			String all = String.join(" | ", said);
			OuterCraft.LOGGER.info("Server check: /{} says: {}", command, all.substring(0, Math.min(all.length(), 200)));

			if (all.isBlank() || all.contains("outercraft.")) {
				problems.add("/" + command + " should answer in words: " + all);
			}
		}
	}

	private static void check(MinecraftServer server, double size, List<String> problems) {
		ServerLevel level = server.overworld();

		if (!(level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator)) {
			problems.add("the world is not a universe (level-type should be outercraft:universe)");
			return;
		}

		Universe universe = UniverseDimension.universe(level);
		OuterCraft.LOGGER.info("Server check: a {}x universe, {} blocks tall, {} bodies", universe.scale(), level.getHeight(), universe.bodies().size());

		if (Math.abs(generator.scale() - size) > 1e-9) {
			problems.add("the world is " + generator.scale() + "x, not the " + size + "x of outercraft-world-size");
		}

		// Another star's system too (Phase 7b), made on the server the first time it is asked for: the last one there is room for.
		int last = Galaxy.of(universe).reachable() - 1;
		Universe other = universe.systemFor(last);

		if (other == null) {
			problems.add("there should be room for system " + last);
			return;
		}

		OuterCraft.LOGGER.info("Server check: system {} of {} ({}), {} bodies", last, last + 1, other.star().name(), other.bodies().size());

		for (BodySpec body : Stream.concat(universe.bodies().stream(),
				Stream.of(other.body(SystemGenerator.arrival(other)))).toList()) {
			if (!body.hasSurface()) {
				continue;
			}

			FaceTransform top = body.faceTransform(CubeFace.POS_Y);
			int x = top.originX(), z = top.originZ();
			long start = System.nanoTime();
			LevelChunk chunk = (LevelChunk) level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
			int ground = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - top.originY() - body.halfWidth();
			OuterCraft.LOGGER.info("Server check: {}'s top face, ground {} blocks from the nominal surface, made in {} ms", body.name(), ground,
					(System.nanoTime() - start) / 1_000_000);

			if (Math.abs(ground) > body.terrainAmplitude() + 64) {
				problems.add(body.name() + "'s ground is " + ground + " blocks from its nominal surface");
			}
		}
	}
}
