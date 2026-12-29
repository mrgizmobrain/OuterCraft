package dev.outercraft.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

import static dev.outercraft.test.OuterCraftClientGameTest.*;

/** Leads and fishing lines over an edge between two faces. */
final class TetherChecks {
	private static final String TAG = "outercraft_tethered";

	private TetherChecks() {
	}

	/**
	 * A cow on a lead comes along over an edge of a planet, with who leads it past it already; and a fishing line cast over one stays out, and
	 * pulls what is on it toward who holds it.
	 *
	 * @param look a name for the pictures
	 */
	static void checkOverAnEdge(ClientGameTestContext context, TestServerContext server, BodySpec home, String look) {
		int r = home.halfWidth();
		FaceTransform top = home.faceTransform(CubeFace.POS_Y), east = home.faceTransform(CubeFace.POS_X);
		double along = top.originZ() + 8.5;
		boolean cube = look.equals("cube");
		// (Before the edge and past it as either look has it.)
		double before3 = cube ? top.originX() + r - 3.5 : RoundChecks.onTheGround(home, -3.5), past3 = cube ? east.originX() - r + 3.5 : RoundChecks.onTheGround(home, 3.5);
		server.runOnServer(s -> {
			player(s).getAbilities().flying = false;
			player(s).onUpdateAbilities();
			player(s).getInventory().clearContent();
		});

		// Three blocks past the edge, looking back over it at the cow three before it.
		teleport(server, past3, PlotLayout.SURFACE_Y, along, 90, 25);
		context.waitTicks(40);
		server.runOnServer(s -> {
			Cow cow = EntityTypes.COW.create(s.overworld(), EntitySpawnReason.COMMAND);
			cow.snapTo(before3, PlotLayout.SURFACE_Y, along, 0, 0);
			cow.addTag(TAG);
			s.overworld().addFreshEntity(cow);
			cow.setLeashedTo(player(s), true);
		});
		context.waitTicks(6);
		context.takeScreenshot("phase10-lead-over-an-edge-" + look);
		String before = server.computeOnServer(s -> told(cow(s)));

		// On, away from the edge.
		teleport(server, past3, PlotLayout.SURFACE_Y, along, -90, 10);
		context.getInput().holdKeyFor(options -> options.keyUp, 40);
		context.waitTicks(60);
		String after = server.computeOnServer(s -> told(cow(s)));
		double apart = server.computeOnServer(s -> (double) cow(s).distanceTo(player(s)));
		OuterCraft.LOGGER.info("A cow on a lead, before an edge while who leads it is past it: {}; after they went on: {}, {} blocks from them", before, after, apart);
		check(before.endsWith("on the lead") && after.equals("POS_X, on the lead"), "a cow on a lead should come along over an edge: " + before + "; " + after);
		check(apart < 8, "a cow led over an edge should be near who leads it: " + apart);

		// Fishing from before the edge: once to see where the line comes down past it, then again with the cow standing there.
		server.runOnServer(s -> {
			cow(s).removeLeash();
			// It can be pulled, but doesn't walk off.
			cow(s).getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
			player(s).setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
		});
		// (Over a cube's edge the line flies out from the next side, and falls back to the ground there: cast a little down, it comes down some
		// four blocks on, and level less than one. Any steeper it lands on the last block before the edge, as on any ledge.)
		int comingDown = cube ? 60 : 35;
		teleport(server, cube ? top.originX() + r - 2.5 : RoundChecks.onTheGround(home, -4.5), PlotLayout.SURFACE_Y, along, -90, cube ? 20 : 0);
		context.waitTicks(30);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(comingDown);
		Vec3 down = server.computeOnServer(s -> player(s).fishing == null ? null : player(s).fishing.position());
		check(down != null && Universe.layout().geometry().faceAt((int) Math.floor(down.x)) == CubeFace.POS_X, "a line cast over an edge should stay out past it: " + down);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(10);
		server.runOnServer(s -> cow(s).snapTo(down.x, PlotLayout.SURFACE_Y, down.z, 0, 0));
		context.waitTicks(5);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(comingDown);
		context.takeScreenshot("phase10-line-over-an-edge-" + look);
		String line = server.computeOnServer(s -> player(s).fishing == null ? "none" : face(player(s).fishing) + ", " + (player(s).fishing.getHookedIn() == null ? "nothing on it" : "the cow on it"));
		Vec3 stood = server.computeOnServer(s -> cow(s).position());
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(6);
		boolean in = server.computeOnServer(s -> player(s).fishing == null);
		// (Toward the edge is -x on the east face.)
		Vec3 pulled = server.computeOnServer(s -> cow(s).position().subtract(stood));
		OuterCraft.LOGGER.info("A line cast over an edge: down {} past it; {}; reeled in, the cow is pulled by {}; the line is in: {}", down.x - (east.originX() - r), line, pulled, in);
		check(line.equals("POS_X, the cow on it"), "a line cast over an edge should stay out past it, and catch on what is there: " + line);
		check(in, "a line past an edge should come in");
		check(pulled.x < -0.2 && pulled.x > -3 && Math.abs(pulled.y) < 1, "what is on a line should be pulled along the ground toward who holds it: " + pulled);
		server.runOnServer(s -> {
			cow(s).discard();
			player(s).getInventory().clearContent();
		});
	}

	private static Cow cow(MinecraftServer server) {
		for (Entity entity : server.overworld().getAllEntities()) {
			if (entity instanceof Cow cow && cow.entityTags().contains(TAG)) {
				return cow;
			}
		}

		throw new AssertionError("The cow is gone");
	}

	private static String told(Cow cow) {
		return face(cow) + ", " + (cow.isLeashed() ? "on the lead" : "loose");
	}

	private static String face(Entity entity) {
		return Universe.layout().geometry().faceAt(entity.getBlockX()).name();
	}
}
