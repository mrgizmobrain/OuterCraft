package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.item.CompassAim;
import dev.outercraft.client.nether.BlackHoleRenderer;
import dev.outercraft.client.nether.ClientNetherCrossing;
import dev.outercraft.client.nether.GatewayRenderer;
import dev.outercraft.client.nether.GatewaysOverPicture;
import dev.outercraft.client.nether.GlowOverPicture;
import dev.outercraft.client.nether.NetherLayerThings;
import dev.outercraft.client.render.StarGlare;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.nether.BlackHole;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.physics.Orientation;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.StarGround;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** The Nether: its layers, the band, the gateways and the black hole. Sections of {@link OuterCraftClientGameTest}. */
final class NetherChecks {
	private NetherChecks() {
	}

	/** Sections of the Nether's other layers drawn in the last frame, by Sodium or the game's own renderer. */
	static int netherSectionsDrawn() {
		return FoldedFaces.ACTIVE ? FoldedFaces.drawnLastFrame
				: FoldedSodium.foldedSectionsLastFrame;
	}

	static void checkNetherStructures(TestServerContext server) {
		String found = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			Registry<Structure> registry = s.registryAccess().lookupOrThrow(Registries.STRUCTURE);
			StringBuilder out = new StringBuilder();
			int area = NetherLayers.AREA;
			for (int z : new int[] {-area, area}) {
				for (var key : List.of(BuiltinStructures.FORTRESS, BuiltinStructures.BASTION_REMNANT)) {
					var set = HolderSet.direct(registry.getOrThrow(key));
					var at = nether.getChunkSource().getGenerator().findNearestMapStructure(nether, set, new BlockPos(0, 64, z), 100, false);
					if (at == null) {
						out.append(key.identifier().getPath()).append(" none near z ").append(z).append("; ");
						continue;
					}
					BlockPos pos = at.getFirst();
					var chunk = nether.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.STRUCTURE_STARTS);
					var start = chunk.getStartForStructure(at.getSecond().value());
					String box = start == null ? "no start" : start.getBoundingBox().toString();
					boolean inside = start != null && start.getBoundingBox().maxY() < NetherLayers.FLOOR_TOP && start.getBoundingBox().minY() >= 0;
					out.append(key.identifier().getPath()).append(" at ").append(pos.toShortString()).append(' ').append(box).append(inside ? "" : " OUT").append("; ");
				}
			}
			return out.toString();
		});
		OuterCraft.LOGGER.info("Nether structures: {}", found);
		if (found.contains("none") || found.contains("OUT") || found.contains("no start")) {
			throw new AssertionError("Nether structures missing or outside their layer: " + found);
		}
	}

	/**
	 * Phase 7d: the Nether's three layers. From the floor, the roof is drawn upside down overhead and the
	 * band between; flying up, one is handed into the band (no gravity) and then into the roof, whose gravity
	 * pulls the other way, the view rolling over; and back down again; and an item drifting down out of the
	 * band is handed to the floor. The server agrees on each move. Screenshots up from the floor and down
	 * (up) from the roof.
	 */
	static void checkNetherLayers(ClientGameTestContext context, TestServerContext server) {
		// (On the ground in the middle of Cradle's top face, wherever the sections before this one have left the player.)
		Vec3 home = server.computeOnServer(s -> {
			FaceTransform top = Universe.layout().home().faceTransform(CubeFace.POS_Y);
			return new Vec3(top.originX() + 0.5, s.overworld().getChunk(top.originX() >> 4, top.originZ() >> 4).getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0) + 1, top.originZ() + 0.5);
		});
		int renderDistance = context.computeOnClient(mc -> mc.options.renderDistance().get());
		context.runOnClient(mc -> mc.options.renderDistance().set(12));
		// A column of the band clear of islands, all the way up, to fly through.
		double[] clear = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);

			NetherGateways near = NetherGateways.of(UniverseDimension.universe(s.overworld()));

			for (int i = 0; i < 400; i++) {
				int x = i * 23, z = (i * 7) % 61;
				// Clear of the gateways too, which would take the player off to their stars.
				boolean[] gate = {false};
				near.near(x, z, NetherGateways.BIGGEST + 4, system -> gate[0] = true);
				boolean open = !gate[0];

				for (int y = NetherLayers.FLOOR_TOP; y < NetherLayers.ROOF_BOTTOM && open; y++) {
					for (int dx = -1; dx <= 1 && open; dx++) {
						for (int dz = -1; dz <= 1 && open; dz++) {
							open = nether.getBlockState(new BlockPos(x + dx, y, z + dz)).isAir();
						}
					}
				}

				if (open) {
					return new double[] {x + 0.5, z + 0.5};
				}
			}

			return new double[] {0.5, 0.5};
		});
		double islands = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			int solid = 0;

			for (int x = -32; x < 32; x++) {
				for (int z = -32; z < 32; z++) {
					for (int y = NetherLayers.FLOOR_TOP; y < NetherLayers.ROOF_BOTTOM; y += 2) {
						solid += nether.getBlockState(new BlockPos(x * 2, y, z * 2)).isAir() ? 0 : 1;
					}
				}
			}

			return solid / (64.0 * 64 * 80);
		});
		OuterCraft.LOGGER.info("The Nether's band: {} of it solid (islands); flying up through it at {} {}", islands, clear[0], clear[1]);
		check(islands > 0.002 && islands < 0.2, "the band should have islands, scattered: " + islands + " of it solid");
		double ticks = server.computeOnServer(s -> (double) s.getLevel(Level.NETHER).getGameTime());
		Vector3d floor = NetherLayers.toMap(NetherLayers.Layer.FLOOR, clear[0], NetherLayers.FLOOR_TOP - 4, clear[1], ticks, new Vector3d());
		netherLaunch(server, floor.x, floor.y, floor.z, 0, 0, 0, -70);
		context.waitFor(mc -> netherSectionsDrawn() > 50, 1200);
		context.waitTicks(40);
		int drawn = context.computeOnClient(mc -> netherSectionsDrawn());
		String described = context.computeOnClient(mc -> FoldedFaces.ACTIVE ? "the game's own renderer"
				: FoldedSodium.describe());
		context.takeScreenshot("phase7d-roof-from-the-floor");
		OuterCraft.LOGGER.info("The Nether's layers from the floor: {} sections of the other layers drawn; {}", drawn, described);
		String column = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			StringBuilder out = new StringBuilder("height " + nether.getHeight() + ":");
			Block last = null;

			for (int y = nether.getMinY(); y < nether.getMaxY(); y++) {
				Block block = nether.getBlockState(BlockPos.containing(floor.x, y, floor.z)).getBlock();

				if (block != last) {
					out.append(" ").append(y).append(" ").append(BuiltInRegistries.BLOCK.getKey(block).getPath());
					last = block;
				}
			}

			return out.toString();
		});
		OuterCraft.LOGGER.info("  the floor's column there: {}", column);
		check(drawn > 50, "from the Nether's floor the band and roof should be drawn: " + drawn + " sections");

		// A pig and a chest in the band just over the floor's top, seen from the floor.
		int thingY = NetherLayers.FLOOR_TOP + 6;
		command(server, "execute in minecraft:the_nether run summon minecraft:pig " + (clear[0] + 0.5) + " " + thingY + " " + (clear[1] + 3.5) + " {Tags:[\"outercraft_layer_test\"],NoAI:1b,NoGravity:1b}");
		command(server, "execute in minecraft:the_nether run setblock " + (int) Math.floor(clear[0] + 3) + " " + thingY + " " + (int) Math.floor(clear[1] + 3) + " minecraft:chest");
		context.waitFor(mc -> NetherLayerThings.entitiesDrawn > 0 && NetherLayerThings.blockEntitiesDrawn > 0, 200);
		String things = context.computeOnClient(mc -> NetherLayerThings.entitiesDrawn + " entities, "
				+ NetherLayerThings.blockEntitiesDrawn + " block entities");
		context.takeScreenshot("phase7d-band-things-from-the-floor");
		OuterCraft.LOGGER.info("  things in the band drawn from the floor: {}", things);
		command(server, "kill @e[tag=outercraft_layer_test]");
		command(server, "execute in minecraft:the_nether run setblock " + (int) Math.floor(clear[0] + 3) + " " + thingY + " " + (int) Math.floor(clear[1] + 3) + " minecraft:air");

		// Floating in the band, nearer the roof: it overhead, the floor below.
		netherLaunch(server, clear[0], NetherLayers.ROOF_BOTTOM - 40, clear[1], 0, 0, 0, -60);
		context.waitTicks(60);
		String fromBand = context.computeOnClient(mc -> netherSectionsDrawn() + " sections drawn, render distance "
				+ mc.options.renderDistance().get() + ", gravity " + mc.player.getGravity() + ", moving " + mc.player.getDeltaMovement());
		context.takeScreenshot("phase7d-roof-from-the-band");
		context.runOnClient(mc -> mc.player.setXRot(60));
		context.waitTicks(10);
		context.takeScreenshot("phase7d-floor-from-the-band");
		context.runOnClient(mc -> mc.player.setXRot(0));
		context.waitTicks(10);
		context.takeScreenshot("phase7d-the-band");
		OuterCraft.LOGGER.info("  in the band, 40 blocks under the roof: {}", fromBand);

		// Up out of the floor, through the band, into the roof.
		int before = context.computeOnClient(mc -> ClientNetherCrossing.crossings);
		// (The floor has slid on since: under the clear column now.)
		double ticksNow = server.computeOnServer(s -> (double) s.getLevel(Level.NETHER).getGameTime());
		Vector3d up = NetherLayers.toMap(NetherLayers.Layer.FLOOR, clear[0], NetherLayers.FLOOR_TOP - 4, clear[1], ticksNow, new Vector3d());
		netherLaunch(server, up.x, up.y, up.z, 0, 4, 0, -70);
		context.waitFor(mc -> NetherLayers.layerAt(mc.player.getZ()) == NetherLayers.Layer.BAND, 300);
		// The band's thick air slows one down: across it to near the roof, and on up into it.
		netherLaunch(server, clear[0], NetherLayers.ROOF_BOTTOM - 2, clear[1], 0, 1, 0, -70);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (NetherLayers.ROOF_BOTTOM - 2)) < 0.5, 100);
		context.runOnClient(mc -> mc.player.setDeltaMovement(0, 1, 0));
		// Keeping one's up (asked for on 2026-12-16): the view goes on unchanged into the roof, and its gravity swings one
		// upright as it fades in, done by the time one lands. (Recorded every tick, to compare with the way back.)
		double[] upTrip = netherSwing(context, NetherLayers.Layer.ROOF);
		String crossed = context.computeOnClient(mc -> ClientNetherCrossing.crossings - before + " crossings, the last " + ClientNetherCrossing.last);
		context.waitTicks(10);
		boolean serverInRoof = server.computeOnServer(s -> NetherLayers.layerAt(s.getPlayerList().getPlayers().get(0).getZ()) == NetherLayers.Layer.ROOF);
		OuterCraft.LOGGER.info("  flown up out of the floor: {}; the server has the player in the roof: {}", crossed, serverInRoof);
		check(crossed.endsWith("the last BAND to ROOF"), "flying up from the floor should go through the band into the roof: " + crossed);
		check(serverInRoof, "the server should have the player in the roof too");

		// The roof's gravity pulls toward it: once out of the band, one falls onto it.
		context.waitFor(mc -> mc.player.onGround(), 600);
		OuterCraft.LOGGER.info("  into the roof: the view turned {} degrees at the edge, at most {} a tick, {} in all; tilted on landing: {}",
				upTrip[2], upTrip[0], upTrip[1], upTrip[3] > 0);
		check(upTrip[2] < 1, "the view should not change crossing from the band into the roof: " + upTrip[2] + " degrees");
		check(upTrip[0] < 15.5, "the roof's gravity should swing one upright gently: " + upTrip[0] + " degrees in a tick");
		// (Looking steeply up at the roof, turning over is mostly a turn about the vertical, which goes into the yaw.)
		check(upTrip[1] > 20, "into the roof the view should turn over: " + upTrip[1] + " degrees");
		check(upTrip[3] == 0, "one should be upright on the roof's ground");
		double[] landed = context.computeOnClient(mc -> new double[] {mc.player.getY(), mc.player.getDeltaMovement().y});
		context.runOnClient(mc -> mc.player.setXRot(-70));
		context.waitTicks(20);
		context.takeScreenshot("phase7d-floor-from-the-roof");
		OuterCraft.LOGGER.info("  landed on the roof at its map's y {}", landed[0]);
		check(landed[0] < NetherLayers.FLOOR_TOP, "one should land on the roof's ground: y " + landed[0]);

		// And back down (up, in the roof's map) into the floor.
		double ticksBack = server.computeOnServer(s -> (double) s.getLevel(Level.NETHER).getGameTime());
		Vector3d roof = NetherLayers.toMap(NetherLayers.Layer.ROOF, clear[0], NetherLayers.ROOF_BOTTOM + 4, clear[1],
				ticksBack, new Vector3d());
		// Looking down 40 degrees, at a slant (2026-12-19: leaving the roof at an angle left one's up crooked).
		netherLaunch(server, roof.x, roof.y, roof.z, 0, 4, 0, 40);
		double[] leftRoof = netherSwing(context, NetherLayers.Layer.BAND);
		float ownUp = context.computeOnClient(mc -> PlayerOrientation.up(new Vector3f()).y);
		OuterCraft.LOGGER.info("  out of the roof into the band looking down 40 degrees: the view turned {} degrees at the edge; one's own up {} along the band's y", leftRoof[2], ownUp);
		check(leftRoof[2] < 1, "the view should not change crossing from the roof into the band: " + leftRoof[2] + " degrees");
		check(ownUp < -0.9995f, "out of the roof at a slant one should stay its way up in the band, straight: " + ownUp);
		// Floating the roof's way up, jump goes along one's own up: toward the floor.
		netherLaunch(server, clear[0], NetherLayers.FLOOR_TOP + 40, clear[1], 0, 0, 0, 0);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (NetherLayers.FLOOR_TOP + 40)) < 0.5, 100);
		double jumpFrom = context.computeOnClient(mc -> mc.player.getY());
		context.runOnClient(mc -> mc.options.keyJump.setDown(true));
		context.waitTicks(15);
		context.runOnClient(mc -> mc.options.keyJump.setDown(false));
		double jumped = context.computeOnClient(mc -> mc.player.getY()) - jumpFrom;
		OuterCraft.LOGGER.info("  the roof's way up in the band, jump moved {} blocks along the band's y", jumped);
		check(jumped < -0.5, "the roof's way up in the band, jump should go toward the floor: " + jumped);
		jumpUpsideDown(context, server, clear);
		// Looking as steeply up as on the way up (their own up, the roof's: toward the floor).
		netherLaunch(server, clear[0], NetherLayers.FLOOR_TOP + 2, clear[1], 0, -1, 0, -70);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (NetherLayers.FLOOR_TOP + 2)) < 0.5, 100);
		context.runOnClient(mc -> mc.player.setDeltaMovement(0, -1, 0));
		double[] downTrip = netherSwing(context, NetherLayers.Layer.FLOOR);
		OuterCraft.LOGGER.info("  into the floor the roof's way up: the view turned {} degrees at the edge, at most {} a tick, {} in all; tilted on landing: {}",
				downTrip[2], downTrip[0], downTrip[1], downTrip[3] > 0);
		check(downTrip[2] < 1, "the view should not change crossing from the band into the floor: " + downTrip[2] + " degrees");
		check(Math.abs(downTrip[1] - upTrip[1]) < 0.25 * upTrip[1] + 3 && downTrip[0] < 1.5 * upTrip[0] + 1 && upTrip[0] < 1.5 * downTrip[0] + 1,
				"floor to roof and roof to floor should feel the same: " + Arrays.toString(upTrip) + " and " + Arrays.toString(downTrip));
		check(downTrip[3] == 0, "one should be upright on the floor's ground");
		check(context.computeOnClient(mc -> ClientNetherCrossing.last).equals("BAND to FLOOR"), "flying out of the roof should come back down to the floor");

		// In the band the keys paddle slowly, and the air slows one to a stop.
		netherLaunch(server, clear[0], NetherLayers.ROOF_BOTTOM - 30, clear[1], 0, 0, 0, 0);
		context.waitFor(mc -> NetherLayers.layerAt(mc.player.getZ()) == NetherLayers.Layer.BAND
				&& Math.abs(mc.player.getY() - (NetherLayers.ROOF_BOTTOM - 30)) < 1, 100);
		context.waitTicks(20);
		context.runOnClient(mc -> mc.options.keyUp.setDown(true));
		context.waitTicks(40);
		double paddling = context.computeOnClient(mc -> mc.player.getDeltaMovement().horizontalDistance());
		context.runOnClient(mc -> mc.options.keyUp.setDown(false));
		context.waitTicks(100);
		double stopped = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		OuterCraft.LOGGER.info("  in the band: paddling {} blocks a tick, then {}", paddling, stopped);
		check(paddling > 0.1 && paddling < 0.45, "in the band the keys should paddle slowly: " + paddling);
		check(stopped < 0.01, "in the band the air should slow one to a stop: " + stopped);

		// Compasses across maps: a lodestone on Cradle's ground is pointed to from each layer of the Nether, round home's
		// gateway (as each layer is slid now); and a plain compass on Cradle's ground points to its north pole.
		String compasses = context.computeOnClient(mc -> {
			NetherGateways gates = NetherGateways.of(Universe.layout());
			Vector3d homeGate = gates.place(0, new Vector3d());
			FaceTransform cradleTop = Universe.layout().body(SystemGenerator.HOME).faceTransform(CubeFace.POS_Y);
			GlobalPos lodestone = GlobalPos.of(Level.OVERWORLD,
					new BlockPos(cradleTop.originX(), cradleTop.originY() + 70, cradleTop.originZ()));
			double t = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
			StringBuilder out = new StringBuilder();
			double worst = 0;

			for (NetherLayers.Layer layer : NetherLayers.Layer.values()) {
				double y = layer == NetherLayers.Layer.BAND ? homeGate.y : layer == NetherLayers.Layer.FLOOR ? 100 : 380;
				Vector3d holder = NetherLayers.toMap(layer, homeGate.x + 300, y, homeGate.z + 200, t, new Vector3d());
				Vector3d gate = NetherLayers.toMap(layer, homeGate.x, homeGate.y, homeGate.z, t, new Vector3d());
				BlockPos aim = CompassAim.toward(mc.level, new Vec3(holder.x, holder.y, holder.z), lodestone);

				if (aim == null) {
					return "no aim from the " + layer;
				}

				double off = Math.abs(Mth.wrapDegrees(Math.toDegrees(Math.atan2(aim.getZ() - holder.z, aim.getX() - holder.x)
						- Math.atan2(gate.z - holder.z, gate.x - holder.x))));
				worst = Math.max(worst, off);
				out.append(layer).append(' ').append(Math.round(off)).append(" degrees off; ");
			}

			Vec3 onCradle = new Vec3(cradleTop.originX() + 0.5, cradleTop.originY() + 70, cradleTop.originZ() + 0.5);
			BlockPos north = CompassAim.northPole(onCradle);
			Vector3d pole = cradleTop.directionToPlot(new Vector3d(Spin.AXIS), new Vector3d());
			double northOff = north == null ? 180 : Math.abs(Mth.wrapDegrees(Math.toDegrees(Math.atan2(north.getZ() - onCradle.z, north.getX() - onCradle.x) - Math.atan2(pole.z, pole.x))));
			return out.append("north on Cradle ").append(Math.round(northOff)).append(" degrees off").append(worst < 12 && northOff < 2 ? "" : " BAD").toString();
		});
		OuterCraft.LOGGER.info("  compasses: {}", compasses);
		check(!compasses.contains("BAD") && !compasses.startsWith("no aim"), "compasses should point across maps: " + compasses);

		// Home's gateway, floating in the band: drawn, with the islands kept clear round it.
		NetherGateways gateways = NetherGateways.of(Universe.layout());
		Vector3d gate = gateways.place(0, new Vector3d());
		double gateRadius = gateways.radius(0);
		netherLaunch(server, gate.x, gate.y, gate.z - 24, 0, 0, 0, 0);
		context.waitTicks(60);
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(0);
		});
		context.waitTicks(5);
		String seen = context.computeOnClient(mc -> GatewayRenderer.drawnLastFrame + " gateways drawn, the nearest system "
				+ GatewayRenderer.nearest + " at " + Math.round(GatewayRenderer.nearestDistance));
		// Their spheres and flares, and coronas, drawn over the finished picture (so that shader packs show them).
		int[] overPicture = context.computeOnClient(mc -> new int[] {GatewaysOverPicture.spheresLastFrame,
				GatewaysOverPicture.flaresLastFrame, GlowOverPicture.coronasLastFrame});
		OuterCraft.LOGGER.info("  over the picture: {} spheres, {} with flares, {} coronas", overPicture[0], overPicture[1], overPicture[2]);
		check(overPicture[0] >= 1 && overPicture[1] >= 1 && overPicture[2] >= 1, "the gateway's sphere, flares and corona should be drawn over the picture: "
				+ Arrays.toString(overPicture));
		context.takeScreenshot("phase7d-home-gateway");
		// Off to one side of the view, its corona still lines up with it.
		context.runOnClient(mc -> mc.player.setXRot(32));
		context.waitTicks(3);
		context.takeScreenshot("phase7d-gateway-off-to-one-side");
		context.runOnClient(mc -> mc.player.setXRot(0));
		int inClearing = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			int blocks = 0;
			int r = (int) (gateRadius + NetherGateways.CLEARING - 2);

			for (int x = -r; x <= r; x++) {
				for (int y = -r; y <= r; y++) {
					for (int z = -r; z <= r; z++) {
						if (x * x + y * y + z * z <= r * r && !nether.getBlockState(BlockPos.containing(gate.x + x, gate.y + y, gate.z + z)).isAir()) {
							blocks++;
						}
					}
				}
			}

			return blocks;
		});
		OuterCraft.LOGGER.info("  home's gateway at {} {} {} (radius {}): {}; {} blocks in its clearing", Math.round(gate.x), Math.round(gate.y), Math.round(gate.z), gateRadius, seen, inClearing);
		check(seen.contains("nearest system 0 at 24") || seen.contains("nearest system 0 at 23") || seen.contains("nearest system 0 at 25"), "home's gateway should be drawn, the nearest: " + seen);
		check(inClearing == 0, "islands should keep clear round a gateway: " + inClearing + " blocks");

		// Close below it, looking up: its flares about its edge, soft, with no dark wedges cut in its corona.
		netherLaunch(server, gate.x + 2, gate.y - 3 * gateRadius, gate.z - 1, 0, 0, 0, 0);
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(-75);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase7d-gateway-from-below");
		context.runOnClient(mc -> mc.player.setXRot(0));

		// An item drifting down out of the band is handed to the floor.
		int handed = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			ItemEntity item = new ItemEntity(nether, clear[0], NetherLayers.FLOOR_TOP + 3, clear[1],
					new ItemStack(Items.GOLD_INGOT));
			item.setDeltaMovement(0, -0.5, 0);
			item.addTag("outercraft_nether_test");
			nether.addFreshEntity(item);
			return 0;
		});
		context.waitTicks(40);
		String item = server.computeOnServer(s -> {
			for (Entity e : s.getLevel(Level.NETHER).getAllEntities()) {
				if (e.entityTags().contains("outercraft_nether_test")) {
					String where = NetherLayers.layerAt(e.getZ()) + " at y " + Math.round(e.getY());
					e.discard();
					return where;
				}
			}

			return "gone";
		});
		OuterCraft.LOGGER.info("  an item let go in the band, drifting down: {}", item + handed);
		check(item.startsWith("FLOOR"), "an item drifting down out of the band should be handed to the floor: " + item);

		// Into home's gateway: out standing on an outcrop of Lantern's lava sea (Fire Resistance, as the star burns).
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).addEffect(new MobEffectInstance(
				MobEffects.FIRE_RESISTANCE, 20 * 120, 0, false, false)));
		netherLaunch(server, gate.x, gate.y - gateRadius - 3, gate.z, 0, 0.3, 0, 0);
		context.waitTicks(60);
		String onStar = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
			BlockPos under = player.blockPosition().below();
			return player.level().dimension().identifier().getPath() + " " + (frame == null ? "nowhere" : frame.body().name() + " " + frame.friendlyName()) + ", standing " + player.onGround() + " on "
					+ BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(under).getBlock()).getPath() + " at y " + player.getBlockY();
		});
		context.runOnClient(mc -> mc.player.setXRot(20));
		context.waitTicks(20);
		context.takeScreenshot("phase7d-on-the-star");
		OuterCraft.LOGGER.info("  into home's gateway: {}", onStar);
		check(onStar.startsWith("overworld Lantern") && onStar.contains("standing true") && !onStar.contains(" on lava") && !onStar.contains(" on air"),
				"home's gateway should put the player standing on an outcrop of Lantern: " + onStar);
		double[] stoodAt = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return new double[] {player.getX(), player.getY(), player.getZ()};
		});

		// On it, its glare: little else can be made out.
		float glare = context.computeOnClient(mc -> StarGlare.lastShown);
		OuterCraft.LOGGER.info("  Lantern's glare on its ground: {}", glare);
		check(glare > 0.5f, "on a star its glare should cover most of the view: " + glare);
		// Under the glare: its far ground is its lava sea and outcrops (not plain gray), and its edge runs on round onto the next face.
		context.runOnClient(mc -> {
			StarGlare.hiddenForTests = true;
			mc.player.setYRot(-90);
			mc.player.setXRot(4);
		});
		context.waitTicks(10);
		context.takeScreenshot("phase7d-star-far-ground");
		BodySpec lantern = Universe.layout().star();
		FaceTransform lanternTop = lantern.faceTransform(CubeFace.POS_Y);
		// (Held there, a spectator.)
		GameType wasMode = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).gameMode());
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setGameMode(GameType.SPECTATOR);
			player.teleportTo(player.level(), lanternTop.originX() + lantern.halfWidth() - 12.5, StarGround.SEA + 9, lanternTop.originZ() + 0.5, Set.of(), -90, 35, true);
		});
		context.waitTicks(100);
		context.runOnClient(mc -> {
			mc.player.setDeltaMovement(Vec3.ZERO);
			mc.player.setYRot(-90);
			mc.player.setXRot(35);
		});
		context.waitTicks(5);
		String atEdge = context.computeOnClient(mc -> {
			Frame frame = ClientSystem.current().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			return mc.level.dimension().identifier().getPath() + " " + (frame == null ? "nowhere" : frame.body().name() + " " + frame.friendlyName()) + " at "
					+ Math.round(mc.player.getX() - lanternTop.originX()) + " " + Math.round(mc.player.getY()) + " " + Math.round(mc.player.getZ() - lanternTop.originZ());
		});
		OuterCraft.LOGGER.info("  at Lantern's edge: {}", atEdge);
		context.takeScreenshot("phase7d-star-edge");
		// Things burning to death in the star's heat leave the level, and drop things into it, as its entities are gone
		// through (this crashed the game once).
		int burning = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			ServerLevel level = (ServerLevel) player.level();
			int spawned = 0;

			for (int i = 0; i < 12; i++) {
				Chicken chicken = EntityTypes.CHICKEN.create(level, EntitySpawnReason.COMMAND);

				if (chicken != null) {
					chicken.setPos(player.getX() - 3 - i % 4, player.getY() - 2, player.getZ() - 2 + i / 4 * 2);
					chicken.setHealth(1);
					chicken.addTag("outercraft_burning_test");
					level.addFreshEntity(chicken);
					spawned++;
				}
			}

			return spawned;
		});
		context.waitTicks(80);
		int stillBurning = server.computeOnServer(s -> {
			int left = 0;

			for (Entity e : s.getPlayerList().getPlayers().get(0).level().getAllEntities()) {
				if (e.entityTags().contains("outercraft_burning_test")) {
					left++;
					e.discard();
				}
			}

			return left;
		});
		OuterCraft.LOGGER.info("  {} chickens on Lantern's edge, {} left after its heat", burning, stillBurning);
		check(burning > 0 && stillBurning < burning, "the star's heat should burn things up without trouble: " + stillBurning + " of " + burning + " left");
		// From its space: its surface, its corona and its flares.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			Vector3d above = lantern.spaceTransform().bodyToPlot(new Vector3d(0, 6 * lantern.halfWidth(), 0), new Vector3d());
			player.teleportTo(player.level(), above.x, above.y, above.z, Set.of(), 0, 90, true);
			player.setDeltaMovement(Vec3.ZERO);
		});
		context.waitTicks(30);
		context.runOnClient(mc -> mc.player.setXRot(90));
		context.waitTicks(5);
		context.takeScreenshot("phase7d-star-from-space");
		context.runOnClient(mc -> StarGlare.hiddenForTests = false);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setGameMode(wasMode);
			player.teleportTo(player.level(), stoodAt[0], stoodAt[1], stoodAt[2], Set.of(), 0, 0, true);
		});
		context.waitTicks(40);

		// Down through the lava: out of the gateway's underside.
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(player.level(), player.getX() + 0.0, StarGround.SEA - StarGround.DIVE - 0.5, player.getZ(),
					Set.of(), 0, 0, true);
		});
		context.waitTicks(30);
		String dove = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.level().dimension().identifier().getPath() + " " + Math.round(player.position().distanceTo(new Vec3(gate.x, gate.y, gate.z)))
					+ " from home's gateway";
		});
		OuterCraft.LOGGER.info("  down through Lantern's sea: {}", dove);
		check(dove.startsWith("the_nether") && Integer.parseInt(dove.split(" ")[1]) < gateRadius + 12, "diving through a star should come out of its gateway: " + dove);

		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.teleportTo(s.overworld(), home.x, home.y, home.z, Set.of(), 0, 0, true);
		});
		context.runOnClient(mc -> mc.options.renderDistance().set(renderDistance));
		context.waitTicks(40);

		// No Nether portals: a frame of obsidian, set alight, stays a frame with fire in it.
		String lit = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			BlockPos base = BlockPos.containing(home.x + 3, home.y + 1, home.z + 3);

			for (int x = 0; x < 4; x++) {
				for (int y = 0; y < 5; y++) {
					boolean frame = x == 0 || x == 3 || y == 0 || y == 4;
					level.setBlockAndUpdate(base.offset(x, y, 0), frame ? Blocks.OBSIDIAN.defaultBlockState()
							: Blocks.AIR.defaultBlockState());
				}
			}

			level.setBlockAndUpdate(base.offset(1, 1, 0), Blocks.FIRE.defaultBlockState());
			String inside = BuiltInRegistries.BLOCK.getKey(level.getBlockState(base.offset(1, 2, 0)).getBlock()).getPath();

			for (int x = 0; x < 4; x++) {
				for (int y = 0; y < 5; y++) {
					level.setBlockAndUpdate(base.offset(x, y, 0), Blocks.AIR.defaultBlockState());
				}
			}

			return inside;
		});
		context.waitTicks(5);
		String told = overlayMessage(context);
		OuterCraft.LOGGER.info("  an obsidian frame set alight holds: {}, and the player is told: {}", lit, told);
		check(!lit.equals("nether_portal"), "an obsidian frame should not light into a Nether portal");
		check(told.contains("stays dark"), "whoever lights a frame should be told that it stays dark: " + told);

		checkBlackHole(context, server);
	}

	/**
	 * Phase 7e: the black hole at the galaxy's center, in the band past the farthest gateway toward the center. Drawn
	 * from far off and near, with the islands kept clear round it; it pulls a player in, and past its horizon they die.
	 */
	static void checkBlackHole(ClientGameTestContext context, TestServerContext server) {
		NetherGateways gateways = NetherGateways.of(Universe.layout());
		Vector3dc hole = gateways.blackHole();
		Vector3d home = gateways.place(0, new Vector3d());
		Vector3d back = new Vector3d(home.x - hole.x(), 0, home.z - hole.z()).normalize();
		float yaw = (float) Math.toDegrees(Math.atan2(back.x, -back.z));
		OuterCraft.LOGGER.info("  the black hole at {} {} {}, {} blocks from home's gateway", Math.round(hole.x()), Math.round(hole.y()), Math.round(hole.z()),
				Math.round(Math.hypot(hole.x() - home.x, hole.z() - home.z)));

		List<String> seen = new ArrayList<>();

		for (double off : new double[] {900, 120, 60}) {
			// Held still there in creative, to look.
			command(server, "gamemode creative @p");
			netherLaunch(server, hole.x() + back.x * off, hole.y() + 4, hole.z() + back.z * off, 0, 0, 0, 0);

			// Held there: near it its pull (real gravity, 2026-12-16) would soon have one in, flying or not.
			for (int held = 0; held < (off > 500 ? 80 : 40); held += 4) {
				context.waitTicks(4);
				netherLaunch(server, hole.x() + back.x * off, hole.y() + 4, hole.z() + back.z * off, 0, 0, 0, 0);
			}

			context.waitTicks(2);
			context.runOnClient(mc -> {
				mc.player.getAbilities().flying = true;
				mc.player.setDeltaMovement(0, 0, 0);
				mc.player.setYRot(yaw);
				mc.player.setXRot(off < 100 ? 6 : 1);
			});
			context.waitTicks(5);
			seen.add(context.computeOnClient(mc -> Math.round(off) + " off: drawn " + BlackHoleRenderer.drawnLastFrame + " at "
					+ Math.round(BlackHoleRenderer.distance)));
			context.takeScreenshot("phase7e-black-hole-" + Math.round(off));
		}

		int inClearing = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			int blocks = 0, r = 60;

			for (int x = -r; x <= r; x += 2) {
				for (int y = -r; y <= r; y += 2) {
					for (int z = -r; z <= r; z += 2) {
						if (x * x + y * y + z * z <= r * r && !nether.getBlockState(BlockPos.containing(hole.x() + x, hole.y() + y, hole.z() + z)).isAir()) {
							blocks++;
						}
					}
				}
			}

			return blocks;
		});

		// A block put in the band near it, however lone, is torn up into it too (2026-12-19), the player held nearby.
		BlockPos lone = BlockPos.containing(hole.x() + back.x * 90, hole.y() + 3, hole.z() + back.z * 90);
		server.runOnServer(s -> s.getLevel(Level.NETHER).setBlockAndUpdate(lone, Blocks.COBBLESTONE.defaultBlockState()));
		String loneGone = "still there";

		for (int held = 0; held < 200; held += 4) {
			netherLaunch(server, hole.x() + back.x * 120, hole.y() + 4, hole.z() + back.z * 120, 0, 0, 0, 0);
			context.waitTicks(4);

			if (server.computeOnServer(s -> s.getLevel(Level.NETHER).getBlockState(lone).isAir())) {
				loneGone = "torn up after " + (held + 4) + " ticks";
				break;
			}
		}

		OuterCraft.LOGGER.info("  a block put in the band 90 blocks from the black hole: {}", loneGone);
		check(loneGone.startsWith("torn"), "a block put in the band near the black hole should be torn up into it: " + loneGone);

		// Far off, 450 blocks: a slow drift toward it.
		command(server, "gamemode survival @p");
		netherLaunch(server, hole.x() + back.x * 450, hole.y(), hole.z() + back.z * 450, 0, 0, 0, 0);
		context.waitTicks(20);
		double farFrom = server.computeOnServer(s -> hole.distance(s.getPlayerList().getPlayers().get(0).position().x, s.getPlayerList().getPlayers().get(0).position().y + 0.9,
				s.getPlayerList().getPlayers().get(0).position().z));
		context.waitTicks(100);
		double farTo = server.computeOnServer(s -> hole.distance(s.getPlayerList().getPlayers().get(0).position().x, s.getPlayerList().getPlayers().get(0).position().y + 0.9,
				s.getPlayerList().getPlayers().get(0).position().z));

		// On the floor's ground under it: its jet burns a channel down through the ground, and blocks are torn up into it.
		command(server, "gamemode creative @p");
		double nowTicks = server.computeOnServer(s -> (double) s.getLevel(Level.NETHER).getGameTime());
		Vector3d under = NetherLayers.toMap(NetherLayers.Layer.FLOOR, hole.x(), hole.y(), hole.z(), nowTicks, new Vector3d());
		netherLaunch(server, under.x + 70, 168, under.z, 0, 0, 0, 0);
		context.waitTicks(5);
		context.runOnClient(mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.setDeltaMovement(0, 0, 0);
			mc.player.setYRot(90);
			mc.player.setXRot(-25);
		});
		context.waitTicks(240);
		context.runOnClient(mc -> mc.player.setDeltaMovement(0, 0, 0));
		context.takeScreenshot("phase7e-black-hole-from-the-floor");
		context.runOnClient(mc -> mc.player.setXRot(35));
		context.waitTicks(5);
		context.takeScreenshot("phase7e-black-hole-jet-burning-the-floor");
		String ground = server.computeOnServer(s -> {
			ServerLevel nether = s.getLevel(Level.NETHER);
			double t0 = nether.getGameTime();
			Vector3d down = new Vector3d(BlackHole.JET_AXIS).negate();
			Vector3d at = new Vector3d(), map = new Vector3d();
			int onJet = 0, beside = 0, torn = 0;

			for (double t = 60; t < 230; t += 1) {
				at.set(down).mul(t).add(hole);
				NetherLayers.toMap(NetherLayers.Layer.FLOOR, at.x, at.y, at.z, t0, map);

				if (map.y < 6 || map.y >= NetherLayers.FLOOR_TOP) {
					continue;
				}

				BlockState on = nether.getBlockState(BlockPos.containing(map.x, map.y, map.z));
				BlockState off = nether.getBlockState(BlockPos.containing(map.x, map.y, map.z + 12));
				onJet += !on.isAir() && on.getFluidState().isEmpty() ? 1 : 0;
				beside += !off.isAir() && off.getFluidState().isEmpty() ? 1 : 0;
			}

			for (Entity e : nether.getAllEntities()) {
				if (e instanceof FallingBlockEntity) {
					torn++;
				}
			}

			return onJet + " solid on the jet, " + beside + " beside it, " + torn + " torn blocks flying";
		});

		// Let go 100 blocks off, in survival: pulled in, ever faster (real gravity, 2026-12-16), and killed at the horizon,
		// whatever one wears.
		command(server, "gamemode survival @p");
		netherLaunch(server, hole.x() + back.x * 100, hole.y(), hole.z() + back.z * 100, 0, 0, 0, 0);
		context.waitTicks(5);
		double[] fall = {Double.NaN, Double.NaN, -1};

		for (int t = 0; t < 600; t += 5) {
			context.waitTicks(5);
			double[] now = server.computeOnServer(s -> {
				ServerPlayer player = s.getPlayerList().getPlayers().get(0);
				return new double[] {hole.distance(player.getX(), player.getY() + player.getBbHeight() / 2, player.getZ()), player.isDeadOrDying() ? 1 : 0};
			});

			if (t == 20) {
				fall[0] = now[0];
			}

			if (now[1] > 0) {
				fall[2] = t;

				if (Double.isNaN(fall[0])) {
					fall[0] = 0;
				}

				break;
			}

			fall[1] = now[0];
		}

		String killedBy = server.computeOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			return player.getLastDamageSource() == null ? "nothing" : player.getLastDamageSource().getMsgId();
		});
		OuterCraft.LOGGER.info("  black hole: {}; {} blocks in its clearing; 450 off, drifted from {} to {} in 5 seconds; under it, {}; let go 100 off, {} off after a second, {} just before; dead after {} ticks, by {}",
				seen, inClearing, farFrom, farTo, ground, fall[0], fall[1], fall[2], killedBy);
		check(farTo < farFrom - 0.2, "the black hole should pull from far off, slowly: " + farFrom + " to " + farTo + " in 5 seconds");
		int[] numbers = Arrays.stream(ground.replaceAll("[^0-9 ]", " ").trim().split(" +")).mapToInt(Integer::parseInt).toArray();
		check(numbers[0] <= 2 && numbers[1] > 10, "the black hole's jet should burn through the floor's ground: " + ground);
		check(numbers[2] > 0, "the black hole should tear blocks up off the floor and roof: " + ground);
		check(seen.stream().allMatch(line -> line.contains("drawn true")), "the black hole should be drawn from far off and near: " + seen);
		check(inClearing == 0, "islands should keep clear round the black hole: " + inClearing + " blocks");
		check(fall[0] < 97, "the black hole should pull a player in: " + fall[0] + " after a second");
		check(fall[2] > 0 && killedBy.equals("outercraft.black_hole"), "the black hole should kill a player at its horizon: dead after " + fall[2] + " ticks, by " + killedBy);

		context.runOnClient(mc -> mc.player.respawn());
		context.waitTicks(40);
		command(server, "gamemode creative @p");
	}

	/**
	 * Floating the roof's way up in the band, between a block's top "overhead" and a block's underside at one's feet: held against the
	 * one, jump neither throws one back off it nor turns the view (it did, a bit further upright with every jump, found by the
	 * user on 2026-12-25); off the other, it is a push as hard as a jump.
	 */
	private static void jumpUpsideDown(ClientGameTestContext context, TestServerContext server, double[] clear) {
		int below = NetherLayers.FLOOR_TOP + 30, above = below + 9, x = (int) Math.floor(clear[0]), z = (int) Math.floor(clear[1]);
		String at = "execute in minecraft:the_nether run fill " + (x - 2) + " %1$d " + (z - 2) + " " + (x + 2) + " %1$d " + (z + 2) + " minecraft:%2$s";
		command(server, String.format(at, below, "stone"));
		command(server, String.format(at, above, "stone"));
		netherLaunch(server, clear[0], below + 4, clear[1], 0, 0, 0, 0);
		context.waitFor(mc -> Math.abs(mc.player.getY() - (below + 4)) < 0.5, 100);
		context.runOnClient(mc -> mc.options.keyJump.setDown(true));
		double top = below + 1, turned = 0, back = 0;
		int touched = 0;

		for (int tick = 0; tick < 120; tick++) {
			context.waitTicks(1);
			double[] now = context.computeOnClient(mc -> new double[] {mc.player.getY(), PlayerOrientation.up(new Vector3f()).y});
			turned = Math.max(turned, Math.toDegrees(Math.acos(Math.clamp(-now[1], -1, 1))));
			touched += now[0] < top + 0.01 ? 1 : 0;
			back = touched > 0 ? Math.max(back, now[0] - top) : 0;
		}

		context.runOnClient(mc -> mc.options.keyJump.setDown(false));
		OuterCraft.LOGGER.info("  the roof's way up under a block's top, jump held: against it for {} ticks, thrown back {} blocks at most; the view turned {} degrees", touched, back, turned);
		check(touched > 60 && back < 0.1, "jump held should keep one up against the block overhead: against it for " + touched + " ticks, " + back + " blocks off it");
		check(turned < 0.5, "a block's top should not turn upright one who floats head down: " + turned + " degrees");

		context.runOnClient(mc -> mc.options.keyShift.setDown(true));
		context.waitFor(mc -> mc.player.getBoundingBox().maxY > above - 0.01, 200);
		context.waitTicks(5);
		context.runOnClient(mc -> mc.options.keyShift.setDown(false));
		context.waitTicks(10);
		double from = context.computeOnClient(mc -> mc.player.getY());
		context.runOnClient(mc -> mc.options.keyJump.setDown(true));
		context.waitTicks(10);
		double[] off = context.computeOnClient(mc -> new double[] {from - mc.player.getY(), PlayerOrientation.up(new Vector3f()).y});
		context.runOnClient(mc -> mc.options.keyJump.setDown(false));
		OuterCraft.LOGGER.info("  its feet on a block's underside, a jump takes one {} blocks off it in 10 ticks", off[0]);
		// (Paddling alone comes to about one.)
		check(off[0] > 2.5 && off[1] < -0.9995, "with one's feet on a block's underside, jump should push one off it: " + off[0] + " blocks, up " + off[1]);

		// Flying so: one's head against a block is no landing, one's feet are.
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		context.waitFor(mc -> mc.player.getAbilities().flying, 100);
		context.runOnClient(mc -> mc.options.keyJump.setDown(true));
		context.waitFor(mc -> mc.player.getY() < top + 0.01, 200);
		context.waitTicks(20);
		boolean flies = context.computeOnClient(mc -> mc.player.getAbilities().flying);
		context.runOnClient(mc -> {
			mc.options.keyJump.setDown(false);
			mc.options.keyShift.setDown(true);
		});
		context.waitFor(mc -> mc.player.getBoundingBox().maxY > above - 0.01, 200);
		context.waitTicks(5);
		boolean landed = context.computeOnClient(mc -> !mc.player.getAbilities().flying);
		context.runOnClient(mc -> mc.options.keyShift.setDown(false));
		OuterCraft.LOGGER.info("  flying the roof's way up: still flying with its head against a block {}, landed with its feet on one {}", flies, landed);
		check(flies && landed, "flying head down, a block overhead should not end one's flight (" + flies + "), and one underfoot should (" + landed + ")");
		command(server, String.format(at, below, "air"));
		command(server, String.format(at, above, "air"));
	}

	/**
	 * The client player's view's up in the Nether, in the space the layers slide through (the roof's map is upside
	 * down in it), so it can be compared across layers.
	 */
	static double[] netherUp(Minecraft mc) {
		Quaternionf view = Orientation.cameraRotation(mc.player.getYRot(), mc.player.getXRot(), new Quaternionf())
				.premul(PlayerOrientation.tilt(new Quaternionf()));
		Vector3f up = Orientation.upOf(view, new Vector3f());
		boolean roof = NetherLayers.layerAt(mc.player.getZ()) == NetherLayers.Layer.ROOF;
		return new double[] {up.x, roof ? -up.y : up.y, roof ? -up.z : up.z};
	}

	/**
	 * Follows the client player's view every tick until they are in {@code into} (and, unless that is the band, on
	 * its ground for 10 ticks): the most it turned in a tick (degrees), how far in all, how far on the tick of the
	 * crossing, and whether it is tilted at the end (1) or not (0).
	 */
	static double[] netherSwing(ClientGameTestContext context, NetherLayers.Layer into) {
		double most = 0, total = 0, atEdge = 0;
		double[] last = context.computeOnClient(NetherChecks::netherUp);
		NetherLayers.Layer was = context.computeOnClient(mc -> NetherLayers.layerAt(mc.player.getZ()));
		int grounded = 0;

		for (int tick = 0; tick < 600; tick++) {
			context.waitTicks(1);
			double[] up = context.computeOnClient(NetherChecks::netherUp);
			NetherLayers.Layer layer = context.computeOnClient(mc -> NetherLayers.layerAt(mc.player.getZ()));
			double step = Math.toDegrees(Math.acos(Math.clamp(up[0] * last[0] + up[1] * last[1] + up[2] * last[2], -1, 1)));
			most = Math.max(most, step);
			total += step;

			if (layer != was) {
				atEdge = step;
			}

			last = up;
			was = layer;

			if (layer == into) {
				if (into == NetherLayers.Layer.BAND) {
					break;
				}

				grounded = context.computeOnClient(mc -> mc.player.onGround()) ? grounded + 1 : 0;

				if (grounded >= 10) {
					break;
				}
			}
		}

		return new double[] {most, total, atEdge, context.computeOnClient(mc -> PlayerOrientation.isTilted()) ? 1 : 0};
	}

	/** Puts the player in the Nether at a place in its map, moving so, looking at a pitch. */
	static void netherLaunch(TestServerContext server, double x, double y, double z, double vx, double vy, double vz, float pitch) {
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.teleportTo(s.getLevel(Level.NETHER), x, y, z, Set.of(), 0, pitch, true);
			player.setDeltaMovement(vx, vy, vz);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
	}
}
