package dev.outercraft.item;

import com.mojang.serialization.MapCodec;

import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/**
 * Refueling a thruster or a rocket pack, which works out its result from what goes in. (Making either
 * is an ordinary shaped recipe, in the data files.)
 */
public final class ThrusterRecipes {
	private ThrusterRecipes() {
	}

	/**
	 * One fuel tank (a thruster or a rocket pack) and one to eight gunpowder: each gunpowder adds
	 * {@link FuelTank#PER_GUNPOWDER} (5 seconds), so up to 40 seconds at a time, never past full.
	 */
	public static final class Refuel extends CustomRecipe {
		public static final Refuel INSTANCE = new Refuel();
		public static final RecipeSerializer<Refuel> SERIALIZER = new RecipeSerializer<>(MapCodec.unit(INSTANCE), StreamCodec.unit(INSTANCE));

		@Override
		public boolean matches(CraftingInput input, Level level) {
			ItemStack tank = findTank(input);
			int gunpowder = count(input, Items.GUNPOWDER);
			return tank != null && gunpowder >= 1 && gunpowder + 1 == input.ingredientCount() && FuelTank.fuel(tank) < FuelTank.capacityOf(tank);
		}

		@Override
		public ItemStack assemble(CraftingInput input) {
			ItemStack refueled = findTank(input).copyWithCount(1);
			int fuel = FuelTank.fuel(refueled) + count(input, Items.GUNPOWDER) * FuelTank.PER_GUNPOWDER;
			refueled.set(OuterCraftItems.FUEL, Math.min(FuelTank.capacityOf(refueled), fuel));
			return refueled;
		}

		@Override
		public RecipeSerializer<Refuel> getSerializer() {
			return SERIALIZER;
		}
	}

	/** The one fuel tank in the grid, or null if there is none or more than one. */
	private static ItemStack findTank(CraftingInput input) {
		ItemStack found = null;

		for (int slot = 0; slot < input.size(); slot++) {
			ItemStack stack = input.getItem(slot);

			if (stack.getItem() instanceof FuelTank) {
				if (found != null) {
					return null;
				}

				found = stack;
			}
		}

		return found;
	}

	private static int count(CraftingInput input, net.minecraft.world.item.Item item) {
		int count = 0;

		for (int slot = 0; slot < input.size(); slot++) {
			count += input.getItem(slot).is(item) ? 1 : 0;
		}

		return count;
	}
}
