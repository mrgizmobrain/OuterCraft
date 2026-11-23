package dev.outercraft.item;

import java.util.Locale;
import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

/**
 * A rocket pack, worn in the chest slot like an elytra. Where nothing holds you (weightless, or out in
 * space) the movement keys, jump and sneak fire it along your own forward, sideways and up, and the
 * brake key slows you to a stop beside whatever you are near. On the ground of a planet it does
 * nothing. How it pushes is in {@link dev.outercraft.pack.RocketPack}; it holds five minutes of fuel
 * and is refueled as a Thruster is, with one to eight gunpowder, 5 seconds each.
 */
public final class RocketPackItem extends Item implements FuelTank {
	/** Ticks of burn in a full tank: five minutes. */
	public static final int CAPACITY = 6000;

	public RocketPackItem(Properties properties) {
		super(properties);
	}

	@Override
	public int capacity(ItemStack stack) {
		return CAPACITY;
	}

	/** The rocket pack someone is wearing, or an empty stack. */
	public static ItemStack worn(LivingEntity entity) {
		ItemStack chest = entity.getItemBySlot(EquipmentSlot.CHEST);
		return chest.getItem() instanceof RocketPackItem ? chest : ItemStack.EMPTY;
	}

	/** A rocket pack with a full tank. */
	public static ItemStack full() {
		ItemStack stack = new ItemStack(OuterCraftItems.ROCKET_PACK);
		stack.set(OuterCraftItems.FUEL, CAPACITY);
		return stack;
	}

	@Override
	public boolean isBarVisible(ItemStack stack) {
		return FuelTank.fuel(stack) < CAPACITY;
	}

	@Override
	public int getBarWidth(ItemStack stack) {
		return Math.round(13.0F * FuelTank.fuel(stack) / CAPACITY);
	}

	@Override
	public int getBarColor(ItemStack stack) {
		return 0xFFA040;
	}

	@Override
	@SuppressWarnings("deprecation")
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> builder, TooltipFlag flag) {
		builder.accept(Component.translatable("item.outercraft.thruster.fuel", String.format(Locale.ROOT, "%.1f", FuelTank.fuel(stack) / 20.0), CAPACITY / 20)
				.withStyle(ChatFormatting.GRAY));
		builder.accept(Component.translatable("item.outercraft.rocket_pack.hint").withStyle(ChatFormatting.DARK_GRAY));
	}
}
