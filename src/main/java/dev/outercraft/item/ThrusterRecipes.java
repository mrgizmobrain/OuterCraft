package dev.outercraft.item;

import java.util.List;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.NormalCraftingRecipe;
import net.minecraft.world.item.crafting.PlacementInfo;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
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


	/**
	 * Refueling in the recipe book (asked for on 2026-12-07): one entry per kind of tank, "the tank and
	 * gunpowder". Clicking it puts the emptiest tank of that kind that isn't full into the grid, with just
	 * the gunpowder that tops it off (at most eight, or as many as the grid has room for), so each click
	 * then crafts one refuel (see {@code ServerPlaceRecipeMixin}). It crafts as {@link Refuel} does.
	 */
	public static final class InBook extends NormalCraftingRecipe {
		public static final MapCodec<InBook> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
				Recipe.CommonInfo.MAP_CODEC.forGetter(o -> o.commonInfo),
				CraftingRecipe.CraftingBookInfo.MAP_CODEC.forGetter(o -> o.bookInfo),
				ItemStackTemplate.CODEC.fieldOf("tank").forGetter(o -> o.tank))
				.apply(i, InBook::new));
		public static final StreamCodec<RegistryFriendlyByteBuf, InBook> STREAM_CODEC = StreamCodec.composite(
				Recipe.CommonInfo.STREAM_CODEC, o -> o.commonInfo,
				CraftingRecipe.CraftingBookInfo.STREAM_CODEC, o -> o.bookInfo,
				ItemStackTemplate.STREAM_CODEC, o -> o.tank,
				InBook::new);
		public static final RecipeSerializer<InBook> SERIALIZER = new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC);

		/** The kind of tank, as shown full in the book. */
		private final ItemStackTemplate tank;

		public InBook(Recipe.CommonInfo commonInfo, CraftingRecipe.CraftingBookInfo bookInfo, ItemStackTemplate tank) {
			super(commonInfo, bookInfo);
			this.tank = tank;
		}

		/** The kind of tank this entry refuels. */
		public Item tankItem() {
			return tank.item().value();
		}

		@Override
		public boolean matches(CraftingInput input, Level level) {
			ItemStack found = findTank(input);
			return found != null && found.is(tankItem()) && Refuel.INSTANCE.matches(input, level);
		}

		@Override
		public ItemStack assemble(CraftingInput input) {
			return Refuel.INSTANCE.assemble(input);
		}

		@Override
		protected PlacementInfo createPlacementInfo() {
			return PlacementInfo.create(List.of(Ingredient.of(tankItem()), Ingredient.of(Items.GUNPOWDER)));
		}

		@Override
		public List<RecipeDisplay> display() {
			return List.of(new ShapelessCraftingRecipeDisplay(List.of(Ingredient.of(tankItem()).display(), Ingredient.of(Items.GUNPOWDER).display()),
					new SlotDisplay.ItemStackSlotDisplay(tank), new SlotDisplay.ItemSlotDisplay(Items.CRAFTING_TABLE)));
		}

		@Override
		public RecipeSerializer<InBook> getSerializer() {
			return SERIALIZER;
		}
	}

	/**
	 * How many gunpowder top off a tank: enough to fill it, at most eight (the most a refuel takes), and no
	 * more than {@code room} (the grid's slots but the tank's) or {@code have}.
	 */
	public static int gunpowderToTopOff(ItemStack tank, int room, int have) {
		int missing = FuelTank.capacityOf(tank) - FuelTank.fuel(tank);
		int needed = (missing + FuelTank.PER_GUNPOWDER - 1) / FuelTank.PER_GUNPOWDER;
		return Math.max(0, Math.min(Math.min(needed, 8), Math.min(room, have)));
	}

	/** The one fuel tank in the grid, or null if there is none or more than one. */
	static ItemStack findTank(CraftingInput input) {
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
