package dev.outercraft.client.render;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.LongArrayList;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.lod.GroundPatch;
import dev.outercraft.lod.GroundRegions;
import dev.outercraft.lod.RealGroundPayload;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * What the server has said planets' chunks really look like from afar (see {@link dev.outercraft.lod.RealGround}), for
 * the far ground's patches. Kept on disk too, for each world (in the game's folder, under
 * {@code outercraft/far_ground}), so that coming back the far ground is as detailed at once as it was
 * when left; the server sends it all again anyway, and what it sends wins. Read from the far ground's
 * worker threads.
 */
public final class KnownGround implements GroundPatch.Known {
	static final KnownGround INSTANCE = new KnownGround();

	/** What has been heard is written out this often, in milliseconds, and when the world is left. */
	private static final long SAVE_EVERY = 60_000;

	private static final ExecutorService FILES = GroundRegions.thread("OuterCraft far ground cache");

	static {
		// Left the world: what was heard is written out, and let go of.
		WorldMemory.ofClient(() -> INSTANCE.close());
	}

	/** The universe's being played in; null before the server has said which that is. */
	private volatile @Nullable GroundRegions regions;
	private long savedAt;

	/** For tests: how many chunks have been heard of (or read from disk). */
	public static int heard() {
		return heardChunks().size();
	}

	/** For tests: the chunks heard of. */
	public static Set<Long> heardChunks() {
		GroundRegions regions = INSTANCE.regions;
		return regions == null ? Set.of() : regions.chunks();
	}

	/** For tests: a chunk's summary as it was heard; null for none. */
	public static int @Nullable [] summary(long chunk) {
		return INSTANCE.chunk(chunk);
	}

	/** For tests: writes out what has been heard now, and says where it went. */
	public static @Nullable Path saveNow() {
		GroundRegions regions = INSTANCE.regions;
		INSTANCE.close();
		INSTANCE.regions = regions;
		return regions == null ? null : regions.folder();
	}

	private KnownGround() {
	}

	@Override
	public int @Nullable [] chunk(long pos) {
		GroundRegions regions = this.regions;
		return regions == null ? null : regions.ask(pos);
	}

	/** Joined a world: what was kept of it on disk is read once the server has said which universe it is ({@link #universe}). Render thread. */
	public static void joined(Minecraft minecraft) {
		INSTANCE.close();
		INSTANCE.savedAt = System.currentTimeMillis();
	}

	/**
	 * The server has said what its universe is: from now on what was kept on disk of it is read as it is
	 * wanted. Kept apart for each world and the universe it was made with (its seed, size and orbits), so
	 * that a new world in a save folder (or at a server's address) that an old one had does not start
	 * out showing the old one's ground (found on 2026-12-02); what was kept of the old one is dropped.
	 * Render thread.
	 */
	public static void universe(Minecraft minecraft, Universe universe) {
		// Each galaxy's kept apart (Phase 7f).
		String world = worldName(minecraft) + (universe.galaxy() == 0 ? "" : "-galaxy" + universe.galaxy());
		BodySpec home = universe.home();
		long made = home.seed() * 0x9E37_79B9_7F4A_7C15L + Double.doubleToLongBits(home.scale()) * 31 + Double.doubleToLongBits(universe.orbits());
		Path all = minecraft.gameDirectory.toPath().resolve("outercraft").resolve("far_ground"), folder = all.resolve(world + "-" + Long.toHexString(made));

		if (INSTANCE.regions != null && folder.equals(INSTANCE.regions.folder())) {
			return;
		}

		// Come into another galaxy: the last one's is written out and let go of, or its chunks would be drawn at the same
		// places on this one's planets.
		INSTANCE.close();
		INSTANCE.regions = new GroundRegions(folder, FILES);
		FILES.execute(() -> dropOthers(all, world, folder));
	}

	/** Deletes what was kept of other universes once played under this world's name (and from before they were told apart). */
	private static void dropOthers(Path all, String world, Path keep) {
		if (!Files.isDirectory(all)) {
			return;
		}

		try (var folders = Files.list(all)) {
			for (Path other : folders.filter(path -> !path.equals(keep) && Files.isDirectory(path)
					&& (path.getFileName().toString().equals(world) || path.getFileName().toString().matches(Pattern.quote(world) + "-[0-9a-f]+"))).toList()) {
				try (var files = Files.list(other)) {
					for (Path file : files.toList()) {
						Files.deleteIfExists(file);
					}
				}

				Files.deleteIfExists(other);
			}
		} catch (IOException e) {
			OuterCraft.LOGGER.warn("Could not drop the far ground kept of an old world in {}", all, e);
		}
	}

	/** A name for the world being played, for its folder: the save's folder for one played here, else the server's address. */
	private static String worldName(Minecraft minecraft) {
		MinecraftServer local = minecraft.getSingleplayerServer();
		ServerData remote = minecraft.getCurrentServer();
		Path save = local == null ? null : local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
		String name = save != null ? "local-" + save : remote != null ? "server-" + remote.ip : "unknown";
		return name.replaceAll("[^A-Za-z0-9._-]", "_");
	}

	/**
	 * The server has sent some chunks' summaries. Render thread, which waits for no file (reading one here, as at first, held up
	 * the frame by tens of milliseconds just after a crossing, when a whole new face's regions are heard of at once; found on
	 * 2026-12-02): what is on disk round them is read in the background, and never put over what was heard.
	 */
	public static void heard(RealGroundPayload payload) {
		GroundRegions regions = INSTANCE.regions;

		if (regions == null) {
			return;
		}

		LongArrayList otherwise = new LongArrayList();

		for (int k = 0; k < payload.chunks().length; k++) {
			long chunk = payload.chunks()[k];
			int[] summary = payload.summaries()[k];

			// (Come back to a world, the server tells of everything again, most of it as it was when left.)
			if (regions.ready(chunk) && Arrays.equals(regions.now(chunk), summary)) {
				continue;
			}

			regions.put(chunk, summary);
			otherwise.add(chunk);
		}

		if (!otherwise.isEmpty()) {
			GroundRings.heardReal(otherwise.toLongArray());
		}

		if (System.currentTimeMillis() - INSTANCE.savedAt > SAVE_EVERY) {
			INSTANCE.savedAt = System.currentTimeMillis();
			regions.save();
		}
	}

	/** Writes out what was heard, waiting for it (the world may be opened again at once), and lets go of it. */
	private void close() {
		GroundRegions regions = this.regions;
		this.regions = null;

		if (regions != null) {
			regions.save();
			regions.finish();
		}
	}
}
