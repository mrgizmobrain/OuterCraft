package dev.outercraft.environment;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.joml.Vector3d;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.FrozenCaverns;

/**
 * A frozen world's cold. Out in its crust (anywhere above its warm depths, see
 * {@link FrozenCaverns#warmBelow}) a player in survival or adventure freezes as in powder snow: the
 * game's frost creeps over the screen, and once frozen through the cold hurts (the game's freezing
 * damage). Bare, that takes {@link #BARE_SECONDS} seconds; each piece of leather armor slows it by a
 * quarter, and a full set keeps the cold out. Near heat (a block of {@link #WARMS}: fire, lit
 * campfires and furnaces, lava, magma) or burning, it thaws instead, as it does anywhere else. As
 * the world is terraformed the cold eases, and once it is all the way there is none (see
 * {@link Terraforming#cold}).
 *
 * <p>The game itself takes {@value #GAME_THAW} ticks of frost off every tick out of powder snow, so the
 * cold adds those back first. It hurts as the game would; where some leather keeps the game from it
 * (any one piece makes the game treat a player as unable to freeze), the cold hurts here instead.
 */
public final class Cold {
	/** Blocks that keep a frozen world's cold off a player near them (lit, where they can be unlit). */
	public static final TagKey<Block> WARMS = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "warms"));
	/** Bare, a player freezes through in this many seconds. */
	static final double BARE_SECONDS = 30;
	/** How far round a player heat reaches: across, and up or down. */
	private static final int HEAT_ACROSS = 3, HEAT_UP = 2;
	/** Heat is looked for every this many ticks. */
	private static final int HEAT_EVERY = 10;
	/** Frost the game takes off a player each tick out of powder snow. */
	private static final int GAME_THAW = 2;
	/** Once frozen through, the cold hurts this much every this many ticks (as powder snow does). */
	private static final int HURT_EVERY = 40;
	private static final float HURT = 1;
	/** The warning that it is freezing is shown at most this often (ticks). */
	private static final int WARN_EVERY = 2400;
	private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

	/** Each freezing player's part of a tick of frost carried over, whether heat was near when last looked, and when they were last warned. */
	private static final Map<UUID, Double> CARRY = new HashMap<>();
	private static final Map<UUID, Boolean> NEAR_HEAT = new HashMap<>();
	private static final Map<UUID, Long> WARNED = new HashMap<>();

	private Cold() {
	}

	/** Once a tick for each level: freezes the players out in a frozen world's cold. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		long time = level.getGameTime();

		for (ServerPlayer player : level.players()) {
			UUID id = player.getUUID();
			double rate = rate(level, player, time);

			if (rate <= 0) {
				CARRY.remove(id);
				continue;
			}

			double carry = CARRY.getOrDefault(id, 0.0) + rate;
			int add = (int) carry;
			CARRY.put(id, carry - add);
			int required = player.getTicksRequiredToFreeze(), frozen = player.getTicksFrozen();

			if (frozen == 0 && time - WARNED.getOrDefault(id, Long.MIN_VALUE / 2) > WARN_EVERY) {
				WARNED.put(id, time);
				player.sendOverlayMessage(Component.translatable("outercraft.cold"));
			}

			player.setTicksFrozen(Math.min(required + GAME_THAW, frozen + GAME_THAW + add));

			if (!player.canFreeze() && frozen >= required && time % HURT_EVERY == 0) {
				player.hurtServer(level, level.damageSources().freeze(), HURT);
			}
		}
	}

	/** How fast a player freezes where they are, in ticks of frost a tick; 0 where they do not. */
	private static double rate(ServerLevel level, ServerPlayer player, long time) {
		if (!player.gameMode().isSurvival() || player.isOnFire() || player.isInLava()) {
			return 0;
		}

		Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());

		if (frame == null || !frame.isFace() || !PlanetTraits.is(frame.body(), PlanetTraits::frozen)) {
			return 0;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d());
		double depth = frame.body().halfWidth() - CubeFace.height(p.x, p.y, p.z);

		if (depth >= FrozenCaverns.of(frame.body()).warmBelow()) {
			return 0;
		}

		UUID id = player.getUUID();
		Boolean heat = NEAR_HEAT.get(id);

		if (heat == null || (time + id.hashCode()) % HEAT_EVERY == 0) {
			heat = nearHeat(level, player.blockPosition());
			NEAR_HEAT.put(id, heat);
		}

		if (heat) {
			return 0;
		}

		int leather = 0;

		for (EquipmentSlot slot : ARMOR) {
			leather += player.getItemBySlot(slot).is(ItemTags.FREEZE_IMMUNE_WEARABLES) ? 1 : 0;
		}

		// The cold eases as the world is terraformed.
		return perTick(leather, player.getTicksRequiredToFreeze()) * Terraforming.cold(Terraforming.progress(frame.body()));
	}

	/**
	 * Frost a tick with this many pieces of leather armor on: frozen through (the game's mark,
	 * {@code required}) in {@link #BARE_SECONDS} seconds bare, each piece taking a quarter off, none
	 * with all four.
	 */
	static double perTick(int leather, int required) {
		return required / (BARE_SECONDS * 20) * Math.max(0, 1 - 0.25 * leather);
	}

	/** Whether a block that gives heat (lit, where it can be unlit) is near a place. */
	private static boolean nearHeat(ServerLevel level, BlockPos at) {
		for (BlockPos pos : BlockPos.betweenClosed(at.offset(-HEAT_ACROSS, -HEAT_UP, -HEAT_ACROSS), at.offset(HEAT_ACROSS, HEAT_UP + 1, HEAT_ACROSS))) {
			BlockState state = level.getBlockState(pos);

			if (state.is(WARMS) && (!state.hasProperty(BlockStateProperties.LIT) || state.getValue(BlockStateProperties.LIT))) {
				return true;
			}
		}

		return false;
	}

	/** Forgets a player who has left. */
	public static void forget(ServerPlayer player) {
		CARRY.remove(player.getUUID());
		NEAR_HEAT.remove(player.getUUID());
		WARNED.remove(player.getUUID());
	}
}
