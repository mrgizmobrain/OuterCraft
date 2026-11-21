package dev.outercraft.item;

import net.minecraft.world.item.ItemStack;

/**
 * Something that burns gunpowder: a Thruster or a rocket pack. Its fuel is kept as ticks of burn in
 * {@link OuterCraftItems#FUEL}, and crafting it with gunpowder tops it up (see {@link ThrusterRecipes}).
 */
public interface FuelTank {
	/** Ticks of burn in a full tank. */
	int capacity();

	/** Ticks of burn one piece of gunpowder adds. */
	int fuelPerGunpowder();

	/** Ticks of burn left in a stack of a fuel tank, 0 for anything else. */
	static int fuel(ItemStack stack) {
		return stack.getItem() instanceof FuelTank tank ? Math.clamp(stack.getOrDefault(OuterCraftItems.FUEL, 0), 0, tank.capacity()) : 0;
	}
}
