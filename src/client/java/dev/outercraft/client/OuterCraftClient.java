package dev.outercraft.client;

import java.util.List;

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
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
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
import dev.outercraft.client.pack.RocketPackControl;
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
import dev.outercraft.physics.CrashPayload;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.players.TiltPayload;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseClockPayload;
import dev.outercraft.universe.UniversePayload;

/** Client-only entry point: rendering, camera and input hooks are registered from here. */
public final class OuterCraftClient implements ClientModInitializer {
	private static final ForeignFaceRenderer FOREIGN_FACES = new ForeignFaceRenderer();
	/** What a burnt-out lantern's glass (and the flame drawn in it) is darkened by. */
	private static final int BURNT_OUT_GLASS = 0xFF4A4A4A;

	@Override
	public void onInitializeClient() {
		ClientTickEvents.START_CLIENT_TICK.register(ClientCosts.startTick("ClientSystem", ClientSystem::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ClientHandoff", ClientHandoff::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ClientNetherCrossing", ClientNetherCrossing::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("NetherRumble", NetherRumble::tick));
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				OuterCraft.id("interstellar_readout"), InterstellarStars::hud);
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				OuterCraft.id("galaxy_readout"), GalaxyGlows::hud);
		HudElementRegistry.attachElementBefore(VanillaHudElements.MISC_OVERLAYS,
				OuterCraft.id("star_glare"), StarGlare::hud);
		SpacePhysics.crashReporter = damage -> {
			if (ClientPlayNetworking.canSend(CrashPayload.TYPE)) {
				ClientPlayNetworking.send(new CrashPayload(damage));
			}
		};
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ReentryGlow", ReentryGlow::tick));
		RocketPackControl.init();
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ReverseThrustControl", ReverseThrustControl::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("PlayerOrientation", PlayerOrientation::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("PlayerTilts", PlayerTilts::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("ShootingStars", ShootingStars::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("WindStorm", WindStorm::tick));
		ClientTickEvents.END_CLIENT_TICK.register(ClientCosts.tick("Plumes", Plumes::tick));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("FOREIGN_FACES", FOREIGN_FACES::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("GatewayRenderer", GatewayRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("BlackHoleRenderer", BlackHoleRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientCosts.submits("NetherLayerThings", NetherLayerThings::submit));
		// Planets' cloud shells overhead, in place of the game's flat clouds.
		LevelRenderEvents.END_MAIN.register(ClientCosts.endMain("CloudShellRenderer", CloudShellRenderer::renderNear));
		LevelRenderEvents.COLLECT_SUBMITS.register(context -> FrameProbe.frame(System.nanoTime()));
		ClientTickEvents.START_CLIENT_TICK.register(minecraft -> FrameProbe.ticked());

		// A burnt-out lantern's glass is dark, with no flame behind it.
		BlockColorRegistry.register(
				List.of(BlockTintSources.constant(BURNT_OUT_GLASS)), BurntOut.LANTERN);
		DeckTint.init();

		DistantBodies.init();

		// With Iris: the real star for shader packs, and OuterCraft's own drawing into the pack's targets.
		if (FabricLoader.getInstance().isModLoaded("iris")) {
			IrisTargets.install();
		}

		// Distant Horizons is kept out of the universe (Voxy is too, by a mixin).
		if (FabricLoader.getInstance().isModLoaded("distanthorizons")) {
			DistantHorizonsOff.install();
		}
		ClientPlayNetworking.registerGlobalReceiver(UniversePayload.TYPE, (payload, context) -> context.client().execute(() -> DistantBodies.onUniverse(payload)));
		ClientPlayNetworking.registerGlobalReceiver(GalaxyGatePayload.TYPE,
				(payload, context) -> context.client().execute(() -> GalaxyGlows.heard(payload)));
		ClientPlayNetworking.registerGlobalReceiver(UniverseClockPayload.TYPE, (payload, context) -> context.client().execute(() -> UniverseClock.setSkipped(payload.skipped())));
		ClientPlayNetworking.registerGlobalReceiver(RoomAirPayload.TYPE,
				(payload, context) -> context.client().execute(() -> SealedRooms.heard(payload.air())));
		ClientPlayNetworking.registerGlobalReceiver(RoomPull.Payload.TYPE, (payload, context) -> context.client().execute(() -> {
			var player = context.client().player;

			if (player != null) {
				Vec3 v = player.getDeltaMovement();
				Vector3d carried = AirFlow.carry(new Vector3d(v.x, v.y, v.z),
						new Vector3d(payload.x(), payload.y(), payload.z()), payload.hold());
				player.setDeltaMovement(carried.x, carried.y, carried.z);

				if (payload.squeeze()) {
					RoomPull.squeeze(player, player.level().getGameTime());
				}
			}
		}));
		ClientPlayNetworking.registerGlobalReceiver(TerraformingPayload.TYPE,
				(payload, context) -> context.client().execute(() -> Terraforming.heard(payload.grown())));
		// In the Nether's band the local player moves along their own tilted view (PlayerOrientation.netherTick).
		BandMovement.tiltOf = entity -> entity == Minecraft.getInstance().player && PlayerOrientation.isTilted()
				? PlayerOrientation.tilt(new Quaternionf()) : null;
		ClientPlayNetworking.registerGlobalReceiver(TiltPayload.TYPE,
				(payload, context) -> context.client().execute(() -> PlayerTilts.heard(payload)));
		ClientPlayNetworking.registerGlobalReceiver(FarGroundPayload.TYPE,
				(payload, context) -> context.client().execute(() -> DistantBodies.heardGround(payload.body(), payload.changes())));
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> KnownGround.joined(client)));
		ClientPlayNetworking.registerGlobalReceiver(RealGroundPayload.TYPE,
				(payload, context) -> context.client().execute(() -> KnownGround.heard(payload)));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
			GalaxyGlows.forget();
			DistantBodies.reset();
			ClientSystem.forget();
			KnownGround.forget();
			PlayerTilts.reset();
			UniverseClock.setSkipped(0);
			SealedRooms.clientAir = null;

			// A world played here forgets its own when its server stops (and another may have started by now).
			if (client.getSingleplayerServer() == null) {
				Terraforming.forget();
			}
		}));

		// The sky over the camera decides how dark the world looks and whether it rains, for this client.
		LocalSky.clientViewer = OuterCraftClient::camera;
		LocalWeather.viewerHasWeather = () -> {
			Vec3 at = camera();
			return at == null || LocalWeather.hasWeather(at.x, at.z);
		};

		OuterCraft.LOGGER.info("OuterCraft client initialized");
	}

	private static Vec3 camera() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.gameRenderer == null ? null : minecraft.gameRenderer.mainCamera().position();
	}
}
