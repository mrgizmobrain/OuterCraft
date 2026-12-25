package dev.outercraft.test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;

import com.mojang.authlib.GameProfile;
import org.joml.Matrix3d;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.pack.RocketPackControl;
import dev.outercraft.client.sound.EngineSound;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.item.FuelTank;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.item.RocketPackItem;
import dev.outercraft.item.ThrusterItem;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.pack.Engines;
import dev.outercraft.pack.RocketPack;
import dev.outercraft.physics.Orientation;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.worldgen.AsteroidField;

import static dev.outercraft.test.OuterCraftClientGameTest.*;
import static dev.outercraft.test.SpaceChecks.*;

/**
 * The rocket pack: flying with it, clinging to rock, lift and fuel. Sections of {@link OuterCraftClientGameTest}.
 */
final class PackChecks {
	private PackChecks() {
	}

	/** The pack's noise as it fired, silence once it has stopped, and the hum of open space; then someone else's pack, heard and seen firing. */
	private static void checkEnginesHeard(ClientGameTestContext context, TestServerContext server, SoundsHeard sounds, int loopsFiring) {
		context.waitTicks(40);
		int loopsAfter = context.computeOnClient(mc -> EngineSound.going());
		float hum = sounds.loudness("outercraft:ambient.space.loop");
		OuterCraft.LOGGER.info("Sounds in a cluster: {} loops while firing, {} after; the hum at {} of its loudness; all started: {}", loopsFiring, loopsAfter, hum, sounds);
		check(loopsFiring == 2 && loopsAfter == 0, "the pack's rush and rumble should go on while it fires, and stop: " + loopsFiring + ", then " + loopsAfter);
		check(sounds.heard("outercraft:item.rocket_pack.rush") && sounds.heard("outercraft:item.rocket_pack.rumble") && sounds.heard("outercraft:item.engine.lights"),
				"a pack should be heard lighting and firing: " + sounds);
		check(hum > 0.5f, "open space should hum: " + hum + " of " + sounds);
		sounds.close();

		// Another player, as the server would tell of them, a few blocks ahead and seen from behind.
		int other = context.computeOnClient(mc -> {
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "Other"));
			// The server gives ids counting up from 1: none is near this one.
			player.setId(1 << 30);
			Vec3 at = mc.player.position().add(mc.player.getLookAngle().scale(4));
			player.setPos(at);
			player.setYRot(mc.player.getYRot());
			player.yBodyRot = player.yBodyRotO = player.yHeadRot = player.yHeadRotO = player.yRotO = mc.player.getYRot();
			player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(OuterCraftItems.ROCKET_PACK));
			mc.level.addEntity(player);
			player.setAttached(firing(), Engines.PACK | Engines.UP | Engines.FORWARD);
			mc.gui.hud.getChat().clearMessages(false);
			return player.getId();
		});
		context.waitTicks(15);
		context.takeScreenshot("rocket-pack-worn-by-another");
		int theirs = context.computeOnClient(mc -> EngineSound.going());
		context.runOnClient(mc -> ((Player) mc.level.getEntity(other)).setAttached(firing(), null));
		context.waitTicks(40);
		int theirsAfter = context.computeOnClient(mc -> EngineSound.going());
		context.runOnClient(mc -> mc.level.removeEntity(other, Entity.RemovalReason.DISCARDED));
		check(theirs == 2 && theirsAfter == 0, "another player's pack should be heard as long as it fires: " + theirs + " loops, then " + theirsAfter);
	}

	/** What tells of a player's engines. */
	@SuppressWarnings("unchecked")
	private static AttachmentType<Integer> firing() {
		try {
			Field field = Engines.class.getDeclaredField("FIRING");
			field.setAccessible(true);
			return (AttachmentType<Integer>) field.get(null);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	/**
	 * The rocket pack, weightless in a cluster: a second of forward thrust gives the speed it should and
	 * the server burns that much fuel; the brake stops it; the mouse turns the view on over the top, and
	 * the server sees the same look; the roll key rolls it; upside down the crosshair still finds the
	 * rock in front, and breaking it works; drifting out, the view stays free with no jump.
	 */
	static void checkRocketPack(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		// Crafting: two tier III thrusters, four flight-3 rockets, two levers and a leather chestplate make a full pack (tier II thrusters
		// make nothing); gunpowder refuels it as it does a thruster.
		int[] made = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			ItemStack none = ItemStack.EMPTY;
			IntFunction<Map<Character, ItemStack>> keys = tier -> Map.of(
					'L', new ItemStack(Items.LEVER), 'R', rocket(3),
					'C', new ItemStack(Items.LEATHER_CHESTPLATE), 'T', ThrusterItem.full(tier));
			ItemStack pack = craft(s, level, "LRL" + "RCR" + "TRT", keys.apply(3));
			boolean weakerMakesNothing = craft(s, level, "LRL" + "RCR" + "TRT", keys.apply(2)).isEmpty();
			ItemStack gunpowder = new ItemStack(Items.GUNPOWDER);
			var refuel = CraftingInput.of(2, 2, List.of(new ItemStack(OuterCraftItems.ROCKET_PACK),
					gunpowder, gunpowder.copy(), none));
			ItemStack refueled = s.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, refuel, level)
					.map(recipe -> recipe.value().assemble(refuel)).orElse(none);
			return new int[] {pack.is(OuterCraftItems.ROCKET_PACK) ? 1 : 0, FuelTank.fuel(pack), FuelTank.fuel(refueled),
					weakerMakesNothing ? 1 : 0};
		});
		OuterCraft.LOGGER.info("Crafted a rocket pack: {} with {} ticks of fuel; an empty one with 2 gunpowder has {}; tier II thrusters make nothing: {}", made[0] == 1, made[1],
				made[2], made[3] == 1);
		check(made[0] == 1 && made[1] == RocketPackItem.CAPACITY && made[2] == 2 * FuelTank.PER_GUNPOWDER && made[3] == 1,
				"rocket pack crafting is wrong: " + Arrays.toString(made));

		OrbitingPlot plot = universe.plots().get(2);
		Frame inside = Frame.of(universe.star(), plot);
		command(server, "gamemode survival @p");
		command(server, "effect give @p water_breathing 600 0 true");
		command(server, "effect give @p resistance 600 4 true");
		command(server, "item replace entity @p armor.chest with outercraft:rocket_pack[outercraft:fuel=1200]");
		SoundsHeard sounds = new SoundsHeard(context);
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		context.waitTicks(10);
		boolean free = context.computeOnClient(mc -> PlayerOrientation.isFree() && isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), inside));
		check(free, "the view should be free in a cluster");

		// A second of forward thrust: 20 ticks of THRUST, burning a tick of fuel each.
		int fuelBefore = packFuel(server);
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(20);
		int loops = context.computeOnClient(mc -> EngineSound.going());
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(3);
		double[] moving = context.computeOnClient(mc -> {
			Vec3 v = mc.player.getDeltaMovement();
			return new double[] {v.length(), v.normalize().dot(mc.player.getLookAngle())};
		});
		int burned = fuelBefore - packFuel(server);
		OuterCraft.LOGGER.info("A second of the rocket pack: {} blocks a tick along the look ({}), {} ticks of fuel burned", moving[0], moving[1], burned);
		check(Math.abs(moving[0] - 20 * RocketPack.THRUST) < 3 * RocketPack.THRUST && moving[1] > 0.99,
				"a second of thrust should give about 0.4 blocks a tick forward: " + moving[0]);
		check(burned >= 17 && burned <= 24, "the server should burn about a tick of fuel per tick of thrust: " + burned);

		// The brake stops it.
		context.getInput().holdKey(RocketPackControl.BRAKE);
		context.waitTicks(15);
		context.getInput().releaseKey(RocketPackControl.BRAKE);
		double stopped = context.computeOnClient(mc -> mc.player.getDeltaMovement().length());
		check(stopped < 1e-3, "the brake should bring the player to rest: " + stopped);
		checkEnginesHeard(context, server, sounds, loops);

		// Looking up 120 degrees in one go carries on over the top: looking up and back, upside down by half.
		float[][] before = context.computeOnClient(PackChecks::clientView);
		context.runOnClient(mc -> mc.player.turn(0, -800));
		context.waitTicks(5);
		float[][] over = context.computeOnClient(PackChecks::clientView);
		double turned = Math.toDegrees(Math.acos(Math.clamp(dot(before[0], over[0]), -1, 1)));
		double[] serverLook = server.computeOnServer(s -> {
			Vec3 look = s.getPlayerList().getPlayers().get(0).getLookAngle();
			return new double[] {look.x, look.y, look.z};
		});
		double agree = serverLook[0] * over[0][0] + serverLook[1] * over[0][1] + serverLook[2] * over[0][2];
		OuterCraft.LOGGER.info("Looked up 120 degrees: turned {}, now looking {} {} {} with up {} {} {}; the server's look agrees by {}", turned, over[0][0], over[0][1],
				over[0][2], over[1][0], over[1][1], over[1][2], agree);
		check(Math.abs(turned - 120) < 2 && over[1][1] < -0.4, "the view should go on over the top: turned " + turned + ", up " + over[1][1]);
		check(agree > 0.99, "the server should see the same look: " + agree);

		// The roll key: a second of it is 80 degrees about the look.
		context.getInput().holdKey(RocketPackControl.ROLL_RIGHT);
		context.waitTicks(20);
		context.getInput().releaseKey(RocketPackControl.ROLL_RIGHT);
		context.waitTicks(2);
		float[][] rolled = context.computeOnClient(PackChecks::clientView);
		double rollAngle = Math.toDegrees(Math.acos(Math.clamp(dot(over[1], rolled[1]), -1, 1)));
		OuterCraft.LOGGER.info("Rolled {} degrees; the look moved by {}", rollAngle, Math.toDegrees(Math.acos(Math.clamp(dot(over[0], rolled[0]), -1, 1))));
		check(Math.abs(rollAngle - 80) < 9 && dot(over[0], rolled[0]) > 0.9999, "a second of rolling should roll about 80 degrees about the look: " + rollAngle);

		// Upside down beside a rock, facing it: the crosshair is on it, and it can be broken.
		AsteroidField field = AsteroidField.of(plot);
		AsteroidField.Rock big = field.rocks().stream().max(Comparator.comparingDouble(AsteroidField.Rock::radius)).orElseThrow();
		FaceTransform middle = plot.transform();
		Vector3d outward = new Vector3d(0.3, -0.2, -1).normalize();
		double surface = field.surface(big, outward.x, outward.y, outward.z);
		Vector3d stand = new Vector3d(outward).mul(surface + 2.5).add(big.x(), big.y(), big.z()).add(middle.originX(), middle.originY(), middle.originZ());
		Vector3d toRock = new Vector3d(outward).negate();
		command(server, "gamemode creative @p");
		teleport(server, stand.x, stand.y, stand.z, Handoff.yawOf(toRock), Handoff.pitchOf(toRock));
		settle(context, connection);
		context.runOnClient(mc -> {
			for (int i = 0; i < 72 && clientView(mc)[1][1] > -0.9f; i++) {
				PlayerOrientation.roll(mc.player, 5);
			}
		});
		context.waitTicks(5);
		Object[] aimed = context.computeOnClient(mc -> new Object[] {clientView(mc), mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit : null});
		float[][] upsideDown = (float[][]) aimed[0];
		BlockHitResult hit = (BlockHitResult) aimed[1];
		context.takeScreenshot("phase6c2-upside-down-at-a-rock");
		check(upsideDown[1][1] < -0.9f, "the view should be upside down: up " + upsideDown[1][1]);
		check(hit != null, "upside down, the crosshair should be on the rock in front");
		BlockPos broken = hit.getBlockPos();
		String was = server.computeOnServer(s -> s.overworld().getBlockState(broken).getBlock().getName().getString());
		context.runOnClient(mc -> mc.gameMode.startDestroyBlock(broken, hit.getDirection()));
		context.waitTicks(5);
		boolean gone = server.computeOnServer(s -> s.overworld().getBlockState(broken).isAir());
		OuterCraft.LOGGER.info("Upside down, broke the {} at {}: gone on the server {}", was, broken, gone);
		check(gone, "breaking the block in front, upside down, should work: " + was);

		// Chips off a block float here: no hop and no fall, so on average they go nowhere.
		double drift = particleDrift(context, 0);
		OuterCraft.LOGGER.info("Block particles in the cluster rose {} blocks on average in 10 ticks", drift);
		check(Math.abs(drift) < 0.1, "particles should float in a weightless cluster, but rose " + drift);

		// Running out of air while drifting away from the rock keeps the drift: no knockback, no stop.
		command(server, "gamemode survival @p");
		command(server, "effect clear @p");
		float healthBefore = context.computeOnClient(mc -> mc.player.getHealth());
		context.runOnClient(mc -> mc.player.setDeltaMovement(outward.x * 0.2, outward.y * 0.2, outward.z * 0.2));
		server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).setAirSupply(-15));
		context.waitTicks(15);
		double[] drowning = context.computeOnClient(mc -> {
			Vec3 v = mc.player.getDeltaMovement();
			return new double[] {v.x, v.y, v.z, mc.player.getHealth()};
		});
		double outwardSpeed = drowning[0] * outward.x + drowning[1] * outward.y + drowning[2] * outward.z;
		double sideways = Math.sqrt(Math.max(0, drowning[0] * drowning[0] + drowning[1] * drowning[1] + drowning[2] * drowning[2] - outwardSpeed * outwardSpeed));
		OuterCraft.LOGGER.info("Out of air while drifting at 0.2: health {} -> {}, now drifting {} away and {} sideways", healthBefore, drowning[3], outwardSpeed, sideways);
		check(drowning[3] < healthBefore, "running out of air should hurt");
		check(Math.abs(outwardSpeed - 0.2) < 0.005 && sideways < 0.005, "running out of air should not change the drift: " + outwardSpeed + " away, " + sideways + " sideways");
		command(server, "gamemode creative @p");

		// The star from the belt: its glare stands out from the band of specks behind it.
		context.runOnClient(mc -> {
			Frame here = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			double t = UniverseClock.time(mc.level);
			Vector3d toStar = here.plotToSpace(new Vector3d(mc.player.getX(), mc.player.getY(), mc.player.getZ()), t, new Vector3d()).negate().normalize();
			here.fromSpace(t, new Matrix3d()).transform(toStar);
			aim(mc, new Vec3(toStar.x, toStar.y, toStar.z).normalize());
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(5);
		context.takeScreenshot("phase6c2-the-star-from-the-belt");

		// Out of the cluster: looking along its orbit with up rolled 30 degrees off pointing away from the
		// star, drift out. The view is kept whole across the crossing, then levels a little each tick.
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		double[] at = spaceState(context);
		Vector3f away = new Vector3f((float) at[0], (float) at[1], (float) at[2]).normalize();
		Vector3d along = plot.velocity(universe.star(), clientTime(context), new Vector3d()).normalize();
		context.runOnClient(mc -> {
			aim(mc, new Vec3(along.x, along.y, along.z));
			mc.player.yRotO = mc.player.getYRot();
			mc.player.xRotO = mc.player.getXRot();
		});
		context.waitTick();
		context.runOnClient(mc -> {
			float[][] view = clientView(mc);
			Vector3f forward = new Vector3f(view[0][0], view[0][1], view[0][2]), up = new Vector3f(view[1][0], view[1][1], view[1][2]);
			Vector3f level = new Vector3f(away).sub(new Vector3f(forward).mul(away.dot(forward))).normalize();
			float toLevel = (float) Math.toDegrees(Math.atan2(new Vector3f(up).cross(level).dot(forward), up.dot(level)));
			PlayerOrientation.roll(mc.player, toLevel + 30);
		});
		context.waitTick();
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(-1.5, 0, 0);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
		float[][] last = context.computeOnClient(PackChecks::clientView);
		double biggestStep = 0;
		int outFor = 0;

		for (int tick = 0; tick < 200 && outFor < 40; tick++) {
			context.waitTick();
			float[][] now = context.computeOnClient(PackChecks::clientView);
			biggestStep = Math.max(biggestStep, Math.toDegrees(Math.max(Math.acos(Math.clamp(dot(last[0], now[0]), -1, 1)), Math.acos(Math.clamp(dot(last[1], now[1]), -1, 1)))));
			last = now;
			// Out in the star's space, still free: nothing there gives an up (asked for on 2026-12-01).
			outFor += context.computeOnClient(mc -> {
				Frame here = Universe.layout().frameAt(mc.player.getX(), mc.player.getY(), mc.player.getZ());
				return here != null && here.body().isStar() && here.isSpace();
			}) ? 1 : 0;
		}

		double level = context.computeOnClient(mc -> {
			FaceTransform starSpace = universe.star().spaceTransform();
			Vector3f up = PlayerOrientation.up(new Vector3f());
			Vector3d out = new Vector3d(mc.player.getX() - starSpace.originX(), mc.player.getY() - starSpace.originY(), mc.player.getZ() - starSpace.originZ()).normalize();
			return up.x * out.x + up.y * out.y + up.z * out.z;
		});
		boolean stillFree = context.computeOnClient(mc -> PlayerOrientation.isFree());
		OuterCraft.LOGGER.info("Drifted out of {} rolled 30 degrees: the view turned at most {} degrees in a tick, up away from the star by {}, free {}", plot.name(), biggestStep, level, stillFree);
		check(outFor >= 40, "the player should have drifted out of the cluster");
		check(biggestStep < 10, "the view should not jump: " + biggestStep + " degrees in one tick");
		check(stillFree, "out in the star's space the view should stay free, with no up");

		command(server, "item replace entity @p armor.chest with air");
		command(server, "effect clear @p");
	}

	/**
	 * Weightless, without a pack (asked for on 2026-12-02): sneaking presses the player to the rock they are
	 * on, square to it, whichever way they look. Drifting off a wall looking away from it, they come back
	 * to it and stay; clambering away from it while sneaking does not take them off; crawling into a corner they
	 * go on onto the other wall, and past a wall's end, round onto its end, holding on.
	 */
	static void checkClingingToRock(ClientGameTestContext context, TestServerContext server, TestServerConnection connection, Universe universe) {
		OrbitingPlot plot = universe.plots().get(2);
		Frame inside = Frame.of(universe.star(), plot);
		command(server, "gamemode survival @p");
		command(server, "effect give @p resistance 600 4 true");
		command(server, "execute as @p run oc tp " + plot.name());
		settle(context, connection);
		check(context.computeOnClient(mc -> isIn(mc.player.getX(), mc.player.getY(), mc.player.getZ(), inside)), "the player should be in " + plot.name());

		// A wall of stone two blocks east (A), and a second one square to it at its south end (B, facing north,
		// ending two blocks west of the player), in a box of air, in the cluster's middle (out where it arrives,
		// the cells may be beyond what it holds).
		BlockPos at = new BlockPos(plot.transform().originX(), plot.transform().originY(), plot.transform().originZ());
		int wallX = at.getX() + 2, wallZ = at.getZ() + 3, endX = at.getX() - 2;
		server.runOnServer(s -> {
			ServerLevel level = s.overworld();

			for (int dx = -6; dx <= 6; dx++) {
				for (int dy = -4; dy <= 4; dy++) {
					for (int dz = -6; dz <= 6; dz++) {
						BlockPos pos = at.offset(dx, dy, dz);
						boolean a = pos.getX() == wallX && Math.abs(dy) <= 2 && Math.abs(dz) <= 2;
						boolean b = pos.getZ() == wallZ && Math.abs(dy) <= 2 && pos.getX() >= endX && pos.getX() < wallX;
						level.setBlock(pos, a || b ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
					}
				}
			}
		});
		// Curled up (a cube 0.6 across), a fifth of a block off the wall, looking away from it (west); sneaking, set drifting away.
		teleport(server, wallX - 0.3 - 0.2, at.getY() + 0.2, at.getZ() + 0.5, 90, 0);
		context.waitTicks(10);
		Function<Minecraft, double[]> state = mc -> new double[] {wallX - mc.player.getBoundingBox().maxX,
				mc.player.getDeltaMovement().length()};
		context.getInput().holdKey(options -> options.keyShift);
		context.waitTicks(2);
		BlockPos facing = new BlockPos(wallX, at.getY(), at.getZ());
		String onServer = server.computeOnServer(s -> s.overworld().getBlockState(facing).toString());
		String sees = context.computeOnClient(mc -> "sneaking " + mc.player.isShiftKeyDown() + ", rock toward " + Weightless.wallToward(mc.player, 0.6)
				+ ", " + (wallX - mc.player.getBoundingBox().maxX) + " off it; wall at " + facing + " " + mc.level.getBlockState(facing) + " (server " + onServer + "), box "
				+ mc.player.getBoundingBox() + ", at " + at);
		server.runOnServer(s -> {
			ServerPlayer player = s.getPlayerList().getPlayers().get(0);
			player.setDeltaMovement(-0.1, 0, 0);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
		});
		context.waitTicks(20);
		double[] held = context.computeOnClient(state::apply);
		// Clambering away from it, still sneaking.
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(20);
		context.getInput().releaseKey(options -> options.keyUp);
		double[] clambered = context.computeOnClient(state::apply);

		// Still sneaking, along A (south) into the corner with B, then onto B: up it, as it were, away from A
		// (asked for on 2026-12-02: sneaking held the player to the face they were on).
		context.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(0);
		});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(30);
		context.runOnClient(mc -> {
			mc.player.setYRot(90);
			mc.player.setXRot(0);
		});
		context.waitTicks(12);
		// How far from A and from B.
		double[] onB = context.computeOnClient(mc -> new double[] {wallX - mc.player.getBoundingBox().maxX, wallZ - mc.player.getBoundingBox().maxZ});
		// On along B, past its end: round onto its end, and held there (not flung off) with forward still held.
		context.waitTicks(50);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(5);
		double[] round = context.computeOnClient(mc -> {
			AABB box = mc.player.getBoundingBox();
			Vec3 near = Weightless.wallToward(mc.player, 0.1);
			return new double[] {box.maxX, box.maxZ, near == null ? 0 : 1, mc.player.getDeltaMovement().length()};
		});
		// On the top of A (up being the game's own up), sneaking east off its edge: round onto its east face, not held
		// back at the edge as sneaking does on the ground (asked for on 2026-12-02).
		teleport(server, wallX + 0.5, at.getY() + 3, at.getZ() + 0.5, -90, 0);
		context.waitTicks(10);
		context.runOnClient(mc -> {
			mc.player.setYRot(-90);
			mc.player.setXRot(0);
		});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(40);
		context.getInput().releaseKey(options -> options.keyUp);
		context.waitTicks(5);
		double[] overTop = context.computeOnClient(mc -> {
			AABB box = mc.player.getBoundingBox();
			Vec3 near = Weightless.wallToward(mc.player, 0.1);
			return new double[] {box.minX, box.minY, near == null ? 0 : 1};
		});
		context.getInput().releaseKey(options -> options.keyShift);
		OuterCraft.LOGGER.info("Sneaking east off the top of a wall: west side at {} (its east face at {}), bottom at {} (its top at {}), on rock {}", overTop[0], wallX + 1,
				overTop[1], at.getY() + 3, overTop[2] > 0);
		check(overTop[0] > wallX + 1 - 0.02 && overTop[1] < at.getY() + 3 - 0.05 && overTop[2] > 0,
				"sneaking off the edge of a block's top, the player should go round onto its side: " + Arrays.toString(overTop));
		OuterCraft.LOGGER.info("Sneaking along a wall into a corner and onto the other: {} blocks off the first, {} off the second; on past its end: east side at {} "
				+ "(its end at {}), south side at {} (its face at {}), on rock {}, moving {}", onB[0], onB[1], round[0], endX, round[1], wallZ, round[2] > 0, round[3]);
		check(onB[0] > 1 && onB[1] < 0.02, "sneaking, the player should crawl from one wall onto the other in a corner: " + onB[0] + " off the first, " + onB[1] + " off the second");
		check(round[2] > 0 && round[3] < 0.05 && round[0] < endX + 0.02 && round[1] > wallZ + 0.01,
				"sneaking on past the wall's end, the player should go round onto its end and hold on there: " + Arrays.toString(round));
		OuterCraft.LOGGER.info("Sneaking weightless by a wall ({}), looking away and set drifting away: {} blocks off it after a second, moving {}; "
				+ "after clambering away a second, {} off it", sees, held[0], held[1], clambered[0]);
		check(held[0] < 0.02 && held[1] < 0.02, "sneaking should press the player to the wall: " + held[0] + " blocks off it, moving " + held[1]);
		check(clambered[0] < 0.02, "sneaking, clambering away should not take the player off the wall: " + clambered[0] + " blocks off it");
		command(server, "effect clear @p");
		command(server, "gamemode creative @p");
	}

	/** The client player's whole view: which way it looks (its forward) and its up, in their map's axes. */
	static float[][] clientView(Minecraft mc) {
		Quaternionf view = PlayerOrientation.tilt(new Quaternionf())
				.mul(Orientation.cameraRotation(mc.player.getYRot(), mc.player.getXRot(), new Quaternionf()));
		Vector3f forward = Orientation.forwardOf(view, new Vector3f()), up = Orientation.upOf(view, new Vector3f());
		return new float[][] {{forward.x, forward.y, forward.z}, {up.x, up.y, up.z}};
	}

	/**
	 * On a planet, holding jump in the air with a rocket pack lifts as hard as a tier III Thruster: on
	 * Cradle, in survival, a jump goes several blocks high and comes back down (it never climbs away),
	 * burning fuel; a long fall held up the whole way lands without harm; and once hovering, forward
	 * pushes the way the player faces and sneak pushes down.
	 */
	static void checkPackLift(ClientGameTestContext context, TestServerContext server, TestServerConnection connection) {
		server.runOnServer(OuterCraftClientGameTest::letPlayerHover);
		command(server, "execute as @p run oc tp cradle top");
		settle(context, connection);
		command(server, "effect clear @p");
		// On a stone pad with nothing over it (the middle of the top face may be under a tree).
		double[] spot = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		int padY = server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			int x = (int) Math.floor(spot[0]), z = (int) Math.floor(spot[1]), y = 0;

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					y = Math.max(y, level.getHeight(Heightmap.Types.WORLD_SURFACE, x + dx, z + dz));
				}
			}

			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					level.setBlock(new BlockPos(x + dx, y, z + dz), Blocks.STONE.defaultBlockState(), 3);
				}
			}

			return y + 1;
		});
		teleport(server, Math.floor(spot[0]) + 0.5, padY, Math.floor(spot[1]) + 0.5, 0, 0);
		command(server, "item replace entity @p armor.chest with outercraft:rocket_pack[outercraft:fuel=1200]");
		command(server, "gamemode survival @p");
		context.waitTicks(40);
		double start = context.computeOnClient(mc -> mc.player.getY());
		int fuelBefore = packFuel(server);
		double peak = start;
		context.getInput().holdKey(options -> options.keyJump);

		for (int tick = 0; tick < 90; tick++) {
			context.waitTicks(1);
			peak = Math.max(peak, context.computeOnClient(mc -> mc.player.getY()));
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.waitTicks(60);
		double landed = context.computeOnClient(mc -> mc.player.getY());
		int burned = fuelBefore - packFuel(server);
		OuterCraft.LOGGER.info("Holding jump with a pack on Cradle: up {} blocks, back down to {} from {}; {} ticks of fuel burned", peak - start, landed, start, burned);
		check(peak - start > 6 && peak - start < 13, "holding jump should lift a jump several blocks high, not away: " + (peak - start));
		check(Math.abs(landed - start) < 1.5, "a lifted jump should come back down on Cradle: " + landed + " from " + start);
		check(burned > 30, "lifting should burn fuel: " + burned);

		// A 40-block fall, holding jump all the way down.
		float healthBefore = context.computeOnClient(mc -> mc.player.getHealth());
		double[] at = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
		context.getInput().holdKey(options -> options.keyJump);
		teleport(server, at[0], at[1] + 40, at[2], 0, 0);
		double fastest = 0;

		for (int tick = 0; tick < 400 && (tick < 5 || !context.computeOnClient(mc -> mc.player.onGround())); tick++) {
			context.waitTicks(1);
			fastest = Math.max(fastest, -context.computeOnClient(mc -> mc.player.getDeltaMovement().y));
		}

		context.getInput().releaseKey(options -> options.keyJump);
		context.waitTicks(10);
		float healthAfter = context.computeOnClient(mc -> mc.player.getHealth());
		OuterCraft.LOGGER.info("A 40-block fall holding jump: down at most {} blocks a tick, health {} -> {}", fastest, healthBefore, healthAfter);
		check(fastest < 0.4, "the lift should hold a fall to a slow descent: " + fastest);
		check(healthAfter >= healthBefore, "a fall held up by the pack should land softly: " + healthBefore + " -> " + healthAfter);

		// Hovering, forward pushes along the ground the way the player faces (south here), well past walking speed in the air;
		// then, letting go of jump and holding sneak, the pack pushes down too.
		teleport(server, at[0], at[1] + 40, at[2], 0, 0);
		context.getInput().holdKey(options -> options.keyJump);
		context.waitTicks(5);
		double[] from = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.getInput().holdKey(options -> options.keyUp);
		context.waitTicks(30);
		context.getInput().releaseKey(options -> options.keyUp);
		double[] to = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.getInput().releaseKey(options -> options.keyJump);
		context.getInput().holdKey(options -> options.keyShift);
		context.waitTicks(2);
		double vBefore = context.computeOnClient(mc -> mc.player.getDeltaMovement().y);
		context.waitTicks(6);
		double vAfter = context.computeOnClient(mc -> mc.player.getDeltaMovement().y);
		context.getInput().releaseKey(options -> options.keyShift);
		command(server, "gamemode creative @p");
		double south = to[1] - from[1], sideways = Math.abs(to[0] - from[0]), pull = (vAfter - vBefore) / 6;
		OuterCraft.LOGGER.info("Hovering with forward held for 30 ticks: {} blocks south, {} sideways; sneaking, speed changes {} blocks a tick each tick", south, sideways, pull);
		check(south > 8 && sideways < 2, "forward should push the hovering player the way they face: " + south + " south, " + sideways + " sideways");
		check(pull < -0.11, "sneak should push a hovering player down on top of gravity: " + pull);
		context.waitFor(mc -> mc.player.onGround(), 400);
		command(server, "item replace entity @p armor.chest with air");
		command(server, "gamemode creative @p");
	}

	/** Ticks of fuel left in the rocket pack the player wears, on the server. */
	static int packFuel(TestServerContext server) {
		return server.computeOnServer(s -> FuelTank.fuel(RocketPackItem.worn(s.getPlayerList().getPlayers().get(0))));
	}
}
