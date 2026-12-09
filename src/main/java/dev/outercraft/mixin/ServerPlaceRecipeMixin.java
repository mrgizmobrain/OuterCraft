package dev.outercraft.mixin;

import java.util.List;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.recipebook.PlaceRecipeHelper;
import net.minecraft.recipebook.ServerPlaceRecipe;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;

import dev.outercraft.item.FuelTank;
import dev.outercraft.item.ThrusterRecipes;

/**
 * Clicking a recipe in the recipe book fills the grid with items of the kinds it takes, chosen by kind
 * alone: a recipe that takes a thruster of one level (a component on the stack) could be filled with
 * one of another level, which then does not make it. Here an ingredient that tests whole stacks (Fabric's
 * component ingredients) takes only a stack it accepts.
 */
@Mixin(ServerPlaceRecipe.class)
abstract class ServerPlaceRecipeMixin {
	/** The ingredient whose slot of the grid is being filled, while it is. */
	@Unique
	private static final ThreadLocal<Ingredient> PLACING = new ThreadLocal<>();

	@Shadow
	@Final
	private Inventory inventory;
	@Shadow
	@Final
	private List<Slot> inputGridSlots;

	@Shadow
	protected abstract void clearGrid();

	/**
	 * Refueling from the recipe book ({@link ThrusterRecipes.InBook}): the grid gets the emptiest tank of
	 * that kind that isn't full, and just the gunpowder that tops it off, one to a slot, whether clicked or
	 * shift-clicked.
	 */
	@Inject(method = "placeRecipe(Lnet/minecraft/world/item/crafting/RecipeHolder;Lnet/minecraft/world/entity/player/StackedItemContents;)V", at = @At("HEAD"), cancellable = true)
	private void outercraft$refuel(RecipeHolder<?> recipe, StackedItemContents available, CallbackInfo ci) {
		if (!(recipe.value() instanceof ThrusterRecipes.InBook book)) {
			return;
		}

		ci.cancel();
		clearGrid();
		NonNullList<ItemStack> items = inventory.getNonEquipmentItems();
		int tankAt = -1, mostMissing = 0, have = 0;

		for (int i = 0; i < items.size(); i++) {
			ItemStack stack = items.get(i);

			if (stack.is(book.tankItem()) && Inventory.isUsableForCrafting(stack)) {
				int missing = FuelTank.capacityOf(stack) - FuelTank.fuel(stack);

				if (missing > mostMissing) {
					mostMissing = missing;
					tankAt = i;
				}
			} else if (stack.is(Items.GUNPOWDER) && Inventory.isUsableForCrafting(stack)) {
				have += stack.getCount();
			}
		}

		if (tankAt < 0) {
			return;
		}

		int gunpowder = ThrusterRecipes.gunpowderToTopOff(items.get(tankAt), inputGridSlots.size() - 1, have);

		if (gunpowder == 0) {
			return;
		}

		inputGridSlots.get(0).set(items.get(tankAt).split(1));
		int slot = 1;

		for (int i = 0; i < items.size() && slot <= gunpowder; i++) {
			ItemStack stack = items.get(i);

			while (stack.is(Items.GUNPOWDER) && !stack.isEmpty() && Inventory.isUsableForCrafting(stack) && slot <= gunpowder) {
				inputGridSlots.get(slot++).set(stack.split(1));
			}
		}
	}

	@WrapOperation(method = "placeRecipe(Lnet/minecraft/world/item/crafting/RecipeHolder;Lnet/minecraft/world/entity/player/StackedItemContents;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/recipebook/PlaceRecipeHelper;placeRecipe(IILnet/minecraft/world/item/crafting/Recipe;Ljava/lang/Iterable;Lnet/minecraft/recipebook/PlaceRecipeHelper$Output;)V"))
	@SuppressWarnings("unchecked")
	private void outercraft$knowEachIngredient(int width, int height, Recipe<?> recipe, Iterable<?> entries, PlaceRecipeHelper.Output<?> output, Operation<Void> original) {
		List<Ingredient> ingredients = recipe.placementInfo().ingredients();
		PlaceRecipeHelper.Output<Integer> game = (PlaceRecipeHelper.Output<Integer>) output;
		PlaceRecipeHelper.Output<Integer> knowing = (index, gridIndex, x, y) -> {
			PLACING.set(index != null && index >= 0 && index < ingredients.size() ? ingredients.get(index) : null);

			try {
				game.addItemToSlot(index, gridIndex, x, y);
			} finally {
				PLACING.remove();
			}
		};
		original.call(width, height, recipe, entries, knowing);
	}

	@WrapOperation(method = "moveItemToGrid", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/player/Inventory;findSlotMatchingCraftingIngredient(Lnet/minecraft/core/Holder;Lnet/minecraft/world/item/ItemStack;)I"))
	private int outercraft$onlyAStackItTakes(Inventory inventory, Holder<Item> item, ItemStack inSlot, Operation<Integer> original) {
		Ingredient ingredient = PLACING.get();

		if (ingredient == null || !ingredient.requiresTesting()) {
			return original.call(inventory, item, inSlot);
		}

		NonNullList<ItemStack> items = inventory.getNonEquipmentItems();

		for (int i = 0; i < items.size(); i++) {
			ItemStack stack = items.get(i);

			if (!stack.isEmpty() && stack.is(item) && Inventory.isUsableForCrafting(stack) && ingredient.test(stack)
					&& (inSlot.isEmpty() || ItemStack.isSameItemSameComponents(inSlot, stack))) {
				return i;
			}
		}

		return -1;
	}
}
