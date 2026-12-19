package dev.outercraft;

import java.util.Locale;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.outercraft.command.OuterCraftCommands;
import dev.outercraft.environment.EclipseWatchers;
import dev.outercraft.handoff.HandoffPayload;
import dev.outercraft.handoff.HandoffService;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.pack.RocketPackPayload;
import dev.outercraft.pack.RocketPackService;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseClockPayload;
import dev.outercraft.universe.UniversePayload;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetBiomeSource;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Common (client + server) entry point.
 *
 * <p>Keep this class thin: it only wires things up. Real logic lives in the feature packages
 * ({@code math}, {@code universe}, {@code worldgen}, ...).
 */
public final class OuterCraft implements ModInitializer {
	public static final String MOD_ID = "outercraft";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** Keeps chunks of neighboring planet faces loaded while a player can see them. They also tick, so mobs and water on the far side of an edge keep moving. */
	public static final TicketType FOREIGN_VIEW_TICKET = new TicketType(0L, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION);
	/**
	 * Has a chunk made for the far ground in the background (see {@code RealGround}), then let go a second after it
	 * is done (the time only runs once the chunk is ready). It loads the chunk without ticking it.
	 */
	public static final TicketType FAR_GROUND_TICKET = new TicketType(20L, TicketType.FLAG_LOADING);

	@Override
	public void onInitialize() {
		// Lets world presets and saved worlds refer to the generator as "outercraft:universe".
		Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("universe"), UniverseChunkGenerator.CODEC);
		Registry.register(BuiltInRegistries.BIOME_SOURCE, id("planets"), PlanetBiomeSource.CODEC);
		dev.outercraft.worldgen.ModdedBiomes.init();
		OuterCraftItems.init();
		// Torches and lanterns gone out for want of air.
		dev.outercraft.block.BurntOut.init();
		dev.outercraft.worldgen.alien.AlienStructures.init();
		OuterCraftSounds.init();

		Registry.register(BuiltInRegistries.TICKET_TYPE, id("foreign_view"), FOREIGN_VIEW_TICKET);
		Registry.register(BuiltInRegistries.TICKET_TYPE, id("far_ground"), FAR_GROUND_TICKET);

		PayloadTypeRegistry.serverboundPlay().register(HandoffPayload.TYPE, HandoffPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(HandoffPayload.TYPE, (payload, context) ->
				context.server().execute(() -> HandoffService.onPlayerHandoff(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("HandoffService", HandoffService::tick));

		// The Nether's layers (Phase 7d): players move themselves between them, the server checks; everything else it moves.
		PayloadTypeRegistry.serverboundPlay().register(dev.outercraft.nether.NetherCrossPayload.TYPE, dev.outercraft.nether.NetherCrossPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(dev.outercraft.nether.NetherCrossPayload.TYPE, (payload, context) ->
				context.server().execute(() -> dev.outercraft.nether.NetherService.onPlayerCross(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("NetherService", dev.outercraft.nether.NetherService::tick));

		// Rocket packs: the client pushes, the server burns the fuel (and is told about the brake).
		PayloadTypeRegistry.serverboundPlay().register(RocketPackPayload.TYPE, RocketPackPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(RocketPackPayload.TYPE, (payload, context) ->
				context.server().execute(() -> RocketPackService.onBrake(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("RocketPackService", RocketPackService::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> RocketPackService.forget(handler.player));

		// Thrusters fired in reverse (attack held): the client pushes, the server burns the fuel.
		PayloadTypeRegistry.serverboundPlay().register(dev.outercraft.item.ReverseThrustPayload.TYPE, dev.outercraft.item.ReverseThrustPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(dev.outercraft.item.ReverseThrustPayload.TYPE, (payload, context) ->
				context.server().execute(() -> dev.outercraft.item.ReverseThrust.onPayload(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("ReverseThrust", dev.outercraft.item.ReverseThrust::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> dev.outercraft.item.ReverseThrust.forget(handler.player));

		// Crashes: a player's own game knows when it hits something; the server does the harm.
		PayloadTypeRegistry.serverboundPlay().register(dev.outercraft.physics.CrashPayload.TYPE, dev.outercraft.physics.CrashPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(dev.outercraft.physics.CrashPayload.TYPE, (payload, context) ->
				context.server().execute(() -> dev.outercraft.physics.CrashPayload.onCrash(context.player(), payload)));

		// The eclipse Watchers: gathered while an eclipse is total, gone when it ends.
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("EclipseWatchers", EclipseWatchers::tick));
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> EclipseWatchers.afterDamage(entity, source));
		ServerEntityEvents.ENTITY_LOAD.register(EclipseWatchers::onLoad);

		// Meteors coming down now and then, and their game rules.
		dev.outercraft.environment.Impacts.init();
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("Impacts", dev.outercraft.environment.Impacts::tick));
		ServerEntityEvents.ENTITY_LOAD.register(dev.outercraft.environment.Impacts::onLoad);

		// A frozen world's cold, out in its crust.
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("Cold", dev.outercraft.environment.Cold::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> dev.outercraft.environment.Cold.forget(handler.player));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			dev.outercraft.environment.ThinAir.forget(handler.player);
			dev.outercraft.environment.SealedRooms.forget(handler.player);
		});

		// Squid and glow squid swimming in gas giants' gas.
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("GiantGas", dev.outercraft.environment.GiantGas::tick));

		// Icy moons' geysers and the glow squid of their hidden oceans; volcanoes' eruptions.
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("Geysers", dev.outercraft.environment.Geysers::tick));
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("HiddenOcean", dev.outercraft.environment.HiddenOcean::tick));
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("Eruptions", dev.outercraft.environment.Eruptions::tick));

		// Terraforming: what has grown on each world, told to clients; animals come to the ones made breathable.
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.environment.TerraformingPayload.TYPE, dev.outercraft.environment.TerraformingPayload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(dev.outercraft.debug.Costs.server("Terraforming", dev.outercraft.environment.Terraforming::tick));
		// Sealed rooms: found round players where the world's air is not breathable, their air told to them.
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.environment.RoomAirPayload.TYPE, dev.outercraft.environment.RoomAirPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.environment.RoomPull.Payload.TYPE, dev.outercraft.environment.RoomPull.Payload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(dev.outercraft.debug.Costs.server("SealedRooms", dev.outercraft.environment.SealedRooms::tick));
		// Cells on a boundary between faces, kept in both faces' maps: put in step as their chunks load.
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> dev.outercraft.universe.SharedCells.loaded(level, chunk));
		// Players' tilts (worked out by each client), passed on to the others who can see them.
		PayloadTypeRegistry.serverboundPlay().register(dev.outercraft.players.TiltPayload.TYPE, dev.outercraft.players.TiltPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.players.TiltPayload.TYPE, dev.outercraft.players.TiltPayload.CODEC);
		net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(dev.outercraft.players.TiltPayload.TYPE,
				(payload, context) -> dev.outercraft.players.Tilts.heard(context.player(), payload));
		net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents.START_TRACKING.register(dev.outercraft.players.Tilts::startedTracking);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> dev.outercraft.players.Tilts.forget(handler.player));
		// What has changed on planets' ground, for their far models: kept with chunks, measured every few seconds, told to clients.
		dev.outercraft.lod.FarGround.init();
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.lod.FarGroundPayload.TYPE, dev.outercraft.lod.FarGroundPayload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(dev.outercraft.debug.Costs.server("FarGround", dev.outercraft.lod.FarGround::tick));
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_UNLOAD.register(dev.outercraft.lod.FarGround::unloaded);
		// What planets' chunks really look like from afar, trees and builds and all: summed up, kept on disk, made in the background round players, sent to them.
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.lod.RealGroundPayload.TYPE, dev.outercraft.lod.RealGroundPayload.CODEC);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_LOAD.register(dev.outercraft.lod.RealGround::loaded);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_UNLOAD.register(dev.outercraft.lod.RealGround::changed);
		ServerTickEvents.END_SERVER_TICK.register(dev.outercraft.debug.Costs.server("RealGround", dev.outercraft.lod.RealGround::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> dev.outercraft.lod.RealGround.left(handler.player));
		ServerTickEvents.END_SERVER_TICK.register(dev.outercraft.debug.Costs.server("SharedCells", dev.outercraft.universe.SharedCells::tick));
		ServerTickEvents.START_SERVER_TICK.register(dev.outercraft.debug.Costs.serverStart("SystemsSent", dev.outercraft.universe.SystemsSent::tick));
		ServerTickEvents.END_SERVER_TICK.register(dev.outercraft.debug.Costs.server("CenterHorizon", dev.outercraft.universe.CenterHorizon::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> dev.outercraft.universe.SystemsSent.left(handler.player));
		net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> {
			dev.outercraft.universe.SystemsSent.changedLevel(player);
			dev.outercraft.galaxy.EndCrossings.cameInto(player);
		});
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("Herds", dev.outercraft.environment.Herds::tick));
		// Flying between galaxies in the End (Phase 7f).
		ServerTickEvents.END_LEVEL_TICK.register(dev.outercraft.debug.Costs.level("EndCrossings", dev.outercraft.galaxy.EndCrossings::tick));

		// Tell each arriving client what the bodies are, so it can draw the ones it has no chunks for,
		// and how far the universe's clock has been fast-forwarded, so it puts them in the right place.
		PayloadTypeRegistry.clientboundPlay().register(UniversePayload.TYPE, UniversePayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(UniverseClockPayload.TYPE, UniverseClockPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(dev.outercraft.galaxy.GalaxyGatePayload.TYPE, dev.outercraft.galaxy.GalaxyGatePayload.CODEC);
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (server.overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
				Universe joinedIn = dev.outercraft.universe.SystemsSent.homeOf(handler.player);
				sender.sendPacket(new UniversePayload(joinedIn != null ? joinedIn : UniverseDimension.universe(server.overworld())));
				dev.outercraft.universe.OldWorlds.joined(handler.player);
				dev.outercraft.universe.SystemsSent.joined(handler.player);
				sender.sendPacket(new UniverseClockPayload(UniverseClock.skipped()));
				sender.sendPacket(dev.outercraft.environment.Terraforming.everything());
				// The far ground's changes of the galaxy joined in (Phase 7f).
				dev.outercraft.lod.FarGround.everything(handler.player).forEach(sender::sendPacket);
			}
		});
		ServerLevelEvents.LOAD.register((server, level) -> {
			if (level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator) {
				checkHeight(level, generator.universe());
			}
		});
		ServerLifecycleEvents.SERVER_STARTED.register(UniverseClock::load);
		// Other galaxies made before, opened again (Phase 7f).
		ServerLifecycleEvents.SERVER_STARTED.register(dev.outercraft.galaxy.GalaxyWorlds::reopen);
		ServerLifecycleEvents.SERVER_STARTED.register(dev.outercraft.environment.Terraforming::load);
		ServerLifecycleEvents.SERVER_STARTED.register(dev.outercraft.lod.FarGround::load);
		ServerLifecycleEvents.SERVER_STARTED.register(dev.outercraft.lod.RealGround::load);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			UniverseClock.setSkipped(0);
			dev.outercraft.galaxy.GalaxyWorlds.forget();
			dev.outercraft.environment.Terraforming.forget();
			EclipseWatchers.clear();
			dev.outercraft.environment.SealedRooms.forget();
			dev.outercraft.universe.SharedCells.forget();
			dev.outercraft.lod.FarGround.forget();
			// Written out once the chunks have all been unloaded (and summed up) as the server stopped.
			dev.outercraft.lod.RealGround.save();
			dev.outercraft.lod.RealGround.forget();
			dev.outercraft.players.Tilts.forget();
			dev.outercraft.environment.Impacts.clear();
		});

		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> OuterCraftCommands.register(dispatcher));

		LOGGER.info("OuterCraft initialized");
	}

	/**
	 * Each face of a planet uses the world's height as "up", from the planet's center to the edge of
	 * space, so the world has to be tall enough for its biggest planet. The world's size picks a
	 * dimension type that is; this catches a world whose type was changed by hand or by a data pack,
	 * before any of its planets are generated wrong.
	 */
	private static void checkHeight(ServerLevel level, Universe universe) {
		WorldScale.Band height = new WorldScale.Band(universe.scale(), "", level.getMinY(), level.getMinY() + level.getHeight());

		for (BodySpec body : universe.bodies()) {
			if (body.hasSurface() && !WorldScale.fits(height, body.halfWidth())) {
				throw new IllegalStateException(String.format(Locale.ROOT,
						"This OuterCraft world is too short for its size (%.2fx): %s needs blocks from y %d to %.0f, but the world only runs from y %d to %d. "
								+ "Its dimension type should be outercraft:%s.",
						universe.scale(), body.name(), PlotLayout.SURFACE_Y - body.halfWidth(), PlotLayout.SURFACE_Y - body.halfWidth() + body.ceilingRadius(),
						height.minY(), height.maxY() - 1, WorldScale.band(universe.scale()).id()));
			}
		}

		for (OrbitingPlot plot : universe.plots()) {
			int middle = plot.transform().originY();

			if (middle - plot.reach() < height.minY() || middle + plot.reach() >= height.maxY()) {
				throw new IllegalStateException(String.format(Locale.ROOT, "This OuterCraft world is too short for its size (%.2fx): %s needs blocks from y %d to %d.",
						universe.scale(), plot.name(), middle - plot.reach(), middle + plot.reach()));
			}
		}
	}

	/** Builds an {@code outercraft:<path>} identifier. */
	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
