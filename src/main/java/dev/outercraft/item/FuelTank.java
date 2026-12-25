package dev.outercraft.item;

import net.minecraft.world.item.ItemStack;

import dev.outercraft.physics.ThrusterPush;

/**
 * Something that burns gunpowder: a Thruster or a thruster pack. Its fuel is kept as ticks of burn in
 * {@link OuterCraftItems#FUEL}, and crafting it with gunpowder tops it up (see {@link ThrusterRecipes}):
 * each gunpowder adds the same {@link #PER_GUNPOWDER} whatever it goes into, so up to eight at a time
 * add up to 40 seconds. How much a tank holds differs: a Thruster a minute for each tier, a rocket
 * pack five minutes.
 */
public interface FuelTank {
	/** Ticks of burn one piece of gunpowder adds to any tank: 5 seconds. */
	int PER_GUNPOWDER = 100;
	/** The most fuel any tank holds (a thruster pack's). */
	int MOST = ThrusterPackItem.CAPACITY;
	/** Ticks of burn a Thruster holds for each tier: a minute. */
	int THRUSTER_PER_TIER = 1200;

	/** Ticks of burn in a full Thruster of a tier: tier I a minute, IV four. */
	static int thrusterCapacity(int tier) {
		return THRUSTER_PER_TIER * Math.clamp(tier, 1, ThrusterPush.MAX_TIER);
	}

	/** Ticks of burn in a full tank of this stack. */
	int capacity(ItemStack stack);

	/** Ticks of burn left in a stack of a fuel tank, 0 for anything else. */
	static int fuel(ItemStack stack) {
		return stack.getItem() instanceof FuelTank tank ? Math.clamp(stack.getOrDefault(OuterCraftItems.FUEL, 0), 0, tank.capacity(stack)) : 0;
	}

	/** Ticks of burn in a full tank of a stack, 0 for anything but a fuel tank. */
	static int capacityOf(ItemStack stack) {
		return stack.getItem() instanceof FuelTank tank ? tank.capacity(stack) : 0;
	}
}
