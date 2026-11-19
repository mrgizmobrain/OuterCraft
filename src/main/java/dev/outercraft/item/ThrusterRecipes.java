package dev.outercraft.item;

import com.mojang.serialization.MapCodec;

import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/** Refueling a thruster, which works out its result from what goes in. (Making one is an ordinary shaped recipe per tier, in the data files.) */
public final class ThrusterRecipes {
	private ThrusterRecipes() {
	}

	/** A thruster and up to eight gunpowder: each gunpowder adds {@link ThrusterItem#FUEL_PER_GUNPOWDER}. */
	public static final class Refuel extends CustomRecipe {
		public static final Refuel INSTANCE = new Refuel();
		public static final RecipeSerializer<Refuel> SERIALIZER = new RecipeSerializer<>(MapCodec.unit(INSTANCE), StreamCodec.unit(INSTANCE));

		@Override
		public boolean matches(CraftingInput input, Level level) {
			ItemStack thruster = find(input, OuterCraftItems.THRUSTER);
			int gunpowder = count(input, Items.GUNPOWDER);
			return thruster != null && gunpowder >= 1 && gunpowder + 1 == input.ingredientCount() && ThrusterItem.fuel(thruster) < ThrusterItem.CAPACITY;
		}

		@Override
		public ItemStack assemble(CraftingInput input) {
			ItemStack refueled = find(input, OuterCraftItems.THRUSTER).copyWithCount(1);
			int fuel = ThrusterItem.fuel(refueled) + count(input, Items.GUNPOWDER) * ThrusterItem.FUEL_PER_GUNPOWDER;
			refueled.set(OuterCraftItems.FUEL, Math.min(ThrusterItem.CAPACITY, fuel));
			return refueled;
		}

		@Override
		public RecipeSerializer<Refuel> getSerializer() {
			return SERIALIZER;
		}
	}

	/** The one stack of an item in the grid, or null if there is none or more than one. */
	private static ItemStack find(CraftingInput input, net.minecraft.world.item.Item item) {
		ItemStack found = null;

		for (int slot = 0; slot < input.size(); slot++) {
			ItemStack stack = input.getItem(slot);

			if (stack.is(item)) {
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
