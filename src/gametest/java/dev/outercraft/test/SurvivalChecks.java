package dev.outercraft.test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.commands.CommandSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.debug.PositionReadout;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.sound.VacuumSound;
import dev.outercraft.environment.StarHeat;
import dev.outercraft.item.FuelTank;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.item.ThrusterItem;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.text.Words;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.StarGround;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** Surviving space, and fixes from play-tests. Sections of {@link OuterCraftClientGameTest}. */
final class SurvivalChecks {
	private SurvivalChecks() {
	}

	/**
	 * Refueling from the recipe book (asked for on 2026-12-07): with a full and a half-empty thruster and
	 * plenty of gunpowder, clicking the refuel entry fills the grid with the half-empty one and just the
	 * gunpowder that tops it off, which makes it full; in the 2 by 2 grid, only as much as fits.
	 */
	static void checkRecipeBookRefuels(TestServerContext server) {
		int[] seen = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Inventory inventory = player.getInventory();
			List<ItemStack> kept = new ArrayList<>();

			for (int i = 0; i < inventory.getContainerSize(); i++) {
				kept.add(inventory.getItem(i).copy());
			}

			try {
				inventory.clearContent();
				int capacity = ThrusterItem.capacity(2);
				ItemStack full = new ItemStack(OuterCraftItems.THRUSTER);
				full.set(OuterCraftItems.THRUST, 2);
				full.set(OuterCraftItems.FUEL, capacity);
				// 650 short of full: 7 gunpowder (6.5, rounded up).
				ItemStack low = full.copy();
				low.set(OuterCraftItems.FUEL, capacity - 650);
				inventory.setItem(0, full);
				inventory.setItem(1, low);
				inventory.setItem(2, new ItemStack(Items.GUNPOWDER, 20));
				var recipe = s.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, OuterCraft.id("refuel_thruster"))).orElseThrow();
				CraftingMenu menu = new CraftingMenu(999, inventory);
				menu.handlePlacement(false, false, recipe, level, inventory);
				int tanks = 0, gunpowder = 0, tankFuel = -1;
				List<ItemStack> grid = new ArrayList<>();

				for (Slot slot : menu.getInputGridSlots()) {
					ItemStack stack = slot.getItem();
					grid.add(stack);

					if (stack.is(OuterCraftItems.THRUSTER)) {
						tanks++;
						tankFuel = FuelTank.fuel(stack);
					} else if (stack.is(Items.GUNPOWDER)) {
						gunpowder += stack.getCount();
					}
				}

				var input = CraftingInput.of(3, 3, grid);
				ItemStack made = s.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
						.map(r -> r.value().assemble(input)).orElse(ItemStack.EMPTY);
				int madeFuel = made.is(OuterCraftItems.THRUSTER) ? FuelTank.fuel(made) : -1;

				// The player's own 2 by 2 grid: the tank and 3 gunpowder at most (a fresh half-empty tank, the first went into the table's grid).
				inventory.clearContent();
				ItemStack again = full.copyWithCount(1);
				again.set(OuterCraftItems.FUEL, capacity - 650);
				inventory.setItem(0, again);
				inventory.setItem(1, new ItemStack(Items.GUNPOWDER, 20));
				InventoryMenu own = player.inventoryMenu;
				own.handlePlacement(false, false, recipe, level, inventory);
				int ownGunpowder = 0;

				for (Slot slot : own.getInputGridSlots()) {
					ownGunpowder += slot.getItem().is(Items.GUNPOWDER) ? slot.getItem().getCount() : 0;
				}

				own.getInputGridSlots().forEach(slot -> slot.set(ItemStack.EMPTY));
				return new int[] {tanks, tankFuel == capacity - 650 ? 1 : 0, gunpowder, madeFuel == capacity ? 1 : 0, ownGunpowder};
			} finally {
				inventory.clearContent();

				for (int i = 0; i < kept.size(); i++) {
					inventory.setItem(i, kept.get(i));
				}
			}
		});
		OuterCraft.LOGGER.info("Refueling from the recipe book: {} tank(s) in the grid, the half-empty one {}, {} gunpowder, made full {}; in the 2 by 2 grid {} gunpowder", seen[0],
				seen[1] == 1, seen[2], seen[3] == 1, seen[4]);
		check(seen[0] == 1 && seen[1] == 1, "the recipe book should put the half-empty thruster in the grid");
		check(seen[2] == 7, "the recipe book should put in just the 7 gunpowder that top it off, not " + seen[2]);
		check(seen[3] == 1, "what the recipe book put in should make the thruster full");
		check(seen[4] == 3, "in the 2 by 2 grid the recipe book should put in 3 gunpowder, as many as fit, not " + seen[4]);
	}

	/**
	 * Clicking a recipe in the recipe book that takes a thruster of one level, with thrusters of two
	 * levels to hand: the grid is filled with the one of the level it takes (the game picks by kind of
	 * item alone, and took the first it found), so it makes the next level up. And gunpowder from
	 * sulfur is 1 sulfur, 1 charcoal and 2 bone meal for 3.
	 */
	static void checkRecipeBookPicksTheLevel(TestServerContext server) {
		int[] seen = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Inventory inventory = player.getInventory();
			List<ItemStack> kept = new ArrayList<>();

			for (int i = 0; i < inventory.getContainerSize(); i++) {
				kept.add(inventory.getItem(i).copy());
			}

			try {
				inventory.clearContent();
				IntFunction<ItemStack> thruster = tier -> {
					ItemStack stack = new ItemStack(OuterCraftItems.THRUSTER);
					stack.set(OuterCraftItems.THRUST, tier);
					stack.set(OuterCraftItems.FUEL, ThrusterItem.capacity(tier));
					return stack;
				};
				// The level 1 first, where the game would have looked first.
				inventory.setItem(0, thruster.apply(1));
				inventory.setItem(1, thruster.apply(2));
				inventory.setItem(2, new ItemStack(Items.IRON_BLOCK, 6));
				inventory.setItem(3, new ItemStack(Items.BLAZE_ROD, 2));
				CraftingMenu menu = new CraftingMenu(999, inventory);
				var recipe = s.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, OuterCraft.id("thruster_tier_3"))).orElseThrow();
				menu.handlePlacement(false, false, recipe, level, inventory);
				// "ITI" on top: the thruster goes in the top row's middle.
				ItemStack inGrid = menu.getInputGridSlots().get(1).getItem();
				int tierInGrid = inGrid.is(OuterCraftItems.THRUSTER) ? ThrusterItem.tier(inGrid) : -1;
				List<ItemStack> grid = new ArrayList<>();

				for (Slot slot : menu.getInputGridSlots()) {
					grid.add(slot.getItem());
				}

				var input = CraftingInput.of(3, 3, grid);
				ItemStack made = s.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
						.map(r -> r.value().assemble(input)).orElse(ItemStack.EMPTY);
				int madeTier = made.is(OuterCraftItems.THRUSTER) ? ThrusterItem.tier(made) : -1;

				var gunpowderInput = CraftingInput.of(2, 2, List.of(new ItemStack(Items.SULFUR),
						new ItemStack(Items.CHARCOAL), new ItemStack(Items.BONE_MEAL),
						new ItemStack(Items.BONE_MEAL)));
				ItemStack gunpowder = s.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, gunpowderInput, level)
						.map(r -> r.value().assemble(gunpowderInput)).orElse(ItemStack.EMPTY);
				return new int[] {tierInGrid, madeTier, gunpowder.is(Items.GUNPOWDER) ? gunpowder.getCount() : 0};
			} finally {
				inventory.clearContent();

				for (int i = 0; i < kept.size(); i++) {
					inventory.setItem(i, kept.get(i));
				}
			}
		});
		OuterCraft.LOGGER.info("The recipe book filled the level 3 thruster's grid with a level {} thruster, making a level {}; gunpowder from sulfur: {}", seen[0], seen[1], seen[2]);
		check(seen[0] == 2, "the recipe book should fill the grid with the level 2 thruster the recipe takes, not " + seen[0]);
		check(seen[1] == 3, "what the recipe book filled in should make a level 3 thruster, not " + seen[1]);
		check(seen[2] == 3, "1 sulfur, 1 charcoal and 2 bone meal should make 3 gunpowder, not " + seen[2]);
	}

	/**
	 * Phase 6a.1: the F3 screen says where you are on a face or in space; looking up a shaft from
	 * underground shows the sky, not the planet's own simplified model; and gravity is the game's own
	 * at the build limit, so a jump from the top of a tower comes straight back down.
	 */
	static void checkQuickFixes(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home();
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top 20 -30");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);

		String onFace = context.computeOnClient(mc -> String.join(" | ", PositionReadout.lines()));
		OuterCraft.LOGGER.info("F3 on a face: {}", onFace);
		check(onFace.contains("Cradle, top face: X 20.5") && onFace.contains("Z -29.5") && onFace.contains("Local time"), "F3 should give face coordinates: " + onFace);
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		context.waitTicks(5);
		context.takeScreenshot("phase6a1-f3-on-a-face");
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());

		// A one-block shaft down from the surface, cleared of anything growing over it; look straight up it.
		int shaftX = 20;

		// On dry land, not in a lake.
		while (shaftX < 100 && PlanetTerrain.of(cradle).groundOffset(CubeFace.POS_Y, shaftX, -30) < 2) {
			shaftX += 3;
		}

		int x = top.originX() + shaftX, z = top.originZ() - 30;
		int groundTop = PlotLayout.SURFACE_Y + PlanetTerrain.of(cradle).groundOffset(CubeFace.POS_Y, shaftX, -30) - 1;
		command(server, "fill " + x + " " + (groundTop - 8) + " " + z + " " + x + " " + (groundTop + 30) + " " + z + " minecraft:air");
		teleport(server, x + 0.5, groundTop - 8, z + 0.5, 0, -90);
		// The shaft's opening is small and the chat sits over it; its text must not land on the pixels sampled.
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		connection.waitForChunksRender();
		context.waitTicks(10);
		Path shaft = context.takeScreenshot("phase6a1-sky-up-a-shaft");
		int[] sky = skyColorAtTheCenter(shaft);
		OuterCraft.LOGGER.info("Looking up the shaft: color {} {} {}", sky[0], sky[1], sky[2]);
		// It is noon, the star straight overhead: with a shader pack its glare fills the middle of the screen, white.
		boolean glare = sky[0] > 240 && sky[1] > 240 && sky[2] > 240;
		check(glare || sky[2] > sky[0] && sky[2] > sky[1], "up the shaft the sky should be blue (or the star's glare), not the planet's colors: " + Arrays.toString(sky));

		// A pillar right at the build limit above the middle of the top face; a block higher up is refused.
		int pillarLy = (int) Math.floor(cradle.buildRadius()) - 2;
		int pillarY = top.originY() + pillarLy;
		command(server, "setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:stone");
		boolean refused = server.computeOnServer(s -> !s.overworld().setBlock(new BlockPos(top.originX(), pillarY + 4, top.originZ()), Blocks.STONE.defaultBlockState(), 3));
		check(refused, "a block above the build limit should be refused");
		command(server, "gamemode survival @p");
		teleport(server, top.originX() + 0.5, pillarY + 1, top.originZ() + 0.5, 0, 0);
		context.waitFor(mc -> mc.player.onGround(), 100);
		double startTime = clientTime(context);
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.waitFor(mc -> !mc.player.onGround(), 20);
		context.waitFor(mc -> mc.player.onGround(), 200);
		double airborne = clientTime(context) - startTime;
		double landedY = context.computeOnClient(mc -> mc.player.getY());
		OuterCraft.LOGGER.info("Jumped at the build limit (y {}): back on the pillar after {} ticks, at y {}", pillarY + 1, airborne, landedY);
		check(airborne < 60 && Math.abs(landedY - (pillarY + 1)) < 0.01, "a jump at the build limit should land back on the pillar within 3 s, took " + airborne + " ticks, landed at " + landedY);
		command(server, "gamemode creative @p");
		command(server, "setblock " + top.originX() + " " + pillarY + " " + top.originZ() + " minecraft:air");

		// In space, coordinates are relative to the star.
		// (Nothing to wait for out there: space has no chunks to draw.)
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle space");
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(20);
		String inSpace = context.computeOnClient(mc -> String.join(" | ", PositionReadout.lines()));
		OuterCraft.LOGGER.info("F3 in space: {}", inSpace);
		check(inSpace.contains("from Lantern (the star is 0, 0, 0)") && inSpace.contains("Near Cradle"), "F3 in space should give star-relative coordinates: " + inSpace);
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		context.waitTicks(5);
		context.takeScreenshot("phase6a1-f3-in-space");
		context.runOnClient(mc -> mc.debugEntries.toggleDebugOverlay());
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/**
	 * Phase 6b: the thruster (a recipe per tier, refueled with gunpowder, firing the way you look while
	 * use is held; tier II leaps but cannot leave the ground, tier III climbs from it into space); air that runs
	 * out in space and on moons as it does underwater; moons with their own
	 * weaker gravity and a black sky; the star's heat against Fire Resistance and Fire Protection.
	 */
	static void checkSurvivingSpace(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		BodySpec cradle = Universe.layout().home(), pebble = Universe.layout().body(1);

		// Crafting: each tier is a rocket of that flight duration in its own casing, and comes with a full
		// tank; the wrong rocket for a casing makes nothing; gunpowder refuels.
		int[] crafted = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ItemStack button = new ItemStack(Items.STONE_BUTTON);
			ItemStack tier1 = craft(s, level, "CBC" + "CRC" + "CRC",
					Map.of('C', new ItemStack(Items.COPPER_INGOT), 'B', button, 'R', rocket(3)));
			ItemStack tier2 = craft(s, level, "ITI" + "IRI" + "IRI",
					Map.of('I', new ItemStack(Items.IRON_INGOT), 'T', tier1, 'R', rocket(3)));
			ItemStack tier3 = craft(s, level, "ITI" + "IZI" + "IZI",
					Map.of('I', new ItemStack(Items.IRON_BLOCK), 'T', tier2, 'Z',
							new ItemStack(Items.BLAZE_ROD)));
			ItemStack tier4 = craft(s, level, "NTN" + "NXN" + "NXN",
					Map.of('N', new ItemStack(Items.NETHERITE_INGOT), 'T', tier3, 'X',
							new ItemStack(Items.TNT)));
			// A shorter rocket, or a thruster of the wrong tier on top, makes nothing.
			ItemStack wrongRocket = craft(s, level, "CBC" + "CRC" + "CRC",
					Map.of('C', new ItemStack(Items.COPPER_INGOT), 'B', button, 'R', rocket(1)));
			ItemStack wrongThruster = craft(s, level, "ITI" + "IZI" + "IZI",
					Map.of('I', new ItemStack(Items.IRON_BLOCK), 'T', tier1, 'Z',
							new ItemStack(Items.BLAZE_ROD)));
			ItemStack used = tier3.copy();
			used.set(OuterCraftItems.FUEL, 10);
			var refuel = CraftingInput.of(2, 2, List.of(used, new ItemStack(Items.GUNPOWDER),
					new ItemStack(Items.GUNPOWDER), new ItemStack(Items.GUNPOWDER)));
			ItemStack refueled = s.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, refuel, level)
					.map(recipe -> recipe.value().assemble(refuel)).orElse(ItemStack.EMPTY);
			ToIntFunction<ItemStack> tier = stack -> stack.is(OuterCraftItems.THRUSTER)
					&& ThrusterItem.fuel(stack) == ThrusterItem.capacity(ThrusterItem.tier(stack)) ? ThrusterItem.tier(stack) : 0;
			// Eight gunpowder at once into an empty tier I; and into one nearly full, only up to full.
			ItemStack empty = tier1.copy(), nearlyFull = tier1.copy();
			empty.set(OuterCraftItems.FUEL, 0);
			nearlyFull.set(OuterCraftItems.FUEL, ThrusterItem.capacity(1) - 50);
			Function<ItemStack, ItemStack> eight = thruster -> {
				List<ItemStack> grid = new ArrayList<>();
				grid.add(thruster);

				for (int i = 0; i < 8; i++) {
					grid.add(new ItemStack(Items.GUNPOWDER));
				}

				var input = CraftingInput.of(3, 3, grid);
				return s.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).map(recipe -> recipe.value().assemble(input))
						.orElse(ItemStack.EMPTY);
			};
			return new int[] {tier.applyAsInt(tier1), tier.applyAsInt(tier2), tier.applyAsInt(tier3), tier.applyAsInt(tier4),
					wrongRocket.isEmpty() && wrongThruster.isEmpty() ? 1 : 0, ThrusterItem.fuel(refueled),
					ThrusterItem.fuel(eight.apply(empty)), ThrusterItem.fuel(eight.apply(nearlyFull))};
		});
		OuterCraft.LOGGER.info("Crafted full thrusters of tiers {}, {}, {}, {}; the wrong rocket or thruster made nothing: {}; 10 fuel plus 3 gunpowder gives {}; "
				+ "an empty tier I with 8 gunpowder {}, a nearly full one {}", crafted[0], crafted[1], crafted[2], crafted[3], crafted[4] == 1, crafted[5], crafted[6], crafted[7]);
		check(crafted[0] == 1 && crafted[1] == 2 && crafted[2] == 3 && crafted[3] == 4 && crafted[4] == 1
				&& crafted[5] == 10 + 3 * FuelTank.PER_GUNPOWDER, "thruster crafting is wrong: " + Arrays.toString(crafted));
		check(crafted[6] == 8 * FuelTank.PER_GUNPOWDER && crafted[6] == 800 && crafted[7] == ThrusterItem.capacity(1),
				"8 gunpowder should add 40 seconds, never past full: " + Arrays.toString(crafted));

		// In space, half a second of holding use adds ten ticks' worth of thrust and burns ten ticks of fuel.
		command(server, "gamemode survival @p");
		command(server, "effect give @p minecraft:water_breathing 600 0 true");
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=600]");
		FaceTransform cradleSpace = cradle.spaceTransform();
		launch(server, cradleSpace.originX() + 0.5, cradleSpace.originY() + cradle.ceilingRadius() + 200, cradleSpace.originZ() + 0.5, 0, 0, 0);
		context.waitFor(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()), 100);
		context.waitTicks(10);
		double before = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		holdThruster(context, 10);
		double after = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		int fuelLeft = server.computeOnServer(s -> ThrusterItem.fuel(s.getPlayerList().getPlayers().get(0).getMainHandItem()));
		double expected = 10 * ThrusterItem.thrust(3);
		OuterCraft.LOGGER.info("Half a second of tier-3 thrust in space: speed {} -> {} (about {} expected), fuel left {}", before, after, expected, fuelLeft);
		check(Math.abs(after - before - expected) < 0.35, "half a second of tier-3 thrust should add about " + expected + ", added " + (after - before));
		int burned = 600 - fuelLeft;
		check(burned >= 8 && burned <= 14, "half a second of thrust should burn about 10 ticks of fuel, burned " + burned);
		context.takeScreenshot("phase6b-thruster-in-space");

		// On the ground, tier II gives a big leap and a slow way down, but cannot lift you away:
		// it pushes a little less than the home planet's gravity pulls.
		FaceTransform top = cradle.faceTransform(CubeFace.POS_Y);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=2,outercraft:fuel=600]");
		double[] here = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		// Open sky overhead (a tree there, or a rock floating far up, would stop the leap, and the climb after it).
		int hx = (int) Math.floor(here[0]), hy = (int) Math.floor(here[1]), hz = (int) Math.floor(here[2]);
		command(server, "fill " + (hx - 2) + " " + hy + " " + (hz - 2) + " " + (hx + 2) + " " + (hy + 200) + " " + (hz + 2) + " minecraft:air");
		context.waitTicks(3);

		// Here chips off a block still hop and fall, as hard as the planet pulls.
		double fall = particleDrift(context, 10);
		OuterCraft.LOGGER.info("Block particles over Cradle rose {} blocks on average in 10 ticks", fall);
		check(fall < -0.4, "particles should fall on Cradle, but rose " + fall);
		launch(server, here[0], here[1], here[2], 0, 0, 0);
		context.waitFor(mc -> mc.player.onGround(), 100);
		double groundY = context.computeOnClient(mc -> mc.player.getY());
		command(server, "execute as @p at @s run tp @s ~ ~ ~ 0 -90");
		context.waitTicks(10);
		context.runOnClient(mc -> mc.player.setXRot(-90));
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.runOnClient(mc -> {
			mc.options.keyUse.setDown(true);
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		double highest = groundY;

		for (int waited = 0; waited < 300; waited += 5) {
			context.waitTicks(5);
			double[] state = context.computeOnClient(mc -> new double[] {mc.player.getY(), mc.player.onGround() ? 1 : 0});
			highest = Math.max(highest, state[0]);

			if (waited > 20 && state[1] == 1) {
				break;
			}
		}

		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		boolean backDown = context.computeOnClient(mc -> mc.player.onGround() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.frame(CubeFace.POS_Y)));
		OuterCraft.LOGGER.info("Tier II from the ground: rose {} blocks, then came back down: {}", Math.round((highest - groundY) * 10) / 10.0, backDown);
		check(backDown && highest - groundY > 3 && highest - groundY < 20, "tier II on the ground should leap and come back down, rose " + (highest - groundY));

		// Tier III climbs from there out into space (2026-12-25), within a minute of its three.
		command(server, "item replace entity @p weapon.mainhand with outercraft:thruster[outercraft:thrust=3,outercraft:fuel=1200]");
		// Face straight up (set by the server, which has the last word on where the player looks).
		command(server, "execute as @p at @s run tp @s ~ ~ ~ 0 -90");
		context.waitTicks(10);
		double climbStart = clientTime(context);
		// Standing, the ground holds you with full gravity; jump, then fire straight up.
		context.runOnClient(mc -> mc.player.setXRot(-90));
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.runOnClient(mc -> {
			mc.options.keyUse.setDown(true);
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		boolean inSpace = false;

		for (int waited = 0; waited < 900 && !inSpace; waited += 20) {
			context.waitTicks(20);
			double[] state = context.computeOnClient(mc -> new double[] {mc.player.getY(), mc.player.getDeltaMovement().y, mc.player.isUsingItem() ? 1 : 0,
					isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), cradle.spaceFrame()) ? 1 : 0});
			OuterCraft.LOGGER.info("  climbing: y {}, rising {} a tick, thruster firing {}", Math.round(state[0] * 10) / 10.0, Math.round(state[1] * 1000) / 1000.0, state[2] == 1);
			inSpace = state[3] == 1;
		}

		context.runOnClient(mc -> mc.options.keyUse.setDown(false));
		OuterCraft.LOGGER.info("A tier-3 thruster climbed from Cradle's ground (y {}) into space in {} ticks", groundY, clientTime(context) - climbStart);
		check(inSpace, "a tier-3 thruster should climb from Cradle's ground into space");

		// On the moon: no air (it runs out unless something stops it), weaker gravity, a black sky by day.
		command(server, "effect clear @p minecraft:water_breathing");
		command(server, "execute as @p run oc tp pebble top");
		command(server, "execute as @p at @s run oc time until noon");
		settle(context, connection);
		int airBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		context.waitTicks(40);
		int airAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		command(server, "effect give @p minecraft:water_breathing 60 0 true");
		context.waitTicks(40);
		int airHeld = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		double[] moon = context.computeOnClient(mc -> new double[] {mc.player.getGravity(), DistantBodies.spaceness(mc.level, mc.gameRenderer.mainCamera())});
		OuterCraft.LOGGER.info("On Pebble: air {} -> {} in 2 s, then {} with Water Breathing; gravity {}, sky like space {}", airBefore, airAfter, airHeld, moon[0], moon[1]);
		check(airBefore - airAfter >= 30, "air should run out on the moon, went " + airBefore + " -> " + airAfter);
		check(airHeld >= airAfter, "Water Breathing should stop the air running out");
		check(Math.abs(moon[0] - 0.08 * BodyGravity.factor(pebble)) < 1e-6 && moon[0] <= 0.04 + 1e-9, "the moon's gravity should be half Cradle's or less: " + moon[0]);
		check(moon[1] == 1, "the moon's sky should be as black as space");
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-20);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase6b-black-sky-on-pebble-at-noon");

		// 6c.2.1: out of air on the moon, the suit leaks (that is the hurt sound) and no drowning bubbles come out.
		command(server, "effect clear @p minecraft:water_breathing");
		List<String> heard = Collections.synchronizedList(new ArrayList<>());
		SoundEventListener listening = (sound, events, range) -> heard.add(sound.getIdentifier().toString());
		context.runOnClient(mc -> mc.getSoundManager().addListener(listening));
		context.waitTicks(5);
		int particlesBefore = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		float healthBefore = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(-15));
		context.waitTicks(15);
		int particlesAfter = context.computeOnClient(OuterCraftClientGameTest::particleCount);
		float healthAfter = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		context.runOnClient(mc -> mc.getSoundManager().removeListener(listening));
		command(server, "effect give @p minecraft:water_breathing 60 0 true");
		List<String> sounds;

		synchronized (heard) {
			sounds = List.copyOf(heard);
		}

		OuterCraft.LOGGER.info("Out of air on Pebble: health {} -> {}, particles {} -> {}, sounds {}", healthBefore, healthAfter, particlesBefore, particlesAfter, sounds);
		check(healthAfter < healthBefore, "running out of air on the moon should hurt");
		check(sounds.contains("outercraft:entity.player.suit_leak") && !sounds.contains("minecraft:entity.player.hurt_drown"),
				"out of air in a vacuum the hurt sound should be the suit leaking, not drowning: " + sounds);
		check(particlesAfter - particlesBefore < 4, "no drowning bubbles where there is no water: " + particlesBefore + " -> " + particlesAfter + " particles");

		// In a vacuum only what shakes you is heard: standing on the moon, a sound a block away and one
		// eight blocks off (felt through the ground) play, lower; one thirty blocks off does not.
		String[] onPebble = hearingAt(context);
		OuterCraft.LOGGER.info("Sounds on Pebble, 1, 8 and 30 blocks away, playing: {}; lowered and muffled: {}", onPebble[0], onPebble[1]);
		check(onPebble[0].equals("-") || onPebble[0].equals("true true false"), "on the moon a sound 1 and 8 blocks away should play and one 30 away not: " + onPebble[0]);
		check(onPebble[1].equals("true"), "sounds heard in a vacuum should be lowered and muffled");

		// Back home the air comes back, and gravity is normal.
		command(server, "effect clear @p minecraft:water_breathing");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		// (Refilling an empty air bar takes the game about 75 ticks.)
		for (int waited = 0; waited < 120 && server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply()) < 300; waited += 5) {
			context.waitTicks(5);
		}

		int airHome = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getAirSupply());
		double homeGravity = context.computeOnClient(mc -> mc.player.getGravity());
		OuterCraft.LOGGER.info("Back on Cradle: air {}, gravity {}", airHome, homeGravity);
		check(airHome == 300, "air should be full on a planet, is " + airHome);
		check(Math.abs(homeGravity - 0.08) < 1e-6, "Cradle's gravity should be the game's own: " + homeGravity);
		String[] onCradle = hearingAt(context);
		OuterCraft.LOGGER.info("Sounds on Cradle, 1, 8 and 30 blocks away, playing: {}; lowered and muffled: {}", onCradle[0], onCradle[1]);
		check(onCradle[0].equals("-") || onCradle[0].equals("true true true"), "in air every sound should play: " + onCradle[0]);
		check(onCradle[1].equals("false"), "in air sounds should be as they are");

		// The system list: a block per body, each with its gravity.
		checkSystemList(server);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.runOnClient(mc -> mc.player.connection.sendCommand("oc system"));
		context.waitTicks(5);
		context.takeScreenshot("phase6c21-system-list");
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));

		// The star's heat: what you can bear rises with Fire Protection, and with Fire Resistance it is any.
		double bare = server.computeOnServer(s -> StarHeat.tolerance(s.getPlayerList().getPlayers().get(0)));
		for (String slot : new String[] {"head", "chest", "legs", "feet"}) {
			String item = switch (slot) {
				case "head" -> "diamond_helmet";
				case "chest" -> "diamond_chestplate";
				case "legs" -> "diamond_leggings";
				default -> "diamond_boots";
			};
			command(server, "item replace entity @p armor." + slot + " with minecraft:" + item + "[minecraft:enchantments={\"minecraft:fire_protection\":4}]");
		}
		double protectedFully = server.computeOnServer(s -> StarHeat.tolerance(s.getPlayerList().getPlayers().get(0)));
		BodySpec lantern = Universe.layout().star();
		OuterCraft.LOGGER.info("Heat that can be borne: bare {}, with Fire Protection IV everywhere {}; the surface is heat {}", bare, protectedFully,
				StarHeat.heat(lantern, lantern.halfWidth()));
		check(Math.abs(bare - 0.2) < 1e-9 && Math.abs(protectedFully - 1) < 1e-9, "heat tolerance is wrong: " + bare + ", " + protectedFully);
		command(server, "clear @p");
		checkFireResistance(context, server, connection, lantern);
		command(server, "effect clear @p");
		command(server, "gamemode creative @p");
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
	}

	/** Bare of armor, a player with Fire Resistance takes no harm on a star, and without it they burn at once. */
	private static void checkFireResistance(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, BodySpec star) {
		// (With air to breathe, and on a rock of their own over the lava.)
		FaceTransform top = star.faceTransform(CubeFace.POS_Y);
		int x = top.originX() + 8, y = StarGround.SEA + 3, z = top.originZ() + 8;
		command(server, "gamemode creative @p");
		command(server, "effect give @p minecraft:fire_resistance 600 0 true");
		command(server, "effect give @p minecraft:water_breathing 600 0 true");
		teleport(server, x + 0.5, y + 1, z + 0.5, 0, 10);
		context.waitTicks(10);
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d obsidian", x - 2, y, z - 2, x + 2, y, z + 2));
		command(server, String.format(Locale.ROOT, "fill %d %d %d %d %d %d air", x - 2, y + 1, z - 2, x + 2, y + 4, z + 2));
		settle(context, connection);
		teleport(server, x + 0.5, y + 1, z + 0.5, 0, 10);
		server.runOnServer(OuterCraftClientGameTest::stopFlying);
		command(server, "effect give @p minecraft:instant_health 1 10 true");
		command(server, "gamemode survival @p");
		context.waitTicks(5);
		float before = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		context.waitTicks(60);
		float safe = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		context.takeScreenshot("star-with-fire-resistance");
		command(server, "effect clear @p minecraft:fire_resistance");
		context.waitTicks(11);
		float burned = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
		OuterCraft.LOGGER.info("On {} with Fire Resistance: health {}, 3 seconds later {}; half a second after it wore off {}", star.name(), before, safe, burned);
		command(server, "gamemode creative @p");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		check(safe >= before, "Fire Resistance should keep a star's heat off: health " + before + ", then " + safe);
		check(burned < safe, "without Fire Resistance a star should burn who is on it");
	}

	/**
	 * Plays a sound 1, 8 and 30 blocks to one side of the client player and tells which of them are
	 * playing two ticks later ("-" if the game has no sound device to play anything on), and whether
	 * the nearest is heard the vacuum's way (lower and muffled).
	 */
	static String[] hearingAt(ClientGameTestContext context) {
		List<SimpleSoundInstance> played = context.computeOnClient(mc -> {
			List<SimpleSoundInstance> sounds = new ArrayList<>();
			// A click in the menus, which nothing changes, to tell whether sounds play at all.
			sounds.add(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1));

			for (double away : new double[] {1, 8, 30}) {
				sounds.add(new SimpleSoundInstance(SoundEvents.ANVIL_LAND, SoundSource.NEUTRAL,
						0.3f, 1, RandomSource.create(), mc.player.getX() + away, mc.player.getY() + 0.5, mc.player.getZ()));
			}

			sounds.forEach(mc.getSoundManager()::play);
			return sounds;
		});
		context.waitTicks(2);
		return context.computeOnClient(mc -> {
			String playing = played.stream().skip(1).map(sound -> String.valueOf(mc.getSoundManager().isActive(sound))).collect(Collectors.joining(" "));
			return new String[] {mc.getSoundManager().isActive(played.get(0)) ? playing : "-", String.valueOf(VacuumSound.applies(played.get(1)))};
		});
	}

	/** Runs {@code /oc system} where the player is and checks that every body is listed with its facts, planets' and moons' with their gravity. */
	static void checkSystemList(TestServerContext server) {
		String result = server.computeOnServer(s -> {
			List<String> lines = new ArrayList<>();
			CommandSource capture = new CommandSource() {
				@Override
				public void sendSystemMessage(Component message) {
					lines.add(message.getString());
				}

				@Override
				public boolean acceptsSuccess() {
					return true;
				}

				@Override
				public boolean acceptsFailure() {
					return true;
				}

				@Override
				public boolean shouldInformAdmins() {
					return false;
				}
			};
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSource(capture).withLevel(s.overworld()).withPosition(player.position()), "oc system");
			Universe universe = UniverseDimension.universe(s.overworld());
			StringBuilder missing = new StringBuilder();

			for (BodySpec body : universe.bodies()) {
				int at = lines.indexOf(lines.stream().filter(line -> line.strip().startsWith(body.name())).findFirst().orElse(""));
				String facts = at >= 0 && at + 2 < lines.size() ? lines.get(at + 1) + " / " + lines.get(at + 2) : "";

				PlanetType type = universe.type(body);

				if (at < 0 || !facts.contains(" across") || (body.hasSurface() && !facts.contains(" g")) || !facts.contains("from you")
						|| type != null && !facts.contains(Words.world(type).getString() + ", " + Words.air(type.air()).getString())) {
					missing.append(" ").append(body.name()).append(" [").append(facts).append("]");
				}
			}

			OuterCraft.LOGGER.info("/oc system:\n{}", String.join("\n", lines));
			return missing.toString();
		});
		check(result.isEmpty(), "/oc system should list every body with its type, air, size, gravity and distance; wrong:" + result);
	}
}
