package dev.outercraft.test;

import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Fingerprints of whole chunks as a real server makes them, for a change to the generator's code that should change nothing it
 * makes: {@code gradlew runServerCheck -Psize=1.5 -Pprints} before and after it, and the lines starting with {@link #LINE} should
 * be the same. The world's seed is always the same one. Of each place, what the ground is (as soon as it is laid out) and what it is
 * once decorated (trees, ores and the like, which chunks side by side may put down in either order: a few of those can differ from
 * one run to the next with nothing changed).
 */
final class ChunkPrints {
	static final String LINE = "Chunks' fingerprint:";
	/** Systems besides home's: enough of them for every kind of world, moon and star. */
	private static final int[] SYSTEMS = {1, 2, 3, 5, 40};
	/**
	 * Where: on which face, and where on it in shares of its half width. Well inside it (not in its middle, whose chunks {@link ServerCheck}
	 * has had decorated by now), near an edge, near a corner, and in the middle of a side. (Not many more: a server that is not ticking lets go of none of the chunks made round each, some hundreds of them.)
	 */
	private record Place(CubeFace face, double x, double z) {
	}

	private static final List<Place> PLACES = List.of(new Place(CubeFace.POS_Y, 0.4, -0.35), new Place(CubeFace.POS_Y, -0.95, 0.3), new Place(CubeFace.POS_Y, 0.93, -0.94),
			new Place(CubeFace.NEG_X, 0.1, -0.1));

	private ChunkPrints() {
	}

	/** Makes and prints them, on the server's thread. */
	static void print(MinecraftServer server) {
		ServerLevel level = server.overworld();
		Universe home = UniverseDimension.universe(level);
		CRC32 all = new CRC32();
		List<Universe> systems = new ArrayList<>(List.of(home));

		for (int number : SYSTEMS) {
			systems.add(home.systemFor(number));
		}

		for (Universe system : systems) {
			for (BodySpec body : system.bodies()) {
				List<ChunkPos> chunks = new ArrayList<>();

				for (Place place : PLACES) {
					FaceTransform map = body.faceTransform(place.face());
					int x = map.originX() + (int) (place.x() * body.halfWidth()), z = map.originZ() + (int) (place.z() * body.halfWidth());
					chunks.add(new ChunkPos(x >> 4, z >> 4));
				}

				print(level, system, body.name(), chunks, all);
			}

			for (OrbitingPlot plot : system.plots().stream().limit(3).toList()) {
				// (Round its middle as well, which in an asteroid cluster is empty.)
				int x = plot.transform().originX() >> 4, z = plot.transform().originZ() >> 4;
				print(level, system, plot.name(), List.of(new ChunkPos(x, z), new ChunkPos(x + 2, z), new ChunkPos(x - 2, z + 1), new ChunkPos(x + 1, z - 2), new ChunkPos(x - 1, z + 3)), all);
			}
		}

		OuterCraft.LOGGER.info("{} all ground together: {}", LINE, hex(all));
	}

	private static void print(ServerLevel level, Universe system, String name, List<ChunkPos> chunks, CRC32 all) {
		// (All of the ground first: a chunk being decorated puts leaves and the like into those beside it.)
		List<String> ground = chunks.stream().map(chunk -> hex(print(level, chunk, ChunkStatus.TERRAIN, all))).toList();
		List<String> decorated = chunks.stream().map(chunk -> hex(print(level, chunk, ChunkStatus.FEATURES, null))).toList();
		OuterCraft.LOGGER.info("{} system {}, {}: ground {}, decorated {}", LINE, system.system(), name, String.join(" ", ground), String.join(" ", decorated));
	}

	private static String hex(CRC32 crc) {
		return String.format("%08x", crc.getValue());
	}

	private static CRC32 print(ServerLevel level, ChunkPos pos, ChunkStatus as, @Nullable CRC32 all) {
		LevelChunkSection[] sections = level.getChunk(pos.x(), pos.z(), as, true).getSections();
		CRC32 crc = new CRC32();

		for (int i = 0; i < sections.length; i++) {
			if (sections[i].hasOnlyAir()) {
				continue;
			}

			crc.update(i);

			for (int cell = 0; cell < 16 * 16 * 16; cell++) {
				int id = Block.BLOCK_STATE_REGISTRY.getId(sections[i].getBlockState(cell & 15, cell >> 8, cell >> 4 & 15));
				crc.update(id);
				crc.update(id >> 8);
			}
		}

		for (int shift = 0; all != null && shift < 32; shift += 8) {
			all.update((int) (crc.getValue() >> shift));
		}

		return crc;
	}
}
