package dev.outercraft.environment;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.advancement.Milestone;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.mixin.EndermanAccessor;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * The Watchers: when the star goes wholly dark over a player, Endermen gather in a ring around them,
 * jaws open and shaking, every one of them staring up at the eclipse. Look straight at one and, one
 * after another, they all slowly turn their heads to look back at you. They do nothing else unless
 * hit: then that one fights as any Enderman would. When the light comes back they all teleport away
 * at once, leaving a few Ender Pearls behind.
 *
 * <p>Watchers stand still with no mind of their own ({@link Entity#setNoAi}); this moves their heads.
 * They exist only while their eclipse is total: any found on loading a chunk afterward is removed.
 */
public final class EclipseWatchers {
	/** Tag on every Watcher, so they are known again after their chunk unloads and loads. */
	public static final String TAG = "outercraft.watcher";

	/** How often (ticks) to look for players in totality, and for totality ending. */
	private static final int CHECK_EVERY = 10;
	private static final int FEWEST = 10, MOST = 16;
	private static final double NEAREST = 10, FARTHEST = 28;
	/** A player within this of an existing ring joins it instead of getting one of their own. */
	private static final double SHARED = 48;
	/** How long a head takes to turn from the eclipse to the player, and the most it waits to start. */
	private static final int TURN_TICKS = 40, MOST_DELAY = 20;
	/** How far a player notices them from, and how far they can be looking at one. */
	private static final double NOTICE_RANGE = 64;

	private static final List<Ring> RINGS = WorldMemory.ofServer(new ArrayList<>());

	/** One gathering, round where a player stood when totality reached them. */
	private static final class Ring {
		final ServerLevel level;
		final Frame frame;
		final Vec3 center;
		final List<UUID> watchers = new ArrayList<>();
		final List<Integer> delays = new ArrayList<>();
		@Nullable UUID noticedBy;
		long noticedAt;

		Ring(ServerLevel level, Frame frame, Vec3 center) {
			this.level = level;
			this.frame = frame;
			this.center = center;
		}
	}

	private EclipseWatchers() {
	}

	/** Called at the end of every level tick. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		Universe universe = Universe.layout();
		double t = UniverseClock.time(level);
		boolean check = level.getGameTime() % CHECK_EVERY == 0;

		for (Iterator<Ring> it = RINGS.iterator(); it.hasNext();) {
			Ring ring = it.next();

			if (ring.level != level) {
				continue;
			}

			if (check && Eclipses.hiddenAt(universe, ring.center.x, ring.center.y, ring.center.z, t) < Eclipses.TOTAL) {
				leave(ring);
				it.remove();
				continue;
			}

			watch(ring, universe, t);
		}

		if (!check || level.getDifficulty() == Difficulty.PEACEFUL) {
			return;
		}

		for (ServerPlayer player : level.players()) {
			if (player.isSpectator() || ringNear(level, player.position()) != null) {
				continue;
			}

			Frame frame = universe.frameAt(player.getX(), player.getY(), player.getZ());

			if (frame != null && frame.isFace() && totalOver(level, universe, frame, player, t)) {
				gather(level, frame, player);
			}
		}
	}

	/** Whether a player on a body's face stands under an open sky with the star up in it, and wholly hidden. */
	public static boolean totalOver(ServerLevel level, Universe universe, Frame frame, ServerPlayer player, double t) {
		if (!frame.body().hasSurface() || Eclipses.hiddenAt(universe, player.getX(), player.getEyeY(), player.getZ(), t) < Eclipses.TOTAL
				|| !level.canSeeSky(BlockPos.containing(player.getX(), player.getEyeY(), player.getZ()))) {
			return false;
		}

		// (The shadow goes on through the ground, to where it is night.)
		Vector3d star = new Vector3d();
		universe.relativeState(universe.own(frame.body()).star(), frame.body(), t, star, null);
		return toward(star, frame, player.getX(), player.getEyeY(), player.getZ(), t, new Vector3d()).y > 0;
	}

	/** The way from a place in a frame's map to {@code star} (from its body's middle, in space's axes), in the map's directions. */
	private static Vector3d toward(Vector3d star, Frame frame, double x, double y, double z, double t, Vector3d into) {
		Vector3d here = frame.plotToSpace(new Vector3d(x, y, z), t, new Vector3d());
		return frame.directionFromSpace(into.set(star).sub(here), t, into).normalize();
	}

	private static @Nullable Ring ringNear(ServerLevel level, Vec3 position) {
		for (Ring ring : RINGS) {
			if (ring.level == level && ring.center.distanceToSqr(position) < SHARED * SHARED) {
				return ring;
			}
		}

		return null;
	}

	/** Brings a ring of Watchers to stand around a player. */
	private static void gather(ServerLevel level, Frame frame, ServerPlayer player) {
		Ring ring = new Ring(level, frame, player.position());
		RandomSource random = level.getRandom();
		int wanted = Mth.randomBetweenInclusive(random, FEWEST, MOST);
		int half = frame.body().halfWidth() - 2;

		for (int tries = 0; tries < wanted * 6 && ring.watchers.size() < wanted; tries++) {
			double angle = random.nextDouble() * 2 * Math.PI, distance = NEAREST + random.nextDouble() * (FARTHEST - NEAREST);
			int x = Mth.floor(player.getX() + distance * Math.cos(angle)), z = Mth.floor(player.getZ() + distance * Math.sin(angle));

			// On this face's own square only, where the ground is this map's.
			if (Math.abs(x + 0.5 - frame.transform().originX()) > half || Math.abs(z + 0.5 - frame.transform().originZ()) > half || level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
				continue;
			}

			BlockPos feet = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);

			if (!canStand(level, feet)) {
				continue;
			}

			Enderman watcher = EntityTypes.ENDERMAN.create(level, EntitySpawnReason.EVENT);

			if (watcher == null) {
				break;
			}

			watcher.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, random.nextFloat() * 360, 0);
			watcher.setNoAi(true);
			watcher.setSilent(true);
			watcher.setPersistenceRequired();
			watcher.addTag(TAG);
			watcher.getEntityData().set(EndermanAccessor.outercraft$creepy(), true);
			// Known to the ring before it is added, or loading it would remove it as a stray.
			ring.watchers.add(watcher.getUUID());
			ring.delays.add(random.nextInt(MOST_DELAY + 1));

			if (ring.watchers.size() == 1) {
				RINGS.add(ring);
			}

			level.addFreshEntity(watcher);
			poof(level, watcher.position());
		}

		if (!ring.watchers.isEmpty()) {
			watch(ring, Universe.layout(), UniverseClock.time(level));
		}
	}

	/** Solid ground, then three cells of air (an Enderman is nearly three tall) that this map holds. */
	private static boolean canStand(ServerLevel level, BlockPos feet) {
		BlockState ground = level.getBlockState(feet.below());

		if (!ground.isFaceSturdy(level, feet.below(), Direction.UP)) {
			return false;
		}

		for (int dy = 0; dy < 3; dy++) {
			BlockPos cell = feet.above(dy);

			if (!Seams.ownsCell(cell.getX(), cell.getY(), cell.getZ()) || !level.getBlockState(cell).getCollisionShape(level, cell).isEmpty()
					|| !level.getFluidState(cell).isEmpty()) {
				return false;
			}
		}

		return true;
	}

	/** Turns every Watcher's head: toward the eclipse, or once they have noticed someone, slowly toward them. */
	private static void watch(Ring ring, Universe universe, double t) {
		ServerLevel level = ring.level;
		ServerPlayer noticer = ring.noticedBy == null ? null : level.getServer().getPlayerList().getPlayer(ring.noticedBy);
		BodySpec body = ring.frame.body();
		Vector3d star = new Vector3d();
		universe.relativeState(universe.own(body).star(), body, t, star, null);
		Vector3d look = new Vector3d(), atPlayer = new Vector3d();

		for (int i = 0; i < ring.watchers.size(); i++) {
			if (!(level.getEntity(ring.watchers.get(i)) instanceof Enderman watcher) || !watcher.isAlive()) {
				continue;
			}

			// The star seen from its eyes.
			toward(star, ring.frame, watcher.getX(), watcher.getEyeY(), watcher.getZ(), t, look);

			if (noticer != null && universe.frameAt(noticer.getX(), noticer.getY(), noticer.getZ()) != null && ring.frame.equals(universe.frameAt(noticer.getX(), noticer.getY(), noticer.getZ()))) {
				double turned = smoothstep((level.getGameTime() - ring.noticedAt - ring.delays.get(i)) / (double) TURN_TICKS);

				if (turned > 0) {
					atPlayer.set(noticer.getX() - watcher.getX(), noticer.getEyeY() - watcher.getEyeY(), noticer.getZ() - watcher.getZ()).normalize();
					look.lerp(atPlayer, turned).normalize();
				}
			} else if (ring.noticedBy == null) {
				noticeLookers(ring, watcher, level.getGameTime());
			}

			float yaw = Handoff.yawOf(look), pitch = Handoff.pitchOf(look);
			watcher.setYRot(yaw);
			watcher.setYHeadRot(yaw);
			watcher.setYBodyRot(yaw);
			watcher.setXRot(pitch);
		}
	}

	/** The game's own test for a player staring at an Enderman, done by hand (Watchers have no mind to do it). */
	private static void noticeLookers(Ring ring, Enderman watcher, long now) {
		for (ServerPlayer player : ring.level.players()) {
			if (player.isSpectator() || player.distanceToSqr(watcher) > NOTICE_RANGE * NOTICE_RANGE) {
				continue;
			}

			Vec3 toEyes = new Vec3(watcher.getX() - player.getX(), watcher.getEyeY() - player.getEyeY(), watcher.getZ() - player.getZ());
			double distance = toEyes.length();

			if (player.getViewVector(1).normalize().dot(toEyes.scale(1 / distance)) > 1 - 0.025 / distance && player.hasLineOfSight(watcher)) {
				ring.noticedBy = player.getUUID();
				ring.noticedAt = now;
				ring.level.playSound(null, player.getX(), player.getEyeY(), player.getZ(), SoundEvents.ENDERMAN_STARE, SoundSource.HOSTILE, 1.5F, 1);
				Milestones.reach(player, Milestone.WATCHER_STARED_AT);
				return;
			}
		}
	}

	/** Totality is over: every Watcher teleports away, and a few leave an Ender Pearl behind. */
	private static void leave(Ring ring) {
		List<Enderman> left = new ArrayList<>();

		for (UUID id : ring.watchers) {
			if (ring.level.getEntity(id) instanceof Enderman watcher && watcher.isAlive() && watcher.entityTags().contains(TAG)) {
				left.add(watcher);
			}
		}

		// The first few, in a random order, leave a pearl.
		Util.shuffle(left, ring.level.getRandom());
		int pearls = Math.max(1, Math.round(left.size() / 3F));

		for (int i = 0; i < left.size(); i++) {
			Enderman watcher = left.get(i);

			if (i < pearls) {
				watcher.spawnAtLocation(ring.level, new ItemStack(Items.ENDER_PEARL));
			}

			poof(ring.level, watcher.position());
			watcher.discard();
		}
	}

	private static void poof(ServerLevel level, Vec3 at) {
		level.sendParticles(ParticleTypes.PORTAL, at.x, at.y + 1.4, at.z, 48, 0.3, 1.2, 0.3, 0.6);
		level.playSound(null, at.x, at.y, at.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.HOSTILE, 0.8F, 0.8F + level.getRandom().nextFloat() * 0.4F);
	}

	/** Hitting a Watcher wakes it up: it is an ordinary, angry Enderman from then on. */
	public static void afterDamage(LivingEntity entity, DamageSource source) {
		if (entity instanceof Enderman watcher && watcher.entityTags().contains(TAG) && source.getEntity() instanceof LivingEntity attacker) {
			watcher.removeTag(TAG);
			watcher.setNoAi(false);
			watcher.setSilent(false);
			watcher.setPersistenceRequired();
			watcher.setTarget(attacker);
			RINGS.forEach(ring -> ring.watchers.remove(watcher.getUUID()));
		}
	}

	/** A Watcher loaded with its chunk after its eclipse is over (or the server restarted) is gone. */
	public static void onLoad(Entity entity, ServerLevel level) {
		if (entity.entityTags().contains(TAG) && RINGS.stream().noneMatch(ring -> ring.watchers.contains(entity.getUUID()))) {
			entity.discard();
		}
	}

	/** For tests: how many rings are gathered now. */
	public static int rings() {
		return RINGS.size();
	}

	/** For tests: whether any ring has noticed someone looking at it. */
	public static boolean noticed() {
		return RINGS.stream().anyMatch(ring -> ring.noticedBy != null);
	}

	private static double smoothstep(double x) {
		x = Math.clamp(x, 0, 1);
		return x * x * (3 - 2 * x);
	}
}
