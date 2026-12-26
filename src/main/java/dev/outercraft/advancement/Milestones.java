package dev.outercraft.advancement;

import org.jspecify.annotations.Nullable;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import dev.outercraft.OuterCraft;
import dev.outercraft.environment.EclipseWatchers;
import dev.outercraft.environment.GiantGas;
import dev.outercraft.environment.HiddenOcean;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyPlaces;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.HarshStart;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.Stations;

/**
 * Notices the {@link Milestone}s players reach, for the advancements that lead them on through the mod. Those that are places are
 * looked for here, where each player is about once a second; the others are said by whatever does them ({@link #reach}). A
 * milestone may be reached any number of times: the game drops what no advancement waits for any more.
 */
public final class Milestones {
	/** How often (ticks) it is looked where a player is: as often as the game looks for its own advancements. */
	private static final int EVERY = 20;
	/** The first of the advancements, which every player in an OuterCraft world has from the start. */
	private static final Identifier FIRST = OuterCraft.id("journey/root");

	private Milestones() {
	}

	/** Called once when the mod starts: what advancement files know these by. */
	public static void init() {
		Registry.register(BuiltInRegistries.TRIGGER_TYPES, OuterCraft.id("milestone"), MilestoneTrigger.MILESTONE);
		Registry.register(BuiltInRegistries.LOOT_CONDITION_TYPE, OuterCraft.id("in_outercraft_world"), InOuterCraftWorld.CODEC);
	}

	/** Tells a player joining an OuterCraft world who has none of the advancements yet where to find them. */
	public static void joined(ServerPlayer player) {
		AdvancementHolder first = player.level().getServer().getAdvancements().get(FIRST);

		if (first != null && !player.getAdvancements().getOrStartProgress(first).isDone()) {
			player.sendSystemMessage(Component.translatable("outercraft.advancement.begin", Component.keybind("key.advancements")));
		}
	}

	/** A player has reached one. */
	public static void reach(ServerPlayer player, Milestone milestone) {
		MilestoneTrigger.MILESTONE.trigger(player, milestone);
	}

	/** Everyone on a body has reached one: something came of what has grown there, whoever planted it. */
	public static void reachOn(MinecraftServer server, int galaxy, BodySpec body, Milestone milestone) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Universe universe = UniverseDimension.of(player.level());
			Frame frame = universe == null || universe.galaxy() != galaxy ? null : universe.frameAt(player.getX(), player.getY(), player.getZ());

			if (frame != null && frame.isFace() && frame.body().number() == body.number() && !player.isSpectator()) {
				reach(player, milestone);
			}
		}
	}

	/** A player has gone from one frame of the universe to another, by themselves or in a boat. */
	public static void crossed(ServerPlayer player, Frame from, Frame to) {
		if (from.isFace() && to.isFace() && from.body().number() == to.body().number() && !player.isSpectator()) {
			reach(player, Milestone.OVER_AN_EDGE);
		}
	}

	/** A player has gone down through a star's sea into the Nether. */
	public static void intoTheNether(ServerPlayer player) {
		reach(player, Milestone.STAR);
		reach(player, Milestone.NETHER_BY_STAR);
	}

	/** A player has come out of the Nether by a star's gateway, in their galaxy. */
	public static void outByGateway(ServerPlayer player, int system) {
		if (Galaxies.number(player.level()) != 0 || system != HarshStart.beginning(player.level().getServer().overworld()).system()) {
			reach(player, Milestone.OTHER_STARS_GATEWAY);
		}
	}

	/** Once a server tick: where each player has got to, each looked at once a second. */
	public static void tick(MinecraftServer server) {
		if (!InOuterCraftWorld.is(server)) {
			return;
		}

		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			// (By their own clocks, so not all in the same tick.)
			if (player.tickCount % EVERY == 0 && !player.isSpectator() && player.isAlive()) {
				look(player);
			}
		}
	}

	private static void look(ServerPlayer player) {
		reach(player, Milestone.BEGUN);
		ServerLevel level = player.level();
		Universe universe = UniverseDimension.of(level);

		if (universe != null) {
			Universe before = Universe.enter(universe);

			try {
				lookAmongTheStars(player, level, universe);
			} finally {
				Universe.leave(before);
			}
		} else if (NetherLayers.is(level)) {
			if (NetherLayers.layerAt(player.getZ()) == NetherLayers.Layer.ROOF && landed(player)) {
				reach(player, Milestone.NETHERS_ROOF);
			}
		} else if (level.dimension() == Level.END && landed(player)
				&& GalaxyPlaces.islandNear(Galaxies.shapeSeed(level.getServer().overworld().getSeed()), player.getX(), player.getZ(), GalaxyPlaces.ISLAND) > 0) {
			reach(player, Milestone.GALAXYS_ISLAND);
		}
	}

	private static void lookAmongTheStars(ServerPlayer player, ServerLevel level, Universe universe) {
		double x = player.getX(), y = player.getY(), z = player.getZ();
		boolean between = Interstellar.isIn(x, y, z);
		Frame frame = between ? null : universe.frameAt(x, y, z);

		if (universe.galaxy() != 0) {
			reach(player, Milestone.OTHER_GALAXY);
		}

		if (frame != null && frame.isFace()) {
			lookOnABody(player, level, universe, frame);
		} else if (between || frame != null) {
			reach(player, Milestone.SPACE);
		}

		if (between) {
			reach(player, Milestone.BETWEEN_THE_STARS);
		} else if (frame != null && frame.isPlot()) {
			if (frame.plot().kind() == OrbitingPlot.Kind.ASTEROIDS && Weightless.touching(player)) {
				reach(player, Milestone.ASTEROID);
			} else if (Stations.aboard(frame.plot(), x, y, z)) {
				reach(player, Milestone.SPACE_STATION);
			}
		}
	}

	private static void lookOnABody(ServerPlayer player, ServerLevel level, Universe universe, Frame frame) {
		BodySpec body = frame.body();
		double x = player.getX(), y = player.getY(), z = player.getZ();
		boolean home = universe.galaxy() == 0;

		if (home && EndPortalCore.holdsIt(body) && BodyGravity.inCore(frame, x, y, z)) {
			reach(player, Milestone.PEBBLES_CORE);
			GamesAdvancements.foundTheEndPortal(player);
		}

		if (EclipseWatchers.totalOver(level, universe, frame, player, UniverseClock.time(level))) {
			reach(player, Milestone.TOTAL_ECLIPSE);
		}

		if (!landed(player)) {
			return;
		}

		if (body.isStar()) {
			reach(player, Milestone.STAR);
			return;
		}

		BodySpec beginning = HarshStart.beginning(level.getServer().overworld());

		if (home && body.number() == beginning.number()) {
			reach(player, Milestone.side(frame.face()));
		} else if (body.kind() == BodySpec.Kind.PLANET) {
			reach(player, Milestone.OTHER_PLANET);

			if (home && body.isCradle()) {
				reach(player, Milestone.CRADLE_FROM_AFAR);
			}
		} else if (home && body.isPebble()) {
			reach(player, Milestone.PEBBLE);
		}

		if (!home || body.system() != beginning.system()) {
			reach(player, Milestone.OTHER_STARS_WORLD);
		}

		if (body.isTwin()) {
			reach(player, body.isSecondTwin() ? Milestone.SECOND_TWIN : Milestone.FIRST_TWIN);
		}

		Milestone kind = kind(PlanetTraits.of(universe, body));

		if (kind != null) {
			reach(player, kind);
		}

		if (stands(player.getRootVehicle()) && GiantGas.isUnderClouds(level, x, y, z)) {
			reach(player, Milestone.UNDER_A_GIANTS_CLOUDS);
		}

		if (LocalAir.inWarmDepths(frame, x, y, z)) {
			reach(player, Milestone.WARM_DEPTHS);
		}

		if (HiddenOcean.isIn(level, x, y, z)) {
			reach(player, Milestone.HIDDEN_OCEAN);
		}
	}

	private static @Nullable Milestone kind(@Nullable PlanetTraits world) {
		return world == null ? null : Milestone.planet(world.type());
	}

	/** Whether a player, or what they ride, is on the ground or in what covers it (water, lava, a gas giant's clouds), not flying over it. */
	private static boolean landed(ServerPlayer player) {
		Entity on = player.getRootVehicle();
		return stands(on) || on.isInWater() || on.isInLava() || on.isInPowderSnow || on.wasInPowderSnow;
	}

	/** Whether an entity has blocks under its feet. (Whoever a command moves counts as on the ground they left until their own game says where they are.) */
	private static boolean stands(Entity entity) {
		return entity.onGround() && !entity.level().noBlockCollision(entity, entity.getBoundingBox().expandTowards(0, -0.1, 0));
	}
}
