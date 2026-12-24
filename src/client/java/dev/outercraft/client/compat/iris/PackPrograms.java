package dev.outercraft.client.compat.iris;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;

import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.include.AbsolutePackPath;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;

import dev.outercraft.OuterCraft;
import dev.outercraft.compat.shaderpacks.PackCloudOptions;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.universe.UniverseDimension;

/**
 * A pack's programs as Iris reads them, stage by stage, each with OuterCraft's changes (see {@link PackSourcePatches}), which go by the program.
 *
 * <p>One program that doesn't compile turns a whole pack off, and OuterCraft's changes are made to code it can't know (a pack of today with
 * a line written another way failed so, on 2026-12-23); so a pack that fails with them is loaded again as it is ({@link #pipeline}).
 */
public final class PackPrograms {
	/** While a pack's programs are read as they are. */
	private static boolean asItIs;
	/** Whether the pack is loaded for the universe, with its own clouds switched off for OuterCraft's (see {@link PackCloudOptions}): until a world is joined, for the one most likely to be. */
	private static boolean forUniverse = true;
	/** The player's settings of the pack that is loaded. */
	private static Map<String, String> chosen = Map.of();

	private PackPrograms() {
	}

	/** A dimension's programs of a pack, which can be read again as they are (see {@code ProgramSetMixin}). */
	public interface Again {
		/** The same programs without OuterCraft's changes; null if these have none. */
		@Nullable ProgramSet outercraft$asItIs();

		/** The same, but only if they have been asked for before. */
		@Nullable ProgramSet outercraft$readAsItIs();
	}

	/** A pack is being loaded, with these settings of the player's: gives those to load it with, for the kind of world the player is in. */
	public static Map<String, String> loading(Map<String, String> settings) {
		PackSourcePatches.packLoading();
		chosen = Map.copyOf(settings);
		forUniverse = inUniverse();
		return forUniverse ? PackCloudOptions.applied(settings) : settings;
	}

	/** Whether the pack is loaded for the universe, rather than for the game's own worlds. */
	public static boolean forUniverse() {
		return forUniverse;
	}

	/** Whether the pack that is loaded was loaded for another kind of world than the player is in. */
	public static boolean forAnotherWorld() {
		return forUniverse != inUniverse();
	}

	/** Whether the player is in one of OuterCraft's worlds; as before, where it makes no difference (in no world, or in a Nether or an End, which have no clouds). */
	private static boolean inUniverse() {
		ClientLevel level = Minecraft.getInstance().level;
		return level == null || level.dimension() == Level.NETHER || level.dimension() == Level.END ? forUniverse : UniverseDimension.is(level);
	}

	/** Iris saves these, what the pack was loaded with, as the player's settings of it: OuterCraft's own are taken out. */
	public static void saving(Map<Object, Object> settings) {
		if (forUniverse) {
			PackCloudOptions.restore(settings, chosen);
		}
	}

	/** Reads a pack's programs without OuterCraft's changes. */
	public static ProgramSet asItIs(Supplier<ProgramSet> read) {
		asItIs = true;

		try {
			return read.get();
		} finally {
			asItIs = false;
		}
	}

	/** What draws a dimension by a pack's programs; by those as they are, if it can't be made with OuterCraft's changes. */
	public static IrisRenderingPipeline pipeline(ProgramSet programs, Function<ProgramSet, IrisRenderingPipeline> make) {
		Again again = (Again) programs;
		ProgramSet plain = again.outercraft$readAsItIs();

		if (plain != null) {
			return make.apply(plain);
		}

		try {
			return make.apply(programs);
		} catch (RuntimeException e) {
			plain = again.outercraft$asItIs();

			if (plain == null) {
				throw e;
			}

			OuterCraft.LOGGER.warn("This shader pack does not work with OuterCraft's changes to it, and is loaded without them (planets, their nights and their clouds may look wrong with it): {}", e.getMessage());
			// (As Iris does before going on without a pack.)
			ShaderStorageBufferHolder.forceDeleteBuffers();
			PackSourcePatches.packLoading();
			return make.apply(plain);
		}
	}

	/** @param sources gives a stage's preprocessed source by its file in the pack, null where there is none */
	public static Function<AbsolutePackPath, @Nullable String> patched(Function<AbsolutePackPath, @Nullable String> sources) {
		return asItIs ? sources : new Changed(sources);
	}

	/** A pack's stages with OuterCraft's changes; {@link #sources} gives them as they are. */
	public record Changed(Function<AbsolutePackPath, @Nullable String> sources) implements Function<AbsolutePackPath, @Nullable String> {
		@Override
		public @Nullable String apply(AbsolutePackPath at) {
			String source = sources.apply(at), path = at.getPathString();
			int name = path.lastIndexOf('/') + 1, dot = path.lastIndexOf('.');

			if (dot < name) {
				return source;
			}

			String program = path.substring(name, dot), folder = path.substring(0, name);
			boolean fragment = path.endsWith(".fsh");

			// A pack with no use for the game's clouds leaves their program empty, or out: OuterCraft's wouldn't be drawn.
			if (forUniverse && program.equals(PackSourcePatches.CLOUDS) && (fragment || path.endsWith(".vsh"))) {
				String other = sources.apply(AbsolutePackPath.fromAbsolutePath(folder + program + (fragment ? ".vsh" : ".fsh")));
				String particles = sources.apply(AbsolutePackPath.fromAbsolutePath(folder + "gbuffers_textured.vsh"));

				if (PackSourcePatches.emptyClouds(fragment ? other : source, fragment ? source : other, particles)) {
					source = PackSourcePatches.ownClouds(source, fragment, particles, sources.apply(AbsolutePackPath.fromAbsolutePath(folder + "gbuffers_textured.fsh")));
				}
			}

			return source == null ? null : PackSourcePatches.patch(program, source);
		}
	}
}
