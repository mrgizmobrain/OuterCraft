package dev.outercraft.client.round;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.client.settings.ClientSettings.RoundWorlds;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * Under the ground of a planet drawn as a ball (asked for on 2026-12-28: "When my y level changes blocks start to seemingly shift around and
 * it's hard to navigate caves"). A ball seen from inside has each layer smaller than the one above, so what is round one grows and shrinks on the way
 * up and down, and by an edge the walls of a shaft close in. There is no horizon down there to see a ball by, either: so who is under the ground
 * sees all of it as it is, blocks on their grid, and is on one face or another as on a planet that is not drawn so. Back up, it is a ball again.
 * Who has {@link RoundWorlds#ALWAYS} has it a ball down there too.
 */
public final class RoundDeep {
	/** One is under the ground from so many blocks below it on, until one is less than so many. */
	private static final double FROM = 3, UNTIL = 0.75;
	/** While more of the sky's light than this gets there (a pit, a cave's mouth), what is outside may be in view: then only from so many blocks down on. */
	private static final int DARK = 3;
	private static final double OPEN_FROM = 10;
	/** But nearer than this to the boundary with another face (blocks) all the same: there it leans most. */
	private static final double BY_AN_EDGE = 12;
	/** So deep down it takes no more than walls that close in by an edge. (More than {@link #UNTIL}, or it would begin and end by turns.) */
	private static final double BETWEEN_WALLS = 1;
	/** How long the picture takes from the one to the other, in seconds. */
	private static final double TIME = 0.5;

	private static boolean deep;
	private static double share;
	private static long shareAt;

	static {
		WorldMemory.ofClient(() -> {
			deep = false;
			share = 0;
		});
	}

	private RoundDeep() {
	}

	/** Whether the player is down there now. */
	public static boolean is() {
		return deep;
	}

	/** How much of the ball there is for that, for this frame: 1 all, 0 none. */
	static double ball() {
		long now = Util.getNanos();
		double step = Math.clamp((now - shareAt) / 1e9 / TIME, 0, 1);
		share = Math.clamp(share + (deep ? step : -step), 0, 1);
		shareAt = now;
		return 1 - share * share * (3 - 2 * share);
	}

	/** Each tick, before they are looked at for having gone over an edge: whether they have gone down, or come up. */
	public static void tick(LocalPlayer player, ClientLevel level, Frame frame) {
		if (RoundSwitch.where() != RoundWorlds.SURFACE || !frame.isFace()) {
			deep = false;
			return;
		}

		Vector3d at = local(frame, player.position());
		double under = under(frame.body(), frame, at), inside = at.y - Math.max(Math.abs(at.x), Math.abs(at.z));

		if (deep) {
			// (Past the boundary, too: how the faces lie there on a ball is not how they do for who has come through the rock.)
			deep = under > UNTIL || inside < 0;
			return;
		}

		deep = under >= FROM && (under >= OPEN_FROM || inside < BY_AN_EDGE || level.getBrightness(LightLayer.SKY, BlockPos.containing(player.getEyePosition())) <= DARK);
	}

	/**
	 * Whether it is so from here on for someone who has come to a place, given in the axes of their map from the body's middle, where the
	 * walls by an edge would close in on them, or they would go over it, down in the ground.
	 */
	static boolean begins(Frame frame, Vector3dc at) {
		deep |= RoundSwitch.where() == RoundWorlds.SURFACE && under(frame.body(), frame, at) >= BETWEEN_WALLS;
		return deep;
	}

	/** The same for a player where they are. */
	public static boolean begins(LocalPlayer player, Frame frame) {
		return begins(frame, local(frame, player.position()));
	}

	/** How many blocks a place is under the ground of its face, as that was made: a house is not a cave, nor is what one has built over a valley. */
	private static double under(BodySpec body, Frame frame, Vector3dc at) {
		int ground = body.hasSurface() ? PlanetTerrain.of(body).groundOffset(frame.face(), Mth.floor(at.x()), Mth.floor(at.z())) : PlanetTerrain.NO_GROUND;
		return ground == PlanetTerrain.NO_GROUND ? 0 : body.halfWidth() + ground - at.y();
	}

	private static Vector3d local(Frame frame, Vec3 at) {
		return new Vector3d(at.x - frame.transform().originX(), at.y - frame.transform().originY(), at.z - frame.transform().originZ());
	}
}
