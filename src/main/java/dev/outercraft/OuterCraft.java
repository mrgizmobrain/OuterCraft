package dev.outercraft;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.TicketType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.outercraft.command.OuterCraftCommands;
import dev.outercraft.handoff.HandoffPayload;
import dev.outercraft.handoff.HandoffService;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseClockPayload;
import dev.outercraft.universe.UniversePayload;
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

	@Override
	public void onInitialize() {
		// Lets world presets and saved worlds refer to the generator as "outercraft:universe".
		Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("universe"), UniverseChunkGenerator.CODEC);
		Registry.register(BuiltInRegistries.BIOME_SOURCE, id("planets"), PlanetBiomeSource.CODEC);
		OuterCraftItems.init();

		Registry.register(BuiltInRegistries.TICKET_TYPE, id("foreign_view"), FOREIGN_VIEW_TICKET);

		PayloadTypeRegistry.serverboundPlay().register(HandoffPayload.TYPE, HandoffPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(HandoffPayload.TYPE, (payload, context) ->
				context.server().execute(() -> HandoffService.onPlayerHandoff(context.player(), payload)));
		ServerTickEvents.END_LEVEL_TICK.register(HandoffService::tick);

		// Tell each arriving client what the bodies are, so it can draw the ones it has no chunks for,
		// and how far the universe's clock has been fast-forwarded, so it puts them in the right place.
		PayloadTypeRegistry.clientboundPlay().register(UniversePayload.TYPE, UniversePayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(UniverseClockPayload.TYPE, UniverseClockPayload.CODEC);
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (server.overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
				sender.sendPacket(new UniversePayload(Universe.forSeed(server.overworld().getSeed()).bodies()));
				sender.sendPacket(new UniverseClockPayload(UniverseClock.skipped()));
			}
		});
		ServerLifecycleEvents.SERVER_STARTED.register(UniverseClock::load);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> UniverseClock.setSkipped(0));

		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> OuterCraftCommands.register(dispatcher));

		LOGGER.info("OuterCraft initialized");
	}

	/** Builds an {@code outercraft:<path>} identifier. */
	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
