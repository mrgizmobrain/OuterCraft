package dev.outercraft.client.compat.iris;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.include.AbsolutePackPath;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;

import dev.outercraft.OuterCraft;
import dev.outercraft.compat.shaderpacks.PackBend;
import dev.outercraft.compat.shaderpacks.PackCloudOptions;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;
import dev.outercraft.universe.UniverseDimension;

/**
 * A pack's programs as Iris reads them, stage by stage, each with OuterCraft's changes (see {@link PackSourcePatches}), which go by the program.
 *
 * <p>One program that doesn't compile turns a whole pack off, and OuterCraft's changes are made to code it can't know (a pack of today with
 * a line written another way failed so, on 2026-12-23); so a pack that fails with them is loaded again as it is ({@link #pipeline}).
 *
 * <p>What draws planets as balls ({@link PackBend}) is put in later, as Iris makes a program of the stages: a pack has one program for many
 * things, and only those Iris makes of it for the ground, water and clouds are to bend anything.
 */
public final class PackPrograms {
	/** While a pack's programs are read as they are. */
	private static boolean asItIs;
	/** Whether the pack is loaded for the universe, with its own clouds switched off for OuterCraft's (see {@link PackCloudOptions}): until a world is joined, for the one most likely to be. */
	private static boolean forUniverse = true;
	/** The player's settings of the pack that is loaded. */
	private static Map<String, String> chosen = Map.of();
	/** What blocks and the far ground are drawn by, and their shadows. */
	private static final Set<ShaderKey> GROUND = EnumSet.of(ShaderKey.SODIUM_TERRAIN_SOLID, ShaderKey.SODIUM_TERRAIN_CUTOUT, ShaderKey.SODIUM_TERRAIN_TRANSLUCENT,
			ShaderKey.SHADOW_SODIUM_TERRAIN_SOLID, ShaderKey.SHADOW_SODIUM_TERRAIN_CUTOUT, ShaderKey.SHADOW_SODIUM_TERRAIN_TRANSLUCENT, ShaderKey.TERRAIN_SOLID,
			ShaderKey.TERRAIN_CUTOUT, ShaderKey.TERRAIN_TRANSLUCENT, ShaderKey.SHADOW_TERRAIN_CUTOUT, ShaderKey.SHADOW_TRANSLUCENT);
	/** While programs are made: whether planets are to be drawn as balls by them, and whether one of them couldn't be changed so. */
	private static boolean bending, missed;
	/** What draws a dimension by programs that only draw planets as cubes. */
	private static final Set<IrisRenderingPipeline> CUBES = Collections.newSetFromMap(new WeakHashMap<>());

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

	/**
	 * What draws a dimension by a pack's programs: if it can't be made with OuterCraft's changes, by those without what draws planets as
	 * balls, and if that doesn't help, by those as they are.
	 */
	public static IrisRenderingPipeline pipeline(ProgramSet programs, Function<ProgramSet, IrisRenderingPipeline> make) {
		Again again = (Again) programs;
		ProgramSet plain = again.outercraft$readAsItIs();

		if (plain != null) {
			return made(plain, make, false);
		}

		if (forUniverse) {
			try {
				return made(programs, make, true);
			} catch (RuntimeException e) {
				OuterCraft.LOGGER.warn("This shader pack does not work with what makes planets round, and draws them as the cubes they are: {}", e.getMessage());
				startAgain();
			}
		}

		try {
			return made(programs, make, false);
		} catch (RuntimeException e) {
			plain = again.outercraft$asItIs();

			if (plain == null) {
				throw e;
			}

			OuterCraft.LOGGER.warn("This shader pack does not work with OuterCraft's changes to it, and is loaded without them (planets, their nights and their clouds may look wrong with it): {}", e.getMessage());
			startAgain();
			PackSourcePatches.packLoading();
			return made(plain, make, false);
		}
	}

	/** As Iris does before going on without a pack that couldn't be loaded. */
	private static void startAgain() {
		ShaderStorageBufferHolder.forceDeleteBuffers();
	}

	private static IrisRenderingPipeline made(ProgramSet programs, Function<ProgramSet, IrisRenderingPipeline> make, boolean round) {
		bending = round;
		missed = false;

		try {
			IrisRenderingPipeline pipeline = make.apply(programs);

			if (!round || missed) {
				CUBES.add(pipeline);
			}

			return pipeline;
		} finally {
			bending = false;
		}
	}

	/** The vertex stage Iris makes a program of ({@code key}: what for), or null where there is none; made to draw planets as balls where it draws one's ground or clouds. */
	public static @Nullable String bent(ShaderKey key, @Nullable String vertex) {
		boolean clouds = key == ShaderKey.CLOUDS_SODIUM;

		if (!bending || vertex == null || !clouds && !GROUND.contains(key)) {
			return vertex;
		}

		String bent = PackBend.bent(vertex, clouds);

		if (bent == null) {
			if (!missed) {
				OuterCraft.LOGGER.warn("This shader pack's {} is not as expected: planets are drawn as the cubes they are with it", key);
			}

			missed = true;
			return vertex;
		}

		return bent;
	}

	/** Whether planets can be drawn as balls now: not with a pack whose programs couldn't be made to. */
	public static boolean drawsBalls() {
		return !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline) || !CUBES.contains(pipeline);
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
