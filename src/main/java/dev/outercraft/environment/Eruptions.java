package dev.outercraft.environment;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Blocks;

import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.VolcanoField;

/**
 * Volcanoes erupting (see {@link VolcanoField}): each on its own clock (the level's game time), so
 * clients draw the plume of smoke and ash at the same moments without being told. While one erupts
 * near a player it throws lava bombs, blocks of magma that arc out over its sides and land where they
 * fall, hurting what they land on; it booms as it starts and its lava pops as it goes.
 */
public final class Eruptions {
	/** Bombs fly only from volcanoes this near a player (blocks, through the body). */
	static final double NEAR = 96;
	/** A volcano of this base radius throws a bomb every {@link #EVERY} ticks; smaller ones fewer, bigger more. */
	public static final double USUAL_RADIUS = 20;
	static final int EVERY = 8;
	/** Bombs land from this to this many base radii from the middle. */
	static final double NEAREST_LANDING = 0.5, FARTHEST_LANDING = 2;
	/** How fast a bomb leaves the crater upward, blocks a tick, at the least and the most. */
	static final double SLOWEST_UP = 0.6, FASTEST_UP = 1.1;
	/** A falling block's pull downward in the game's own gravity, blocks a tick each tick. */
	private static final double FALLING_GRAVITY = 0.04;

	private Eruptions() {
	}

	/** Once a tick for each level: volcanoes erupting near players throw bombs, and boom and pop. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		long time = level.getGameTime();
		Set<VolcanoField.Volcano> done = new HashSet<>();

		for (ServerPlayer player : level.players()) {
			Frame frame = Universe.layout().frameAt(player.getX(), player.getZ());

			if (frame == null || !frame.isFace()) {
				continue;
			}

			PlanetTerrain terrain = PlanetTerrain.of(frame.body());
			VolcanoField volcanoes = terrain.volcanoes();

			if (volcanoes == null) {
				continue;
			}

			org.joml.Vector3d at = frame.transform().plotToBody(new org.joml.Vector3d(player.getX(), player.getY(), player.getZ()), new org.joml.Vector3d());

			for (VolcanoField.Volcano v : volcanoes.volcanoes()) {
				// Near the player through the body's own space, so also from over an edge.
				if (!v.erupting(time) || at.distanceSquared(v.x(), v.y(), v.z()) > NEAR * NEAR || !done.add(v)) {
					continue;
				}

				FaceTransform t = frame.body().faceTransform(v.face());
				double x = t.originX() + v.lx(), z = t.originZ() + v.lz();

				BlockPos vent = BlockPos.containing(x, t.originY() + frame.body().halfWidth() + summit(terrain, v), z);

				if (level.isLoaded(vent)) {
					erupt(level, v, vent, Math.floorMod(time + v.phase(), v.period()), BodyGravity.factor(frame.body()));
				}
			}
		}
	}

	/** The top of what fills a volcano's crater at its middle (its lava, or its floor), as {@link PlanetTerrain#groundOffset} measures it. */
	public static int summit(PlanetTerrain terrain, VolcanoField.Volcano v) {
		int ground = terrain.groundOffset(v.face(), (int) Math.floor(v.lx()), (int) Math.floor(v.lz()));
		int lava = terrain.lavaTop(v.face(), (int) Math.floor(v.lx()), (int) Math.floor(v.lz()), ground);
		return lava == PlanetTerrain.NO_GROUND ? ground : Math.max(ground, lava);
	}

	/** One tick of an eruption, this many ticks into it. */
	private static void erupt(ServerLevel level, VolcanoField.Volcano v, BlockPos vent, long into, double gravity) {
		RandomSource random = level.getRandom();

		if (into == 0) {
			level.playSound(null, vent, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 6, 0.5f);
		}

		if (into % 20 == 0) {
			level.playSound(null, vent, SoundEvents.LAVA_POP, SoundSource.BLOCKS, 2, 0.6f + 0.3f * random.nextFloat());
		}

		int every = Math.max(2, (int) Math.round(EVERY * USUAL_RADIUS / v.radius()));

		if (into % every == 0) {
			bomb(level, v, vent, random, gravity);
		}
	}

	/** A lava bomb out of a volcano's crater, flying off in any direction to land on or round its sides. */
	private static void bomb(ServerLevel level, VolcanoField.Volcano v, BlockPos vent, RandomSource random, double gravity) {
		BlockPos from = vent.above();

		for (int i = 0; i < 3 && !level.getBlockState(from).isAir(); i++) {
			from = from.above();
		}

		if (!level.getBlockState(from).isAir()) {
			return;
		}

		double up = SLOWEST_UP + (FASTEST_UP - SLOWEST_UP) * random.nextDouble();
		// About how long it is in the air, and so how fast it must go out to land where it is meant to.
		double flight = 2 * up / (FALLING_GRAVITY * gravity), landing = v.radius() * (NEAREST_LANDING + (FARTHEST_LANDING - NEAREST_LANDING) * random.nextDouble());
		double out = landing / (0.75 * flight), angle = random.nextDouble() * 2 * Math.PI;
		FallingBlockEntity bomb = FallingBlockEntity.fall(level, from, Blocks.MAGMA_BLOCK.defaultBlockState());
		bomb.setDeltaMovement(Math.cos(angle) * out, up, Math.sin(angle) * out);
		bomb.setHurtsEntities(1.5f, 12);
	}
}
