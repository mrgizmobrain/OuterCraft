package dev.outercraft.test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import dev.outercraft.OuterCraft;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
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
 * {@link ChunkPrints}).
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
