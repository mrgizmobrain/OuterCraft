package dev.outercraft.item;

import java.util.Locale;
import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.physics.ThrusterPush;

/**
 * A hand-held thruster: while use is held down it pushes you the way you are looking, burning fuel
 * the whole time, so you choose exactly how much thrust to spend. Each tier has its own recipe: tier I
 * is two flight-3 firework rockets and a stone button in copper; each tier after it is the tier below
 * on top of two rockets in iron (II), two blaze rods in iron blocks (III), or two TNT in netherite
 * (IV). Each tier holds a minute more fuel than the one below (tier I one minute, IV four). Refueled
 * by crafting it with one to eight gunpowder, 5 seconds each. How hard each tier pushes, and why, is
 * in {@link ThrusterPush}. Holding attack instead fires it in reverse ({@link ReverseThrust}).
 *
 * <p>Players move themselves, so the thrust is applied on the player's own client (with the view's
 * tilt in space); the server burns the fuel and makes the noise.
 */
public final class ThrusterItem extends Item implements FuelTank {
	public ThrusterItem(Properties properties) {
		super(properties);
	}

	/** Ticks of burn in a full tank of a tier: a minute for each tier. */
	public static int capacity(int tier) {
		return FuelTank.thrusterCapacity(tier);
	}

	@Override
	public int capacity(ItemStack stack) {
		return capacity(tier(stack));
	}

	public static int tier(ItemStack stack) {
		return Math.clamp(stack.getOrDefault(OuterCraftItems.THRUST, 1), 1, ThrusterPush.MAX_TIER);
	}

	public static int fuel(ItemStack stack) {
		return Math.clamp(stack.getOrDefault(OuterCraftItems.FUEL, 0), 0, capacity(tier(stack)));
	}

	/** Speed added per tick of burn at a tier. */
	public static double thrust(int tier) {
		return ThrusterPush.perTick(tier);
	}

	/** A thruster of a tier with a full tank. */
	public static ItemStack full(int tier) {
		ItemStack stack = new ItemStack(OuterCraftItems.THRUSTER);
		stack.set(OuterCraftItems.THRUST, Math.clamp(tier, 1, ThrusterPush.MAX_TIER));
		stack.set(OuterCraftItems.FUEL, capacity(tier));
		return stack;
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (fuel(player.getItemInHand(hand)) <= 0) {
			player.playSound(SoundEvents.DISPENSER_FAIL, 0.6F, 1.4F);
			return InteractionResult.FAIL;
		}

		player.startUsingItem(hand);

		if (!level.isClientSide()) {
			level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 0.6F, 1.0F);
		}

		return InteractionResult.CONSUME;
	}

	@Override
	public int getUseDuration(ItemStack stack, LivingEntity user) {
		return 72000;
	}

	@Override
	public ItemUseAnimation getUseAnimation(ItemStack stack) {
		return ItemUseAnimation.NONE;
	}

	/** Every tick the use button is held: one tick of thrust. */
	@Override
	public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int ticksRemaining) {
		if (!(entity instanceof Player player)) {
			return;
		}

		int fuel = fuel(stack);

		if (fuel <= 0) {
			player.stopUsingItem();
			return;
		}

		int tier = tier(stack);
		Vec3 look = player.getLookAngle();

		if (level.isClientSide()) {
			// Under a ceiling never faster than a rocket can make you go, unless you were already; in space no limit.
			Vec3 before = player.getDeltaMovement();
			Vec3 after = before.add(look.scale(thrust(tier)));
			double limit = Math.max(SpacePhysics.speedLimit(player), before.length());

			if (after.length() > limit) {
				after = after.normalize().scale(limit);
			}

			player.setDeltaMovement(after);

			// Out in space, how fast, how far it takes to stop (thrusting the other way) and what is ahead.
			if (ticksRemaining % 5 == 0) {
				net.minecraft.network.chat.Component readout = dev.outercraft.pack.FlightReadout.line(player, stack.getHoverName(), fuel / 20.0, thrust(tier));

				if (readout != null) {
					player.sendOverlayMessage(readout);
				}
			}

			return;
		}

		if (!player.getAbilities().instabuild) {
			stack.set(OuterCraftItems.FUEL, fuel - 1);
		}

		// Thrusting upwards breaks a fall, as a rocket landing does.
		if (look.y > 0.3) {
			player.resetFallDistance();
		}

		int burning = getUseDuration(stack, player) - ticksRemaining;

		if (burning % 6 == 5) {
			level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 0.25F, 0.8F + 0.2F * tier);
		}

		((ServerLevel) level).sendParticles(ParticleTypes.FIREWORK, player.getX() - look.x, player.getY() + 0.8 - look.y, player.getZ() - look.z, tier,
				0.08, 0.08, 0.08, 0.03);
	}

	@Override
	public Component getName(ItemStack stack) {
		return Component.translatable("item.outercraft.thruster.tiered", Component.translatable("enchantment.level." + tier(stack)));
	}

	@Override
	public boolean isBarVisible(ItemStack stack) {
		return fuel(stack) < capacity(stack);
	}

	@Override
	public int getBarWidth(ItemStack stack) {
		return Math.round(13.0F * fuel(stack) / capacity(stack));
	}

	@Override
	public int getBarColor(ItemStack stack) {
		return 0xFFA040;
	}

	@Override
	@SuppressWarnings("deprecation")
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> builder, TooltipFlag flag) {
		builder.accept(Component.translatable("item.outercraft.thruster.fuel", String.format(Locale.ROOT, "%.1f", fuel(stack) / 20.0), capacity(stack) / 20)
				.withStyle(ChatFormatting.GRAY));
		builder.accept(Component.translatable("item.outercraft.thruster.reverse_hint").withStyle(ChatFormatting.DARK_GRAY));
	}
}
