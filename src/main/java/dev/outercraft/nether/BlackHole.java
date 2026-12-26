package dev.outercraft.nether;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.advancement.Milestone;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.debug.Costs;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.ThereNow;
import dev.outercraft.universe.Universe;

/**
 * The black hole at the galaxy's center (Phase 7e, asked for on 2026-12-14: "for now the black hole just sucks you in
 * and kills you"), in the Nether's band. Between the stars the galaxy's center is some 380 million blocks from home, far
 * past the world's edge; on the band's map ({@link NetherGateways}) it is the way toward the center from home's gateway,
 * just past the farthest gateway that way, so that it is beyond every star but can be reached. It pulls everything in
 * the band toward it, the harder the nearer, until near enough that no paddling gets away; past its horizon nothing
 * comes back.
 */
public final class BlackHole {
	/** Its horizon's radius: whatever's middle comes within this is gone. */
	public static final double HORIZON = 6;
	/** Its shadow, drawn: the horizon seen through its own bent light, some 2.6 times as big. */
	public static final double SHADOW = 2.6 * HORIZON;
	/** Its disk, from its inner edge out (it lies a little tilted across the band). */
	public static final double DISK_INNER = 1.25 * SHADOW, DISK_OUTER = 3.4 * SHADOW;
	/**
	 * How far off the pull reaches, and how strong it is (asked for on 2026-12-16: "accurate pull of gravity near the
	 * black holes just scaled down to be reasonable", the strength that keeps today's 250 blocks where paddling cannot get
	 * away): real gravity, as {@code GM / (r - HORIZON)²} blocks per tick² at {@code r} blocks off (the Paczynski-Wiita
	 * stand-in for general relativity: Newton's inverse square far out, and as in general relativity no orbit is stable
	 * within 3 horizon radii, {@link #INNERMOST}, nor bound within 2), faded out over the last {@code EDGE} of its reach so
	 * that the gateways are clear of it. A drift in the band of some 0.8 blocks a second 800 blocks off, 2 at 500, 6 at
	 * 300. Plain paddling (0.02 blocks a tick²) cannot get away within 206 blocks, sprint-paddling within about 170; within
	 * 106 it outpulls the game's gravity (0.08), so that standing on the floor's ground right under it (some 98 blocks
	 * below it) one is lifted off slowly, and faster where the ground stands higher; at its innermost orbit some 70 times
	 * the game's gravity. Things going by it sideways swing round it instead of falling straight in. (A third weaker since
	 * 2026-12-20, "tone down the gravity a little bit, maybe so if your standing on the ground directly beneath it you
	 * will slowly be lifted off": until then 250, 205 and 128 blocks, which threw one off the ground under it.)
	 */
	public static final double REACH = 1600, GM = 0.02 * 200 * 200, EDGE = 0.25 * REACH;
	/** Its innermost stable orbit, 3 horizon radii (blocks): within it the pull is held at what it is there, where all is lost anyway (a tick's step could not follow more). */
	public static final double INNERMOST = 3 * HORIZON;
	/** How far its disk is tilted from lying across the band (about x); its jets come out along its spin axis. */
	public static final double TILT = Math.toRadians(14);
	/** Its spin axis, the upward jet's way (the other jet's the opposite way), in the Nether's space. */
	public static final Vector3dc JET_AXIS = new Vector3d(0, Math.cos(TILT), -Math.sin(TILT));
	/** How wide a jet burns, across its radius. */
	public static final double JET_RADIUS = 2.5;
	/** How often (ticks) its jets burn and the ground under it is torn at. */
	private static final int EVERY = 4;
	/** How far round the place under it, on the floor and the roof, blocks are torn up; and how many columns each time are tried. */
	private static final double TEAR_RADIUS = 80;
	private static final int TEAR_TRIES = 20;
	/** Torn up with some chance where its pull is this strong, surely where it is this strong (blocks per tick²). */
	private static final double TEAR_FROM = 0.055, TEAR_SURE = 0.09;
	/** Blocks harder than this hold (obsidian, ancient debris); bedrock always does. */
	private static final float HARDEST = 10;

	/** How far round it islands keep clear. */
	public static final double CLEARING = 160;
	public static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "black_hole"));

	private BlackHole() {
	}

	/** Where it is in the band's map (the Nether's own space), from the gateways' map and the way to the galaxy's center. */
	static Vector3d placeFor(NetherGateways gateways, Interstellar map) {
		// The galaxy's center, at the world's middle between the stars (Phase 7c.4), on the band's map: gateways are kept out
		// of its pull round it (see NetherGateways).
		Vector3d home = map.place(0, new Vector3d());
		return new Vector3d(Math.round(-home.x / gateways.shrink()), NetherGateways.MIDDLE, Math.round(-home.z / gateways.shrink()));
	}

	/** How hard it pulls at this distance, blocks per tick²; 0 out of reach. */
	public static double pull(double distance) {
		if (distance >= REACH) {
			return 0;
		}

		double t = Math.min(1, (REACH - distance) / EDGE), ease = t * t * (3 - 2 * t);
		double beyond = Math.max(INNERMOST, distance) - HORIZON;
		return GM / (beyond * beyond) * ease;
	}

	/**
	 * Its pull on something wherever it is in the Nether, this tick, as the layer it is in has slid under it now. Run on
	 * both sides, for what the client moves itself (the local player, blocks it tore up), so that the client's guess at
	 * their path is the server's; does nothing outside the Nether or out of reach.
	 */
	public static void pullHere(Entity entity) {
		pullHere(entity, 1);
	}

	/** The same, over {@code share} of a tick. */
	public static void pullHere(Entity entity, double share) {
		Vector3d here = placeFor(entity);

		if (here != null && Math.abs(entity.getX() - here.x) < REACH && Math.abs(entity.getZ() - here.z) < REACH) {
			pull(entity, here, share);
		}
	}

	/** How far past the horizon along its axis its jets reach: through the band and the floor's or roof's whole depth. */
	private static final double JET_LENGTH = 420;

	/** Whether an entity in {@code layer} (where it is in that layer's map) is in one of its jets, at game time {@code ticks}. */
	public static boolean inJet(Entity entity, Vector3dc hole, NetherLayers.Layer layer, double ticks) {
		Vector3d d = NetherLayers.toSpace(layer, entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ(), ticks, new Vector3d()).sub(hole);
		double along = d.dot(JET_AXIS), reach = JET_RADIUS + entity.getBbWidth() / 2;
		return Math.abs(along) > SHADOW && Math.abs(along) < JET_LENGTH && d.lengthSquared() - along * along < reach * reach;
	}

	/** In a jet (asked for on 2026-12-15): set alight and burnt, hard, every tick in it. */
	public static void scorch(ServerLevel level, Entity entity) {
		if (entity instanceof Player player && (player.isSpectator() || player.isCreative())) {
			return;
		}

		entity.igniteForSeconds(8);
		entity.hurtServer(level, level.damageSources().inFire(), 6);
	}

	/** Its pull on something in the band at {@code (x, y, z)} (in the band's own map), added to {@code velocity}; how far it is. */
	public static double pullOn(Vector3dc place, double x, double y, double z, Vector3d velocity) {
		double dx = place.x() - x, dy = place.y() - y, dz = place.z() - z;
		double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double a = pull(distance);

		if (a > 0 && distance > 1e-6) {
			velocity.add(dx / distance * a, dy / distance * a, dz / distance * a);
		}

		return distance;
	}

	/** Its pull on an entity in the band, this tick. */
	public static void pull(Entity entity, Vector3dc place) {
		pull(entity, place, 1);
	}

	/** Its pull on an entity, over {@code share} of a tick (less where time runs slower). */
	public static void pull(Entity entity, Vector3dc place, double share) {
		Vec3 inside = within(entity.getDeltaMovement(), new Vector3d(place).sub(entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ()), HORIZON);

		if (inside != null) {
			entity.setDeltaMovement(inside);
			return;
		}

		Vector3d v = new Vector3d(entity.getDeltaMovement().x, entity.getDeltaMovement().y, entity.getDeltaMovement().z);
		Vector3d before = new Vector3d(v);
		pullOn(place, entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ(), v);
		v.sub(before).mul(share).add(before);
		entity.setDeltaMovement(new Vec3(v.x, v.y, v.z));
	}

	/**
	 * How fast time runs this close to it, as a share of how fast far off (asked for on 2026-12-15: "time slows down when
	 * you get closer"): {@code (1 - horizon / r)^4}, a horizon's slowing made felt far wider than it would be. A little
	 * slower some 400 blocks off (0.94), 0.78 at 100, 0.63 on the ground straight under it, a third 30 blocks off, and at
	 * least {@code SLOWEST} at its horizon, so that what falls in still goes in. Things there move slower, as seen from
	 * outside: a player paddling in the band (see BandMovement), mobs (they are ticked less often), and the blocks it
	 * tears up, which slow as they near it.
	 */
	public static double timeRate(double distance) {
		if (distance <= HORIZON) {
			return SLOWEST;
		}

		double r = 1 - HORIZON / distance;
		return Math.max(SLOWEST, r * r * r * r);
	}

	/** The least share of time that runs, at its horizon. */
	public static final double SLOWEST = 0.15;

	/** Where it is in the map of the layer an entity is in, now; null outside the Nether. */
	public static @Nullable Vector3d placeFor(Entity entity) {
		if (!NetherLayers.is(entity.level())) {
			return null;
		}

		Vector3dc hole = NetherGateways.of(Universe.layout()).blackHole();
		return NetherLayers.toMap(NetherLayers.layerAt(entity.getZ()), hole.x(), hole.y(), hole.z(), entity.level().getGameTime(), new Vector3d());
	}

	/** How fast time runs where an entity is (1 outside the Nether or out of its reach). */
	public static double timeRate(Entity entity) {
		Vector3d here = placeFor(entity);

		if (here == null || Math.abs(entity.getX() - here.x) > REACH || Math.abs(entity.getZ() - here.z) > REACH) {
			return 1;
		}

		return timeRate(here.distance(entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ()));
	}

	/** How much of a tick each mob near it is owed, run up by its time's rate (see {@link #ticksNow}). */
	private static final Map<Entity, double[]> OWED = new WeakHashMap<>();

	/**
	 * Whether a mob is ticked this tick, on the server: near it, only as often as its time runs (smoothly drawn all the
	 * same, as clients draw mobs between where the server says they are). Players and anything else always are.
	 */
	public static boolean ticksNow(Entity entity) {
		if (!(entity instanceof Mob)) {
			return true;
		}

		double rate = timeRate(entity);
		double[] owed = OWED.computeIfAbsent(entity, e -> new double[] {1});

		if (rate >= 1) {
			owed[0] = 1;
			return true;
		}

		owed[0] += rate;

		if (owed[0] < 1) {
			return false;
		}

		owed[0] -= 1;
		return true;
	}

	/**
	 * Whether it has taken an entity, this tick (along the tick's path: anything fast enough could otherwise go in one
	 * side and out the other between ticks): the living at its singularity (one sees inside, falling, see {@link #within});
	 * anything else, the blocks it tears up and what is thrown in, at its horizon (2026-12-19: they fell on in to the
	 * singularity too, as slowly as time runs there, some twenty seconds, piling up within it, where the most it tears up at
	 * once was spent on them, and it tore the ground up in waves).
	 */
	public static boolean swallows(Entity entity, Vector3dc place) {
		return passedWithin(entity, place, entity instanceof LivingEntity ? SINGULARITY : HORIZON, TELEPORTED);
	}

	/**
	 * Whether an entity's middle came within {@code radius} of a place on its way from where it was at the last tick to
	 * where it is now (a straight line; not if it moved farther than {@code teleported} in the tick, by being moved).
	 */
	public static boolean passedWithin(Entity entity, Vector3dc place, double radius, double teleported) {
		double half = entity.getBbHeight() / 2;
		double x1 = entity.getX(), y1 = entity.getY() + half, z1 = entity.getZ();

		if (place.distance(x1, y1, z1) < radius) {
			return true;
		}

		double dx = x1 - entity.xo, dy = y1 - (entity.yo + half), dz = z1 - entity.zo, length2 = dx * dx + dy * dy + dz * dz;

		if (length2 < 1e-12 || length2 > teleported * teleported) {
			return false;
		}

		double t = Math.clamp(((place.x() - entity.xo) * dx + (place.y() - entity.yo - half) * dy + (place.z() - entity.zo) * dz) / length2, 0, 1);
		return place.distance(entity.xo + t * dx, entity.yo + half + t * dy, entity.zo + t * dz) < radius;
	}

	/** Moved farther than this in a tick (blocks), something was moved there (or crossed between layers), not flying. */
	private static final double TELEPORTED = 300;

	/** Its singularity's reach (blocks): within the horizon one falls on in to it (see {@link #within}), and dies there. */
	public static final double SINGULARITY = 0.05 * HORIZON;
	/** About how many ticks it takes to fall from a horizon to its singularity, whatever the black hole's size. */
	public static final double FALL_TICKS = 100;

	/**
	 * Within a horizon (asked for on 2026-12-17: past the event horizon the view goes on, inside it too, to a singularity
	 * seen only from within): there is no way but in. Its speed in toward the middle is at least, and from far off
	 * fast at most, as much as takes one from the horizon to the singularity in some {@link #FALL_TICKS} (faster the
	 * deeper); nothing goes out; going round it dies away. {@code toward} is from the entity to the middle.
	 * Null outside the horizon.
	 */
	public static @Nullable Vec3 within(Vec3 velocity, Vector3dc toward, double horizon) {
		double r = toward.length();

		if (r >= horizon || r < 1e-9) {
			return null;
		}

		Vec3 in = new Vec3(toward.x() / r, toward.y() / r, toward.z() / r);
		double inward = velocity.dot(in);
		Vec3 round = velocity.subtract(in.scale(inward)).scale(0.85);
		double pace = horizon / FALL_TICKS * (1 + 2 * (1 - r / horizon));
		return round.add(in.scale(Math.min(r, pace)));
	}

	/**
	 * Once a tick in the Nether (Phase 7e, asked for on 2026-12-15): the ground on either side of it, the floor's under
	 * it and the roof's over it, is torn up into it, the more the nearer, and since 2026-12-19 whatever is in the band
	 * near enough (blocks put there; its islands keep clear of it); and its two jets burn down through the floor and
	 * up through the roof where they meet them. The layers slide under it, about a block a second each, so both carve a
	 * path across them. Only where the ground is loaded (where someone is near).
	 */
	public static void tick(ServerLevel level, Vector3dc hole, double ticks) {
		// Each part every EVERY ticks, each on a tick of its own: all on one tick, what they set off (fluids, light,
		// blocks falling) now and then held it up by tens of milliseconds (the performance pass, round 2, 2026-12-19).
		// Each stops after PART_NANOS too; what is left is done the next time.
		int part = (int) Math.floorMod(level.getGameTime(), EVERY);
		long until = System.nanoTime() + PART_NANOS;
		NetherLayers.Layer layer = part % 2 == 0 ? NetherLayers.Layer.FLOOR : NetherLayers.Layer.ROOF;

		if (part < 2) {
			// In each layer's own map, upright, the black hole is over its ground (the roof's turned over, its ground faces it).
			Vector3d over = NetherLayers.toMap(layer, hole.x(), hole.y(), hole.z(), ticks, new Vector3d());
			long start = TEAR_COST.start();
			tear(level, over, until);
			TEAR_COST.stop(start);
		} else {
			long start = BURN_COST.start();
			burn(level, layer, hole, ticks, until);
			BURN_COST.stop(start);
		}

		if (part == 1) {
			long start = BAND_COST.start();
			tearBand(level, NetherLayers.toMap(NetherLayers.Layer.BAND, hole.x(), hole.y(), hole.z(), ticks, new Vector3d()));
			BAND_COST.stop(start);
		}
	}

	/** The most a part of {@link #tick} takes at once (it stops between blocks). */
	private static final long PART_NANOS = 3_000_000L;

	/** Its parts' costs (the performance pass, 2026-12-19; see {@code Costs}): tearing the ground up, the jets burning, the band looked over. */
	private static final Costs.Meter TEAR_COST = Costs.meter("server", "BlackHole tearing the ground"),
			BURN_COST = Costs.meter("server", "BlackHole jets burning"),
			BAND_COST = Costs.meter("server", "BlackHole band looked over");

	/** How far round it, in the band, blocks can be torn up: where its pull is {@link #TEAR_FROM}. */
	private static final double BAND_TEAR = HORIZON + Math.sqrt(GM / TEAR_FROM);
	/** How many of the band's chunk columns round it are looked over each time, in turn. */
	private static final int BAND_COLUMNS = 24;
	/** Which of them is looked over next. */
	private static int bandTurn;

	/**
	 * Blocks in the band round it torn up toward it, each with a chance by how hard it pulls there, from the outside of
	 * whatever they make in: its chunk columns within {@link #BAND_TEAR} looked over a few at a time, in turn (they are
	 * nearly all empty, which is quickly seen), so that a block put there is soon found, however lone.
	 */
	private static void tearBand(ServerLevel level, Vector3d hole) {
		double room = 1 - FLYING.size() / (double) MOST_FLYING;

		if (room <= 0) {
			return;
		}

		int reach = (int) Math.ceil(BAND_TEAR);
		int fromX = Math.floorDiv((int) Math.floor(hole.x) - reach, 16), toX = Math.floorDiv((int) Math.floor(hole.x) + reach, 16);
		int fromZ = Math.floorDiv((int) Math.floor(hole.z) - reach, 16), toZ = Math.floorDiv((int) Math.floor(hole.z) + reach, 16);
		int across = toX - fromX + 1, columns = across * (toZ - fromZ + 1);
		RandomSource random = level.getRandom();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (int n = 0; n < Math.min(BAND_COLUMNS, columns); n++) {
			bandTurn = Math.floorMod(bandTurn + 1, columns);
			int cx = fromX + bandTurn % across, cz = fromZ + bandTurn / across;
			double nx = Math.clamp(hole.x, cx * 16, cx * 16 + 16), nz = Math.clamp(hole.z, cz * 16, cz * 16 + 16);

			if (Math.hypot(nx - hole.x, nz - hole.z) > BAND_TEAR) {
				continue;
			}

			LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);

			if (chunk == null) {
				continue;
			}

			LevelChunkSection[] sections = chunk.getSections();

			for (int s = 0; s < sections.length; s++) {
				if (sections[s].hasOnlyAir()) {
					continue;
				}

				int baseY = chunk.getSectionYFromSectionIndex(s) << 4;

				if (Math.abs(Math.clamp(hole.y, baseY, baseY + 16) - hole.y) > BAND_TEAR) {
					continue;
				}

				for (int i = 0; i < 4096; i++) {
					BlockState state = sections[s].getBlockState(i & 15, i >> 8, (i >> 4) & 15);

					if (state.isAir()) {
						continue;
					}

					pos.set(cx * 16 + (i & 15), baseY + (i >> 8), cz * 16 + ((i >> 4) & 15));
					double distance = hole.distance(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
					double chance = (pull(distance) - TEAR_FROM) / (TEAR_SURE - TEAR_FROM);

					if (chance <= 0 || random.nextDouble() >= chance * Math.min(1, 4 * room) || !exposed(level, pos) || !tearable(level, pos, state)) {
						continue;
					}

					lift(level, pos, state, hole);
				}
			}
		}
	}

	/** Whether a block has air on some side of it: what is torn up goes from the outside in. */
	private static boolean exposed(ServerLevel level, BlockPos pos) {
		for (Direction side : Direction.values()) {
			if (level.getBlockState(pos.relative(side)).isAir()) {
				return true;
			}
		}

		return false;
	}

	/** A block torn up: lifted off toward it, its pull doing the rest (see NetherService), gone at its horizon. */
	private static void lift(ServerLevel level, BlockPos pos, BlockState state, Vector3dc toward) {
		FallingBlockEntity torn = FallingBlockEntity.fall(level, pos.immutable(), state);
		torn.setNoGravity(true);
		torn.disableDrop();
		Vector3d way = new Vector3d(toward).sub(torn.getX(), torn.getY(), torn.getZ()).normalize(0.08);
		torn.setDeltaMovement(way.x, way.y, way.z);
		FLYING.add(torn);
	}

	/** Blocks off the top of the ground round the place under it, torn up toward it, each with a chance by how hard it pulls there. */
	private static void tear(ServerLevel level, Vector3d over, long until) {
		RandomSource random = level.getRandom();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		FLYING.removeIf(Entity::isRemoved);

		// Fewer as more are on their way, smoothly, up to the most there may be (never reached as it feeds, see MOST_FLYING).
		double room = 1 - FLYING.size() / (double) MOST_FLYING;

		for (int i = 0; i < TEAR_TRIES && room > 0 && System.nanoTime() < until; i++) {
			double angle = random.nextDouble() * 2 * Math.PI, r = TEAR_RADIUS * Math.sqrt(random.nextDouble());
			pos.set(over.x + Math.cos(angle) * r, 0, over.z + Math.sin(angle) * r);

			if (!ThereNow.is(level, pos)) {
				continue;
			}

			pos.setY(level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) - 1);
			BlockState state = level.getBlockState(pos);

			if (pos.getY() >= NetherLayers.FLOOR_TOP || !tearable(level, pos, state)) {
				continue;
			}

			double distance = over.distance(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
			double chance = (pull(distance) - TEAR_FROM) / (TEAR_SURE - TEAR_FROM);

			if (random.nextDouble() >= chance * Math.min(1, 4 * room)) {
				continue;
			}

			lift(level, pos, state, over);
		}
	}

	/**
	 * Blocks it has torn up still on their way to it, and the most there may be at once, a guard for the server: with real
	 * gravity (2026-12-16) what is torn up swings round it before it falls in. Gone at its horizon (2026-12-19), they are
	 * far fewer than this as it feeds; only past three quarters of it does it tear up fewer, easing off to none, so that it
	 * never stops and starts.
	 */
	private static final Set<Entity> FLYING = Collections.newSetFromMap(new WeakHashMap<>());
	private static final int MOST_FLYING = 1600;

	/** For tests: how many blocks it has torn up are on their way to it. */
	public static int flying() {
		FLYING.removeIf(Entity::isRemoved);
		return FLYING.size();
	}

	private static boolean tearable(ServerLevel level, BlockPos pos, BlockState state) {
		float hardness = state.getDestroySpeed(level, pos);
		return !state.isAir() && state.getFluidState().isEmpty() && !state.hasBlockEntity() && hardness >= 0 && hardness <= HARDEST;
	}

	/** Each jet, through the ground it meets: everything but bedrock along it burnt away, set alight round its edge; fluids left to flow in. */
	private static void burn(ServerLevel level, NetherLayers.Layer layer, Vector3dc hole, double ticks, long until) {
		// Down into the floor, up into the roof, from where the jet leaves the band to the far side of the layer's ground.
		double way = layer == NetherLayers.Layer.FLOOR ? -1 : 1;
		Vector3d axis = new Vector3d(JET_AXIS).mul(way);
		double edge = layer == NetherLayers.Layer.FLOOR ? NetherLayers.FLOOR_TOP : NetherLayers.ROOF_BOTTOM;
		double from = (edge - hole.y()) / axis.y, to = from + NetherLayers.FLOOR_TOP / Math.abs(axis.y);
		Vector3d across1 = new Vector3d(1, 0, 0), across2 = new Vector3d(axis).cross(across1).normalize();
		Vector3d at = new Vector3d(), map = new Vector3d();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		RandomSource random = level.getRandom();
		int r = (int) Math.ceil(JET_RADIUS);
		boolean surfaced = false;

		for (double t = from; t <= to; t += 0.7) {
			at.set(axis).mul(t).add(hole);
			NetherLayers.toMap(layer, at.x, at.y, at.z, ticks, map);

			if (map.y < level.getMinY() || map.y >= NetherLayers.FLOOR_TOP) {
				continue;
			}

			pos.set(map.x, map.y, map.z);

			if (!ThereNow.is(level, pos) || System.nanoTime() > until) {
				return;
			}

			for (int a = -r; a <= r; a++) {
				for (int b = -r; b <= r; b++) {
					if (a * a + b * b > JET_RADIUS * JET_RADIUS) {
						continue;
					}

					// Across the jet, in the layer's map (the roof's turned: y and z reversed, x the same).
					double ox = across1.x * a + across2.x * b, oy = across1.y * a + across2.y * b, oz = across1.z * a + across2.z * b;

					if (layer == NetherLayers.Layer.ROOF) {
						oy = -oy;
						oz = -oz;
					}

					pos.set(map.x + ox, map.y + oy, map.z + oz);
					BlockState state = level.getBlockState(pos);

					if (state.isAir() || !state.getFluidState().isEmpty() || state.getDestroySpeed(level, pos) < 0) {
						continue;
					}

					level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);

					// Where it first meets the ground, its edge set alight now and then.
					if (!surfaced && random.nextInt(3) == 0) {
						surfaced = true;
						alight(level, pos.immutable(), random);
					}
				}
			}
		}
	}

	/** A fire on the ground near a burnt place, if there is room for one. */
	private static void alight(ServerLevel level, BlockPos near, RandomSource random) {
		int r = (int) Math.ceil(JET_RADIUS) + 2;
		BlockPos pos = near.offset(random.nextInt(2 * r + 1) - r, 2, random.nextInt(2 * r + 1) - r);

		for (int down = 0; down < 6; down++, pos = pos.below()) {
			if (level.getBlockState(pos).isAir() && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
				level.setBlock(pos, BaseFireBlock.getState(level, pos), Block.UPDATE_ALL);
				return;
			}
		}
	}

	/** Past the horizon: the living die, whatever protects them; anything else is gone. */
	public static void swallow(ServerLevel level, Entity entity) {
		if (entity instanceof Player player && player.isSpectator() || entity.level() != level) {
			return;
		}

		if (entity instanceof LivingEntity living) {
			if (living.isAlive()) {
				if (living instanceof ServerPlayer player) {
					Milestones.reach(player, Milestone.BLACK_HOLE);
				}

				living.hurtServer(level, new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DAMAGE)), Float.MAX_VALUE);

				if (living.isAlive()) {
					living.kill(level);
				}
			}
		} else {
			entity.discard();
		}
	}
}
