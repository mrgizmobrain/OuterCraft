package dev.outercraft;

import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;

import dev.outercraft.block.BurntOut;
import dev.outercraft.command.OuterCraftCommands;
import dev.outercraft.debug.Costs;
import dev.outercraft.environment.Cold;
import dev.outercraft.environment.EclipseWatchers;
import dev.outercraft.environment.Eruptions;
import dev.outercraft.environment.Geysers;
import dev.outercraft.environment.GiantGas;
import dev.outercraft.environment.Herds;
import dev.outercraft.environment.HiddenOcean;
import dev.outercraft.environment.Impacts;
import dev.outercraft.environment.RoomAirPayload;
import dev.outercraft.environment.RoomPull;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.environment.TerraformingPayload;
import dev.outercraft.environment.ThinAir;
import dev.outercraft.galaxy.EndCrossings;
import dev.outercraft.galaxy.GalaxyGatePayload;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.handoff.HandoffPayload;
import dev.outercraft.handoff.HandoffService;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.item.ReverseThrust;
import dev.outercraft.item.ReverseThrustPayload;
import dev.outercraft.lod.FarGround;
import dev.outercraft.lod.FarGroundPayload;
import dev.outercraft.lod.RealGround;
import dev.outercraft.lod.RealGroundPayload;
import dev.outercraft.nether.NetherCrossPayload;
import dev.outercraft.nether.NetherService;
import dev.outercraft.pack.RocketPackPayload;
import dev.outercraft.pack.RocketPackService;
import dev.outercraft.physics.CrashPayload;
import dev.outercraft.players.TiltPayload;
import dev.outercraft.players.Tilts;
import dev.outercraft.tracking.BlockColumns;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.CenterHorizon;
import dev.outercraft.universe.OldWorlds;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SharedCells;
import dev.outercraft.universe.SystemsSent;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseClockPayload;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.UniversePayload;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.EditableStructures;
import dev.outercraft.worldgen.ModdedBiomes;
import dev.outercraft.worldgen.PlanetBiomeSource;
import dev.outercraft.worldgen.UniverseChunkGenerator;
import dev.outercraft.worldgen.alien.AlienStructures;

/**
 * Common (client + server) entry point.
 *
 * <p>Keep this class thin: it only wires things up. Real logic lives in the feature packages
 * ({@code math}, {@code universe}, {@code worldgen}, ...).
 */
public final class OuterCraft implements ModInitializer {
	public static final String MOD_ID = "outercraft";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** Keeps chunks of neighboring planet faces loaded while a player can see them (see {@code ViewTickets}). */
	public static final TicketType FOREIGN_VIEW_TICKET = new TicketType(0L, TicketType.FLAG_LOADING);
	/**
	 * Has those of them within the simulation distance tick too, so mobs and water on the far side of an edge keep moving. (Every
	 * one of them did until 2026-12-23, however far off: with a long view, more than round the player on their own face.)
	 */
	public static final TicketType FOREIGN_TICKING_TICKET = new TicketType(0L, TicketType.FLAG_SIMULATION);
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
		ModdedBiomes.init();
		OuterCraftItems.init();
		// Torches and lanterns gone out for want of air.
		BurntOut.init();
		AlienStructures.init();
		OuterCraftSounds.init();

		Registry.register(BuiltInRegistries.TICKET_TYPE, id("foreign_view"), FOREIGN_VIEW_TICKET);
		Registry.register(BuiltInRegistries.TICKET_TYPE, id("foreign_ticking"), FOREIGN_TICKING_TICKET);
		Registry.register(BuiltInRegistries.TICKET_TYPE, id("far_ground"), FAR_GROUND_TICKET);

		PayloadTypeRegistry.serverboundPlay().register(HandoffPayload.TYPE, HandoffPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(HandoffPayload.TYPE, (payload, context) ->
				context.server().execute(() -> HandoffService.onPlayerHandoff(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("HandoffService", HandoffService::tick));

		// The Nether's layers (Phase 7d): players move themselves between them, the server checks; everything else it moves.
		PayloadTypeRegistry.serverboundPlay().register(NetherCrossPayload.TYPE, NetherCrossPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(NetherCrossPayload.TYPE, (payload, context) ->
				context.server().execute(() -> NetherService.onPlayerCross(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("NetherService", NetherService::tick));

		// Rocket packs: the client pushes, the server burns the fuel (and is told about the brake).
		PayloadTypeRegistry.serverboundPlay().register(RocketPackPayload.TYPE, RocketPackPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(RocketPackPayload.TYPE, (payload, context) ->
				context.server().execute(() -> RocketPackService.onBrake(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("RocketPackService", RocketPackService::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> RocketPackService.forget(handler.player));

		// Thrusters fired in reverse (attack held): the client pushes, the server burns the fuel.
		PayloadTypeRegistry.serverboundPlay().register(ReverseThrustPayload.TYPE, ReverseThrustPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(ReverseThrustPayload.TYPE, (payload, context) ->
				context.server().execute(() -> ReverseThrust.onPayload(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("ReverseThrust", ReverseThrust::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> ReverseThrust.forget(handler.player));

		// Crashes: a player's own game knows when it hits something; the server does the harm.
		PayloadTypeRegistry.serverboundPlay().register(CrashPayload.TYPE, CrashPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(CrashPayload.TYPE, (payload, context) ->
				context.server().execute(() -> CrashPayload.onCrash(context.player(), payload)));

		// The eclipse Watchers: gathered while an eclipse is total, gone when it ends.
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("EclipseWatchers", EclipseWatchers::tick));
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> EclipseWatchers.afterDamage(entity, source));
		ServerEntityEvents.ENTITY_LOAD.register(EclipseWatchers::onLoad);

		// Meteors coming down now and then, and their game rules.
		Impacts.init();
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("Impacts", Impacts::tick));
		ServerEntityEvents.ENTITY_LOAD.register(Impacts::onLoad);

		// A frozen world's cold, out in its crust.
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("Cold", Cold::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> Cold.forget(handler.player));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			ThinAir.forget(handler.player);
			SealedRooms.forget(handler.player);
		});

		// Squid and glow squid swimming in gas giants' gas.
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("GiantGas", GiantGas::tick));

		// Icy moons' geysers and the glow squid of their hidden oceans; volcanoes' eruptions.
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("Geysers", Geysers::tick));
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("HiddenOcean", HiddenOcean::tick));
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("Eruptions", Eruptions::tick));

		// Terraforming: what has grown on each world, told to clients; animals come to the ones made breathable.
		PayloadTypeRegistry.clientboundPlay().register(TerraformingPayload.TYPE, TerraformingPayload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(Costs.server("Terraforming", Terraforming::tick));
		// Sealed rooms: found round players where the world's air is not breathable, their air told to them.
		PayloadTypeRegistry.clientboundPlay().register(RoomAirPayload.TYPE, RoomAirPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RoomPull.Payload.TYPE, RoomPull.Payload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(Costs.server("SealedRooms", SealedRooms::tick));
		// Cells on a boundary between faces, kept in both faces' maps: put in step as their chunks load.
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> SharedCells.loaded(level, chunk));
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> BlockColumns.loaded(level, chunk));
		// Players' tilts (worked out by each client), passed on to the others who can see them.
		PayloadTypeRegistry.serverboundPlay().register(TiltPayload.TYPE, TiltPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(TiltPayload.TYPE, TiltPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(TiltPayload.TYPE,
				(payload, context) -> Tilts.heard(context.player(), payload));
		EntityTrackingEvents.START_TRACKING.register(Tilts::startedTracking);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> Tilts.forget(handler.player));
		// What has changed on planets' ground, for their far models: kept with chunks, measured every few seconds, told to clients.
		FarGround.init();
		PayloadTypeRegistry.clientboundPlay().register(FarGroundPayload.TYPE, FarGroundPayload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(Costs.server("FarGround", FarGround::tick));
		ServerChunkEvents.CHUNK_UNLOAD.register(FarGround::unloaded);
		// What planets' chunks really look like from afar, trees and builds and all: summed up, kept on disk, made in the background round players, sent to them.
		PayloadTypeRegistry.clientboundPlay().register(RealGroundPayload.TYPE, RealGroundPayload.CODEC);
		ServerChunkEvents.CHUNK_LOAD.register(RealGround::loaded);
		ServerTickEvents.END_SERVER_TICK.register(Costs.server("RealGround", RealGround::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> RealGround.left(handler.player));
		ServerTickEvents.END_SERVER_TICK.register(Costs.server("SharedCells", SharedCells::tick));
		ServerTickEvents.START_SERVER_TICK.register(Costs.serverStart("SystemsSent", SystemsSent::tick));
		ServerTickEvents.END_SERVER_TICK.register(Costs.server("CenterHorizon", CenterHorizon::tick));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SystemsSent.left(handler.player));
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> {
			SystemsSent.changedLevel(player);
			EndCrossings.cameInto(player);
		});
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("Herds", Herds::tick));
		// Flying between galaxies in the End (Phase 7f).
		ServerTickEvents.END_LEVEL_TICK.register(Costs.level("EndCrossings", EndCrossings::tick));

		// Tell each arriving client what the bodies are, so it can draw the ones it has no chunks for,
		// and how far the universe's clock has been fast-forwarded, so it puts them in the right place.
		PayloadTypeRegistry.clientboundPlay().register(UniversePayload.TYPE, UniversePayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(UniverseClockPayload.TYPE, UniverseClockPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(GalaxyGatePayload.TYPE, GalaxyGatePayload.CODEC);
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (server.overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
				Universe joinedIn = SystemsSent.homeOf(handler.player);
				sender.sendPacket(new UniversePayload(joinedIn != null ? joinedIn : UniverseDimension.universe(server.overworld())));
				OldWorlds.joined(handler.player);
				SystemsSent.joined(handler.player);
				sender.sendPacket(new UniverseClockPayload(UniverseClock.skipped()));
				sender.sendPacket(Terraforming.everything());
				// The far ground's changes of the galaxy joined in (Phase 7f).
				FarGround.everything(handler.player).forEach(sender::sendPacket);
			}
		});
		ServerLevelEvents.LOAD.register((server, level) -> {
			if (level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator) {
				checkHeight(level, generator.universe());
			}
		});
		// OuterCraft's own structures as edited with structure blocks, if they have been: read as chunks are made.
		ServerLifecycleEvents.SERVER_STARTING.register(EditableStructures::starting);
		ServerLifecycleEvents.SERVER_STARTED.register(UniverseClock::load);
		// Other galaxies made before, opened again (Phase 7f).
		ServerLifecycleEvents.SERVER_STARTED.register(GalaxyWorlds::reopen);
		ServerLifecycleEvents.SERVER_STARTED.register(Terraforming::load);
		ServerLifecycleEvents.SERVER_STARTED.register(FarGround::load);
		ServerLifecycleEvents.SERVER_STARTED.register(RealGround::load);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			EditableStructures.stopped();
			UniverseClock.setSkipped(0);
			GalaxyWorlds.forget();
			Terraforming.forget();
			EclipseWatchers.clear();
			SealedRooms.forget();
			SharedCells.forget();
			BlockColumns.forget();
			FarGround.forget();
			// Written out once the chunks have all been unloaded (and summed up) as the server stopped.
			RealGround.save();
			RealGround.finishSaving();
			RealGround.forget();
			Tilts.forget();
			Impacts.clear();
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
