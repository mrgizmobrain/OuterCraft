package dev.outercraft.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.debug.FrameProbe;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.pack.RocketPackControl;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.ForeignFaceRenderer;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.environment.LocalSky;
import dev.outercraft.environment.LocalWeather;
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
		ClientTickEvents.START_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.startTick("ClientSystem", ClientSystem::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("ClientHandoff", ClientHandoff::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("ClientNetherCrossing", dev.outercraft.client.nether.ClientNetherCrossing::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("NetherRumble", dev.outercraft.client.nether.NetherRumble::tick));
		net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.attachElementBefore(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CHAT,
				dev.outercraft.OuterCraft.id("interstellar_readout"), dev.outercraft.client.render.InterstellarStars::hud);
		net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.attachElementBefore(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CHAT,
				dev.outercraft.OuterCraft.id("galaxy_readout"), dev.outercraft.client.render.GalaxyGlows::hud);
		net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.attachElementBefore(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.MISC_OVERLAYS,
				dev.outercraft.OuterCraft.id("star_glare"), dev.outercraft.client.render.StarGlare::hud);
		dev.outercraft.physics.SpacePhysics.crashReporter = damage -> {
			if (ClientPlayNetworking.canSend(dev.outercraft.physics.CrashPayload.TYPE)) {
				ClientPlayNetworking.send(new dev.outercraft.physics.CrashPayload(damage));
			}
		};
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("ReentryGlow", dev.outercraft.client.pack.ReentryGlow::tick));
		RocketPackControl.init();
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("ReverseThrustControl", dev.outercraft.client.pack.ReverseThrustControl::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("PlayerOrientation", PlayerOrientation::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("PlayerTilts", dev.outercraft.client.view.PlayerTilts::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("ShootingStars", dev.outercraft.client.render.ShootingStars::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("WindStorm", dev.outercraft.client.render.WindStorm::tick));
		ClientTickEvents.END_CLIENT_TICK.register(dev.outercraft.client.debug.ClientCosts.tick("Plumes", dev.outercraft.client.render.Plumes::tick));
		LevelRenderEvents.COLLECT_SUBMITS.register(dev.outercraft.client.debug.ClientCosts.submits("FOREIGN_FACES", FOREIGN_FACES::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(dev.outercraft.client.debug.ClientCosts.submits("GatewayRenderer", dev.outercraft.client.nether.GatewayRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(dev.outercraft.client.debug.ClientCosts.submits("BlackHoleRenderer", dev.outercraft.client.nether.BlackHoleRenderer::submit));
		LevelRenderEvents.COLLECT_SUBMITS.register(dev.outercraft.client.debug.ClientCosts.submits("NetherLayerThings", dev.outercraft.client.nether.NetherLayerThings::submit));
		// Planets' cloud shells overhead, in place of the game's flat clouds.
		LevelRenderEvents.END_MAIN.register(dev.outercraft.client.debug.ClientCosts.endMain("CloudShellRenderer", dev.outercraft.client.render.CloudShellRenderer::renderNear));
		LevelRenderEvents.COLLECT_SUBMITS.register(context -> FrameProbe.frame(System.nanoTime()));
		ClientTickEvents.START_CLIENT_TICK.register(minecraft -> FrameProbe.ticked());

		// A burnt-out lantern's glass is dark, with no flame behind it.
		net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry.register(
				java.util.List.of(net.minecraft.client.color.block.BlockTintSources.constant(BURNT_OUT_GLASS)), dev.outercraft.block.BurntOut.LANTERN);

		DistantBodies.init();

		// With Iris: the real star for shader packs, and OuterCraft's own drawing into the pack's targets.
		if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris")) {
			dev.outercraft.client.compat.iris.IrisTargets.install();
		}

		// Distant Horizons is kept out of the universe (Voxy is too, by a mixin).
		if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("distanthorizons")) {
			dev.outercraft.client.compat.distanthorizons.DistantHorizonsOff.install();
		}
		ClientPlayNetworking.registerGlobalReceiver(UniversePayload.TYPE, (payload, context) -> context.client().execute(() -> DistantBodies.onUniverse(payload)));
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.galaxy.GalaxyGatePayload.TYPE,
				(payload, context) -> context.client().execute(() -> dev.outercraft.client.render.GalaxyGlows.heard(payload)));
		ClientPlayNetworking.registerGlobalReceiver(UniverseClockPayload.TYPE, (payload, context) -> context.client().execute(() -> UniverseClock.setSkipped(payload.skipped())));
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.environment.RoomAirPayload.TYPE,
				(payload, context) -> context.client().execute(() -> dev.outercraft.environment.SealedRooms.heard(payload.air())));
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.environment.RoomPull.Payload.TYPE, (payload, context) -> context.client().execute(() -> {
			var player = context.client().player;

			if (player != null) {
				net.minecraft.world.phys.Vec3 v = player.getDeltaMovement();
				org.joml.Vector3d carried = dev.outercraft.environment.AirFlow.carry(new org.joml.Vector3d(v.x, v.y, v.z),
						new org.joml.Vector3d(payload.x(), payload.y(), payload.z()), payload.hold());
				player.setDeltaMovement(carried.x, carried.y, carried.z);

				if (payload.squeeze()) {
					dev.outercraft.environment.RoomPull.squeeze(player, player.level().getGameTime());
				}
			}
		}));
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.environment.TerraformingPayload.TYPE,
				(payload, context) -> context.client().execute(() -> dev.outercraft.environment.Terraforming.heard(payload.grown())));
		// In the Nether's band the local player moves along their own tilted view (PlayerOrientation.netherTick).
		dev.outercraft.nether.BandMovement.tiltOf = entity -> entity == net.minecraft.client.Minecraft.getInstance().player && dev.outercraft.client.view.PlayerOrientation.isTilted()
				? dev.outercraft.client.view.PlayerOrientation.tilt(new org.joml.Quaternionf()) : null;
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.players.TiltPayload.TYPE,
				(payload, context) -> context.client().execute(() -> dev.outercraft.client.view.PlayerTilts.heard(payload)));
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.lod.FarGroundPayload.TYPE,
				(payload, context) -> context.client().execute(() -> DistantBodies.heardGround(payload.body(), payload.changes())));
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> dev.outercraft.client.render.KnownGround.joined(client)));
		ClientPlayNetworking.registerGlobalReceiver(dev.outercraft.lod.RealGroundPayload.TYPE,
				(payload, context) -> context.client().execute(() -> dev.outercraft.client.render.KnownGround.heard(payload)));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
			dev.outercraft.client.render.GalaxyGlows.forget();
			DistantBodies.reset();
			ClientSystem.forget();
			dev.outercraft.client.render.KnownGround.forget();
			dev.outercraft.client.view.PlayerTilts.reset();
			UniverseClock.setSkipped(0);
			dev.outercraft.environment.SealedRooms.clientAir = null;

			// A world played here forgets its own when its server stops (and another may have started by now).
			if (client.getSingleplayerServer() == null) {
				dev.outercraft.environment.Terraforming.forget();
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
