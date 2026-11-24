package dev.outercraft.environment;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

import dev.outercraft.universe.PlanetType.Air;

/**
 * Breathing thin air, reckoned the way the game reckons hunger. A player's air runs down a little all
 * the time, and faster the harder they work, at the same moments the game makes them hungrier:
 * <ul>
 *   <li>at rest, one every {@link #RESTING} ticks: eight times slower than under water;</li>
 *   <li>on the move, so much for every block gone on foot, swum or climbed: walking comes to five times
 *       slower than under water ({@link #WALKING}), sprinting to four ({@link #SPRINTING}). The game's
 *       hunger counts only sprinting, but walking in thin air is work too;</li>
 *   <li>whatever else makes a player hungry costs air by how much ({@link #PER_EXHAUSTION} for each unit
 *       of the game's exhaustion): a jump a little (1.1), a sprinting jump four times that, so that
 *       sprint-jumping comes to about half as fast as under water; a blow struck or taken 2.2; a block
 *       mined a tenth.</li>
 * </ul>
 * What is owed short of a whole breath is carried over, for each player on the server. Respiration
 * saves a breath as often as it does under water. None of it counts while a player loses no air at all
 * (in creative, or with Water Breathing or Conduit Power), and with their head under water the game's
 * own rate rules.
 */
public final class ThinAir {
	/** At rest, a breath every this many ticks. */
	static final int RESTING = 8;
	/** How fast a player walks and sprints on flat ground, in blocks a tick. */
	static final double WALK_SPEED = 0.21585, SPRINT_SPEED = 1.3 * WALK_SPEED;
	/** Air a block on the move, on top of resting's: walking comes to a breath every 5 ticks, sprinting every 4. */
	static final double WALKING = (1.0 / 5 - 1.0 / RESTING) / WALK_SPEED, SPRINTING = (1.0 / 4 - 1.0 / RESTING) / SPRINT_SPEED;
	/** Air for each unit of the game's food exhaustion, for anything but moving. */
	static final double PER_EXHAUSTION = 22;
	/** Never more than this much air owed, so nothing piles up. */
	static final double MOST_OWED = 20;

	/** Air each player owes short of whole breaths. */
	private static final Map<UUID, Double> OWED = new ConcurrentHashMap<>();
	/** Whether the game is counting a player's movement (whose hunger is counted here per block instead). Server thread only. */
	private static boolean moving;

	private ThinAir() {
	}

	/** Whether thin air is running a player's air down now (on the server). */
	public static boolean breathing(Player player) {
		return !player.level().isClientSide() && !player.getAbilities().invulnerable && !player.isEyeInFluid(FluidTags.WATER)
				&& !MobEffectUtil.hasWaterBreathing(player) && LocalAir.airAround(player) == Air.THIN;
	}

	/** Whether a player is in thin air with their head out of water, where it, not the game, decides how their air runs down. */
	public static boolean inThinAir(Player player) {
		return !player.isEyeInFluid(FluidTags.WATER) && LocalAir.airAround(player) == Air.THIN;
	}

	/** On the server, as the game counts a player's movement: air for the blocks gone on foot, swum or climbed. */
	public static void moved(ServerPlayer player, double dx, double dy, double dz) {
		moving = true;

		if (player.isPassenger() || !breathing(player)) {
			return;
		}

		double blocks;
		double perBlock = WALKING;

		if (player.isInWater()) {
			blocks = Math.sqrt(dx * dx + dy * dy + dz * dz);
		} else if (player.onClimbable()) {
			blocks = Math.max(0, dy);
		} else if (player.onGround()) {
			blocks = Math.sqrt(dx * dx + dz * dz);
			perBlock = player.isSprinting() ? SPRINTING : WALKING;
		} else {
			return;
		}

		owe(player, blocks * perBlock);
	}

	/** Once the game has counted a player's movement. */
	public static void movedOn() {
		moving = false;
	}

	/** On the server, whenever the game makes a player hungrier (but for moving, counted by the block): air by as much. */
	public static void tired(Player player, float exhaustion) {
		if (!moving && exhaustion > 0 && breathing(player)) {
			owe(player, exhaustion * PER_EXHAUSTION);
		}
	}

	private static void owe(Player player, double air) {
		if (air > 0) {
			OWED.merge(player.getUUID(), air, (owed, more) -> Math.min(MOST_OWED, owed + more));
		}
	}

	/** A player's air after a tick of thin air: a breath now and then at rest, and whatever whole breaths their work has run up. */
	public static int breathe(Player player, int supply) {
		int breaths = resting(player.tickCount) ? 1 : 0;
		Double owed = OWED.get(player.getUUID());

		if (owed != null && owed >= 1) {
			int whole = (int) Math.floor(owed);
			breaths += whole;
			OWED.put(player.getUUID(), owed - whole);
		}

		double bonus = player.getAttributeValue(Attributes.OXYGEN_BONUS);
		int lost = 0;

		for (int i = 0; i < breaths; i++) {
			lost += bonus <= 0 || player.getRandom().nextDouble() < 1 / (bonus + 1) ? 1 : 0;
		}

		return supply - lost;
	}

	/** Whether a resting breath is taken on this tick of a player's life. */
	static boolean resting(int tick) {
		return Math.floorMod(tick, RESTING) == 0;
	}

	/** Air a tick, on average, moving this many blocks a tick on the ground, walking or sprinting. */
	static double perTick(double blocksPerTick, boolean sprinting) {
		return 1.0 / RESTING + blocksPerTick * (sprinting ? SPRINTING : WALKING);
	}

	/** When a player leaves: forgets what they owed. */
	public static void forget(ServerPlayer player) {
		OWED.remove(player.getUUID());
	}
}
