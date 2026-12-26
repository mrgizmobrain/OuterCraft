package dev.outercraft.test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.advancements.AdvancementTab;
import net.minecraft.client.gui.screens.advancements.AdvancementWidget;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.gamerules.GameRules;

import dev.outercraft.OuterCraft;
import dev.outercraft.advancement.Milestone;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.item.ThrusterItem;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.PlanetType;

import static dev.outercraft.test.OuterCraftClientGameTest.check;
import static dev.outercraft.test.OuterCraftClientGameTest.command;
import static dev.outercraft.test.OuterCraftClientGameTest.craft;
import static dev.outercraft.test.OuterCraftClientGameTest.rocket;
import static dev.outercraft.test.OuterCraftClientGameTest.settle;
import static dev.outercraft.test.OuterCraftClientGameTest.waitToLand;

/**
 * The advancements that lead players on (2026-12-26): what a new player is told of them, what having each item gives and shows, how
 * their tabs look; and, as the other sections play out what the rest are for, that those are given ({@link #GIVEN}).
 */
final class AdvancementChecks {
	/** What each section plays out that an advancement is for, beside whatever it checks. */
	private static final Map<String, List<String>> GIVEN = Map.ofEntries(
			Map.entry("edges", List.of("journey/over_the_edge")),
			Map.entry("space", List.of("journey/space")),
			Map.entry("pack", List.of("worlds/asteroid")),
			Map.entry("eclipses", List.of("worlds/eclipse", "worlds/watchers")),
			Map.entry("survival", List.of("journey/pebble")),
			Map.entry("impacts", List.of("worlds/meteor")),
			Map.entry("types", List.of("worlds/another_planet")),
			Map.entry("frozen", List.of("worlds/warm_depths")),
			Map.entry("giants", List.of("worlds/under_the_clouds")),
			Map.entry("moons", List.of("worlds/hidden_ocean")),
			Map.entry("terraform", List.of("worlds/first_tree", "worlds/rain", "worlds/second_cradle")),
			Map.entry("rooms", List.of("worlds/own_air")),
			Map.entry("aliens", List.of("worlds/ruins")),
			Map.entry("core", List.of("journey/core_of_pebble")),
			Map.entry("stations", List.of("worlds/station", "worlds/satellite")),
			Map.entry("systems", List.of("journey/another_sun")),
			Map.entry("interstellar", List.of("journey/between_stars", "journey/black_hole")),
			Map.entry("nether", List.of("journey/star", "journey/nether", "journey/nether_roof")),
			Map.entry("galaxies", List.of("journey/gateway", "journey/galaxy_island", "journey/another_galaxy")),
			Map.entry("twins", List.of("worlds/twins")),
			Map.entry("harsh", List.of("journey/home_at_last")));

	/** Whether the game's pop-ups are let through: only to look at them. Elsewhere they would be in a corner of other checks' pictures. */
	private static boolean popUps;

	private AdvancementChecks() {
	}

	/** Called as the test starts: nor are they told of in the chat, which is in pictures too. */
	static void withoutPopUps() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> server.getGameRules().set(GameRules.SHOW_ADVANCEMENT_MESSAGES, false, server));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (!popUps) {
				mc.gui.toastManager().clear();
			}
		});
	}

	static void run(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		checkBeginning(context, server);
		checkItems(context, server);
		checkSides(context, server, connection);
		checkGrandTour(context, server);
		checkAllPlayedOut(server);
		lookAtThem(context, server);
		// All taken back, for the other sections to give again.
		command(server, "advancement revoke @p from outercraft:journey/root");
		command(server, "advancement revoke @p from outercraft:worlds/root");
	}

	/** Those of a server's only player, by name: {@code journey/space}. */
	private static Set<String> given(TestServerContext server) {
		return server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return s.getAdvancements().getAllAdvancements().stream().filter(AdvancementChecks::isShownOfOurs)
					.filter(one -> player.getAdvancements().getOrStartProgress(one).isDone()).map(one -> one.id().getPath()).collect(Collectors.toCollection(TreeSet::new));
		});
	}

	/** Whether a server's only player has one of them, by name. */
	static boolean isGiven(TestServerContext server, String name) {
		return given(server).contains(name);
	}

	private static boolean isShownOfOurs(AdvancementHolder one) {
		return one.id().getNamespace().equals(OuterCraft.MOD_ID) && one.value().display().isPresent();
	}

	/** Those of ours the client has been told of, so that its player can see them. */
	private static Set<String> told(ClientGameTestContext context) {
		return context.computeOnClient(mc -> mc.getConnection().getAdvancements().tree().nodes().stream().map(AdvancementNode::holder).filter(AdvancementChecks::isShownOfOurs)
				.map(one -> one.id().getPath()).collect(Collectors.toCollection(TreeSet::new)));
	}

	/** Our recipes that the player's recipe book shows. */
	private static Set<String> learned(TestServerContext server) {
		return server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return s.getRecipeManager().getRecipes().stream().filter(recipe -> recipe.id().identifier().getNamespace().equals(OuterCraft.MOD_ID))
					.filter(recipe -> player.getRecipeBook().contains(recipe.id())).map(recipe -> recipe.id().identifier().getPath()).collect(Collectors.toCollection(TreeSet::new));
		});
	}

	/** At the end of a world: whatever the sections played out in it are for has been given. */
	static void checkGiven(TestServerContext server, Set<String> sections) {
		Set<String> given = given(server), missing = new TreeSet<>();
		GIVEN.forEach((section, names) -> names.stream().filter(name -> sections.contains(section) && !given.contains(name)).forEach(name -> missing.add(section + ": " + name)));
		OuterCraft.LOGGER.info("Advancements given in this world: {}", given);
		check(missing.isEmpty(), "what the sections play out should have given their advancements; missing: " + missing);
	}

	/** A new player has the first of each tab and is told of the next two steps from there, and nothing they have not found. */
	private static void checkBeginning(ClientGameTestContext context, TestServerContext server) {
		List<String> problems = server.computeOnServer(s -> {
			List<String> found = new ArrayList<>();

			for (AdvancementHolder one : s.getAdvancements().getAllAdvancements()) {
				if (one.id().getNamespace().equals(OuterCraft.MOD_ID)) {
					ProblemReporter.Collector reporter = new ProblemReporter.Collector();
					one.value().validate(reporter, s.registryAccess());

					if (!reporter.isEmpty()) {
						found.add(one.id() + ": " + reporter.getReport());
					}
				}
			}

			return found;
		});
		check(problems.isEmpty(), "the game should find nothing wrong with the advancements: " + problems);
		context.waitTicks(25);
		check(given(server).equals(Set.of("journey/root", "worlds/root")), "a new player should have the first of each tab, and no more: " + given(server));
		Set<String> told = told(context);
		OuterCraft.LOGGER.info("A new player is told of {}", told);
		check(told.equals(new TreeSet<>(Set.of("journey/root", "journey/over_the_edge", "journey/all_sides", "journey/firework_rocket", "journey/thruster_1", "worlds/root", "worlds/own_air",
				"worlds/first_tree", "worlds/eclipse", "worlds/meteor", "worlds/asteroid", "worlds/station", "worlds/satellite", "worlds/another_planet", "worlds/twins",
				"worlds/under_the_clouds", "worlds/warm_depths", "worlds/ruins"))), "a new player should be told of the next two steps of each way, not of the hidden: " + told);
		command(server, "advancement grant @p only minecraft:story/form_obsidian");
		context.waitTicks(5);
		String nether = toldOfTheNether(context);
		check(nether.contains("star"), "the game's own advancement for entering the Nether should say how to here: " + nether);
	}

	/** What the client is told of the game's own advancement for entering the Nether. */
	private static String toldOfTheNether(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			AdvancementHolder holder = mc.getConnection().getAdvancements().get(Identifier.withDefaultNamespace("story/enter_the_nether"));
			return holder == null ? "nothing" : holder.value().display().orElseThrow().description().getString();
		});
	}

	private static ItemStack thruster(int tier) {
		ItemStack stack = new ItemStack(OuterCraftItems.THRUSTER);
		stack.set(OuterCraftItems.THRUST, tier);
		stack.set(OuterCraftItems.FUEL, ThrusterItem.capacity(tier));
		return stack;
	}

	/** An item, the advancement it gives (null: none) and the recipes having it shows. */
	private record Had(ItemStack item, @Nullable String advancement, String... recipes) {
	}

	private static List<Had> items() {
		return List.of(new Had(new ItemStack(Items.GUNPOWDER), null, "firework_rocket_flight_3", "thruster_tier_1"),
				// (The way on is by those of 3 gunpowder.)
				new Had(rocket(1), null), new Had(rocket(3), "journey/firework_rocket"),
				new Had(thruster(1), "journey/thruster_1", "thruster_tier_2", "refuel_thruster"), new Had(thruster(2), "journey/thruster_2", "thruster_tier_3"),
				new Had(thruster(3), "journey/thruster_3", "thruster_tier_4", "thruster_pack"),
				new Had(new ItemStack(OuterCraftItems.THRUSTER_PACK), "journey/thruster_pack", "refuel_thruster_pack"), new Had(thruster(4), "journey/thruster_4"),
				new Had(new ItemStack(Items.SULFUR), null, "gunpowder_from_sulfur"));
	}

	/** Having each item gives its advancement, and shows in the recipe book what is made from it. */
	private static void checkItems(ClientGameTestContext context, TestServerContext server) {
		ItemStack rockets = server.computeOnServer(s -> craft(s, s.overworld(), "PGGG.....", Map.of('P', new ItemStack(Items.PAPER), 'G', new ItemStack(Items.GUNPOWDER))));
		check(rockets.is(Items.FIREWORK_ROCKET) && rockets.getCount() == 3 && new Fireworks(3, List.of()).equals(rockets.get(DataComponents.FIREWORKS)),
				"paper and 3 gunpowder should make 3 firework rockets of flight 3: " + rockets);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).getInventory().clearContent());
		context.waitTicks(3);
		check(learned(server).isEmpty(), "a new player should know none of the recipes: " + learned(server));
		Set<String> given = given(server), learned = new TreeSet<>();

		for (Had had : items()) {
			server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).getInventory().setItem(0, had.item.copy()));
			context.waitTicks(3);

			if (had.advancement != null) {
				given.add(had.advancement);
			}

			learned.addAll(Arrays.asList(had.recipes));
			check(given(server).equals(given), "having " + had.item + " should give " + had.advancement + ": have " + given(server) + ", should " + given);
			check(learned(server).equals(learned), "having " + had.item + " should show " + Arrays.toString(had.recipes) + ": know " + learned(server) + ", should " + learned);
		}

		Set<String> all = server.computeOnServer(s -> s.getRecipeManager().getRecipes().stream().map(recipe -> recipe.id().identifier())
				.filter(id -> id.getNamespace().equals(OuterCraft.MOD_ID)).map(Identifier::getPath).collect(Collectors.toCollection(TreeSet::new)));
		all.removeAll(learned);
		// (That one stands for any Thruster and any fuel, so the book cannot show it.)
		check(all.equals(Set.of("thruster_refuel")), "with every item had, every recipe should be known, but not " + all);
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).getInventory().clearContent());
	}

	/** On the ground of each side of Cradle in turn: the sixth completes it. */
	private static void checkSides(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		for (CubeFace face : CubeFace.ALL) {
			check(!given(server).contains("journey/all_sides"), "every side should be asked for, " + face.friendlyName() + " too");
			command(server, "execute as @p run oc tp cradle " + face.friendlyName());
			settle(context, connection);
			waitToLand(context, server, 200);
			context.waitTicks(25);
			server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		}

		check(given(server).contains("journey/all_sides"), "having stood on all six sides should give its advancement");
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
	}

	/** A planet of each kind makes the grand tour. (No world of the tests has all seven, so here it is only said that the player was there.) */
	private static void checkGrandTour(ClientGameTestContext context, TestServerContext server) {
		for (PlanetType kind : PlanetType.values()) {
			server.runOnServer(s -> {
				Milestone milestone = Milestone.planet(kind);

				if (milestone != null) {
					Milestones.reach(s.getPlayerList().getPlayers().get(0), milestone);
				}
			});
			context.waitTick();
			check(given(server).contains("worlds/grand_tour") == (kind.ordinal() >= PlanetType.GAS_GIANT.ordinal()), "the grand tour should be done with the seventh kind, not at " + kind);
		}
	}

	/** Nothing is left out: whatever there is, some section plays it out. */
	private static void checkAllPlayedOut(TestServerContext server) {
		Set<String> left = server.computeOnServer(s -> s.getAdvancements().getAllAdvancements().stream().filter(AdvancementChecks::isShownOfOurs).map(one -> one.id().getPath())
				.collect(Collectors.toCollection(TreeSet::new)));
		left.removeAll(given(server));
		GIVEN.values().forEach(left::removeAll);
		check(left.isEmpty(), "each advancement should be given somewhere in the tests: " + left);
	}

	/** Pictures of a pop-up and of the two tabs, as a player well on their way sees them. */
	private static void lookAtThem(ClientGameTestContext context, TestServerContext server) {
		popUps = true;
		command(server, "advancement grant @p only outercraft:worlds/station");
		context.waitTicks(25);
		context.takeScreenshot("advancement-pop-up");
		popUps = false;
		picture(context, "journey/space", "advancements-journey");
		picture(context, "worlds/another_planet", "advancements-worlds");
	}

	/** Opens the game's screen for them with the pointer on one, and takes a picture. */
	private static void picture(ClientGameTestContext context, String name, String picture) {
		context.setScreen(() -> new AdvancementsScreen(Minecraft.getInstance().getConnection().getAdvancements()));
		context.runOnClient(mc -> {
			ClientAdvancements advancements = mc.getConnection().getAdvancements();
			advancements.setSelectedTab(advancements.tree().get(OuterCraft.id(name)).root().holder(), true);
		});
		// (Centered as it is first drawn.)
		context.waitTicks(2);
		double[] at = context.computeOnClient(mc -> {
			AdvancementsScreen screen = (AdvancementsScreen) mc.gui.screen();
			AdvancementWidget widget = screen.getAdvancementWidget(mc.getConnection().getAdvancements().tree().get(OuterCraft.id(name)));
			AdvancementTab tab = (AdvancementTab) field(AdvancementsScreen.class, "selectedTab", screen);
			// Scrolled so that it is in the middle, as near as that goes.
			screen.mouseScrolled(0, 0, (117 - widget.getX() - 14 - (double) field(AdvancementTab.class, "scrollX", tab)) / 16,
					(56 - widget.getY() - 13 - (double) field(AdvancementTab.class, "scrollY", tab)) / 16);
			double scale = mc.getWindow().getGuiScale();
			return new double[] {((screen.width - 252) / 2 + 9 + Mth.floor((double) field(AdvancementTab.class, "scrollX", tab)) + widget.getX() + 14) * scale,
					((screen.height - 140) / 2 + 18 + Mth.floor((double) field(AdvancementTab.class, "scrollY", tab)) + widget.getY() + 13) * scale};
		});
		context.getInput().setCursorPos(at[0], at[1]);
		context.waitTicks(8);
		context.takeScreenshot(picture);
		context.setScreen(() -> null);
	}

	private static Object field(Class<?> type, String name, Object of) {
		try {
			Field field = type.getDeclaredField(name);
			field.setAccessible(true);
			return field.get(of);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no " + name + " in " + type, e);
		}
	}

	/** In a world of the game's own: the recipes as ever, but none of the advancements, which tell of a universe that is not there. */
	static void checkPlainWorld(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			TestServerContext server = world.getServer();
			world.getConnection().waitForChunksRender();
			Set<String> learned = new TreeSet<>();

			for (Had had : items()) {
				server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).getInventory().setItem(0, had.item.copy()));
				context.waitTicks(3);
				learned.addAll(Arrays.asList(had.recipes));
			}

			context.waitTicks(25);
			command(server, "advancement grant @p only minecraft:story/form_obsidian");
			context.waitTicks(5);
			check(learned(server).equals(learned), "the recipes should be learned in any world: know " + learned(server) + ", should " + learned);
			check(given(server).isEmpty() && told(context).isEmpty(), "none of the advancements should be given or shown in one of the game's own worlds: " + given(server) + ", " + told(context));
			String nether = toldOfTheNether(context);
			check(nether.contains("Portal"), "the game's own advancement for entering the Nether should be left as it is there: " + nether);
		}
	}
}
