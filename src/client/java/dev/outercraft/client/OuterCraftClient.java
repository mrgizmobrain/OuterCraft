package dev.outercraft.client;

import java.util.List;
import java.util.function.Consumer;

import org.joml.Quaternionf;
import org.joml.Vector3d;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.block.BurntOut;
import dev.outercraft.client.compat.distanthorizons.DistantHorizonsOff;
import dev.outercraft.client.compat.iris.IrisTargets;
import dev.outercraft.client.debug.ClientCosts;
import dev.outercraft.client.debug.FrameProbe;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.nether.BlackHoleRenderer;
import dev.outercraft.client.nether.ClientNetherCrossing;
import dev.outercraft.client.nether.GatewayRenderer;
import dev.outercraft.client.nether.NetherLayerThings;
import dev.outercraft.client.nether.NetherRumble;
import dev.outercraft.client.pack.ReentryGlow;
import dev.outercraft.client.pack.ReverseThrustControl;
import dev.outercraft.client.pack.ThrusterPackControl;
import dev.outercraft.client.pack.ThrusterPackLayer;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.DeckTint;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.ForeignFaceRenderer;
import dev.outercraft.client.render.GalaxyGlows;
import dev.outercraft.client.render.InterstellarStars;
import dev.outercraft.client.render.KnownGround;
import dev.outercraft.client.render.Plumes;
import dev.outercraft.client.render.ShootingStars;
import dev.outercraft.client.render.StarGlare;
import dev.outercraft.client.render.WindStorm;
import dev.outercraft.client.round.RoundSwitch;
import dev.outercraft.client.round.RoundWalk;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.client.sound.EngineSound;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.client.view.PlayerTilts;
import dev.outercraft.environment.AirFlow;
import dev.outercraft.environment.LocalSky;
import dev.outercraft.environment.LocalWeather;
import dev.outercraft.environment.RoomAirPayload;
import dev.outercraft.environment.RoomPull;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.environment.TerraformingPayload;
import dev.outercraft.galaxy.GalaxyGatePayload;
import dev.outercraft.lod.FarGroundPayload;
import dev.outercraft.lod.RealGroundPayload;
import dev.outercraft.nether.BandMovement;
import dev.outercraft.pack.FlightReadout;
import dev.outercraft.physics.CrashPayload;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.players.TiltPayload;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseClockPayload;
import dev.outercraft.universe.UniversePayload;

/** Client-only entry point: rendering, camera and input hooks are registered from here. */
public final class OuterCraftClient implements ClientModInitializer {
	/** What a burnt-out lantern's glass (and the flame drawn in it) is darkened by. */
	private static final int BURNT_OUT_GLASS = 0xFF4A4A4A;

	/** (Each event's listeners run in the order they are registered here.) */
	@Override
	public void onInitializeClient() {
		ClientSettings.load();
		FlightReadout.wanted = ClientSettings.FLIGHT_READOUT::get;
		ticks();
		drawing();
		otherMods();
		hearing();
		viewer();
		OuterCraft.LOGGER.info("OuterCraft client initialized");
	}

	/** What goes on every tick: the player's own moves, their engines, and what stirs round them. */
	private static void ticks() {
		ClientTickEvents.START_CLIENT_TICK.register(ClientCosts.startTick("ClientSystem", ClientSystem::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ClientHandoff", ClientHandoff::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ClientNetherCrossing", ClientNetherCrossing::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("NetherRumble", NetherRumble::tick));
		SpacePhysics.crashReporter = damage -> {
			if (ClientPlayNetworking.canSend(CrashPayload.TYPE)) {
				ClientPlayNetworking.send(new CrashPayload(damage));
			}
		};
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ReentryGlow", ReentryGlow::tick));
		ThrusterPackControl.init();
		RoundWalk.init();
		RoundSwitch.init();
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ReverseThrustControl", ReverseThrustControl::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("EngineSound", EngineSound::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("PlayerOrientation", PlayerOrientation::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("PlayerTilts", PlayerTilts::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("RoundSwitch", RoundSwitch::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("RoundWalk", RoundWalk::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ShootingStars", ShootingStars::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("WindStorm", WindStorm::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("Plumes", Plumes::tick));
	}

	/** What is drawn: in the world, and over it. */
	private static void drawing() {
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, OuterCraft.id("interstellar_readout"), InterstellarStars::hud);
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, OuterCraft.id("galaxy_readout"), GalaxyGlows::hud);
		HudElementRegistry.attachElementBefore(VanillaHudElements.MISC_OVERLAYS, OuterCraft.id("star_glare"), StarGlare::hud);

		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("FOREIGN_FACES", ForeignFaceRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("GatewayRenderer", GatewayRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("BlackHoleRenderer", BlackHoleRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("NetherLayerThings", NetherLayerThings::submit));
		// Planets' cloud shells overhead, in place of the game's flat clouds.
		LevelRenderEvents.END_MAIN.register(ClientCosts.endMain("CloudShellRenderer", CloudShellRenderer::renderNear));
		LevelRenderEvents.COLLECT_SUBMITS.register(context -> FrameProbe.frame(System.nanoTime()));
		ClientTickEvents.START_CLIENT_TICK.register(minecraft -> FrameProbe.ticked());

		ThrusterPackLayer.init();
		// A burnt-out lantern's glass is dark, with no flame behind it.
		BlockColorRegistry.register(List.of(BlockTintSources.constant(BURNT_OUT_GLASS)), BurntOut.LANTERN);
		DeckTint.init();
		DistantBodies.init();
	}

	private static void otherMods() {
		// With Iris: the real star for shader packs, and OuterCraft's own drawing into the pack's targets.
		if (FabricLoader.getInstance().isModLoaded("iris")) {
			IrisTargets.install();
		}

		// Distant Horizons is kept out of the universe (Voxy is too, by a mixin).
		if (FabricLoader.getInstance().isModLoaded("distanthorizons")) {
			DistantHorizonsOff.install();
		}
	}

	/** What the server says, and what is forgotten of its world on leaving it. */
	private static void hearing() {
		heard(UniversePayload.TYPE, DistantBodies::onUniverse);
		heard(GalaxyGatePayload.TYPE, GalaxyGlows::heard);
		heard(UniverseClockPayload.TYPE, payload -> UniverseClock.setSkipped(payload.skipped()));
		heard(RoomAirPayload.TYPE, payload -> SealedRooms.heard(payload.air()));
		heard(RoomPull.Payload.TYPE, OuterCraftClient::pulled);
		heard(TerraformingPayload.TYPE, payload -> Terraforming.heard(payload.grown()));
		heard(TiltPayload.TYPE, PlayerTilts::heard);
		heard(FarGroundPayload.TYPE, payload -> DistantBodies.heardGround(payload.body(), payload.changes()));
		heard(RealGroundPayload.TYPE, KnownGround::heard);

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> KnownGround.joined(client)));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> WorldMemory.clientLeft(client.getSingleplayerServer() != null)));
	}

	/** Something the server sends, taken in on the client's own thread. */
	private static <T extends CustomPacketPayload> void heard(CustomPacketPayload.Type<T> type, Consumer<T> take) {
		ClientPlayNetworking.registerGlobalReceiver(type, (payload, context) -> context.client().execute(() -> take.accept(payload)));
	}

	/** Air rushing out of a room (or in) has taken hold of the player. */
	private static void pulled(RoomPull.Payload payload) {
		LocalPlayer player = Minecraft.getInstance().player;

		if (player != null) {
			Vec3 v = player.getDeltaMovement();
			Vector3d carried = AirFlow.carry(new Vector3d(v.x, v.y, v.z), new Vector3d(payload.x(), payload.y(), payload.z()), payload.hold());
			player.setDeltaMovement(carried.x, carried.y, carried.z);

			if (payload.squeeze()) {
				RoomPull.squeeze(player, player.level().getGameTime());
			}
		}
	}

	/** What the common code asks of this client's own view. */
	private static void viewer() {
		// In the Nether's band the local player moves along their own tilted view (PlayerOrientation.netherTick).
		BandMovement.tiltOf = entity -> entity == Minecraft.getInstance().player && PlayerOrientation.isTilted()
				? PlayerOrientation.tilt(new Quaternionf()) : null;
		// The sky over the camera decides how dark the world looks and whether it rains, for this client.
		LocalSky.clientViewer = OuterCraftClient::camera;
		LocalWeather.viewerHasWeather = () -> {
			Vec3 at = camera();
			return at == null || LocalWeather.hasWeather(at.x, at.z);
		};
	}

	private static Vec3 camera() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.gameRenderer == null ? null : minecraft.gameRenderer.mainCamera().position();
	}
}
