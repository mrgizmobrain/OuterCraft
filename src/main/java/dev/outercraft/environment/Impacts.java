package dev.outercraft.environment;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import com.mojang.math.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.OuterCraftSounds;
import dev.outercraft.WorldMemory;
import dev.outercraft.advancement.Milestone;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.CraterField;
import dev.outercraft.worldgen.GroundBlocks;
import dev.outercraft.worldgen.Meteorite;

/**
 * Meteors coming down during play. Now and then (see {@link ImpactRate}) one comes down somewhere
 * round a player standing on a body: on a body with air a fireball trailing smoke and roaring, on an
 * airless one a dark rock catching the sunlight, falling silently. A few seconds later it strikes: a
 * blast that hurts whatever is near, a crater (see {@link CraterField#freshCrater}) lined with melt and
 * ore, rock thrown out round it, and in its middle a small meteorite of the same kind craters bury.
 *
 * <p>Two game rules: {@code outercraft:asteroid_impacts} turns them off; {@code
 * outercraft:impacts_spare_bases} (on by default) keeps them away from where players live (see
 * {@link ImpactSites}). Meteors in flight are not saved: one still falling when the server stops never
 * lands.
 */
public final class Impacts {
	public static final GameRule<Boolean> ASTEROID_IMPACTS = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.MISC)
			.buildAndRegister(OuterCraft.id("asteroid_impacts"));
	public static final GameRule<Boolean> SPARE_BASES = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.MISC)
			.buildAndRegister(OuterCraft.id("impacts_spare_bases"));

	/** Marks the falling rock, so one left over from before a restart is taken away. */
	public static final String TAG = "outercraft.meteor";
	/** The smallest and largest craters' radii, in blocks (6 to 12 across). */
	static final double SMALLEST = 3, LARGEST = 6;
	/** A fall lasts this many ticks, up to the second (4 to 6 seconds). */
	static final int SHORTEST_FALL = 80, LONGEST_FALL = 120;
	/** How fast a meteor comes in, in blocks a tick, and how steeply (radians below the level). */
	static final double SPEED = 1.1, STEEPNESS = Math.toRadians(55);
	/** Sites keep at least this far inside their face's square, so the crater stays on its map. */
	static final int EDGE_MARGIN = (int) (2 * LARGEST) + 8;
	/** How many places round a player are tried before giving up on an impact. */
	static final int TRIES = 12;
	/** Ore in a fresh crater's lining: the chance per block. */
	static final double ORE = 0.06;
	/** Whoever is this near (blocks) as one strikes was near it. */
	private static final double WITNESSED = 128;

	/** For tests: multiplies how often natural impacts come. */
	public static double rateForTests = 1;
	/** For tests: where the last meteor struck (the middle of its crater's floor) and its crater's radius. */
	public static volatile @Nullable BlockPos lastStrike;
	public static volatile double lastRadius;

	private static final List<Fall> FALLS = WorldMemory.ofServer(new ArrayList<>());

	static {
		WorldMemory.ofServer(() -> lastStrike = null);
	}

	/** One meteor on its way down. */
	private static final class Fall {
		final ServerLevel level;
		final BlockPos ground;
		final Vec3 from, to;
		final int ticks;
		final double radius, rock;
		final boolean air;
		final long seed;
		final UUID display;
		int age;

		Fall(ServerLevel level, BlockPos ground, Vec3 from, Vec3 to, int ticks, double radius, double rock, boolean air, long seed, UUID display) {
			this.level = level;
			this.ground = ground;
			this.from = from;
			this.to = to;
			this.ticks = ticks;
			this.radius = radius;
			this.rock = rock;
			this.air = air;
			this.seed = seed;
			this.display = display;
		}

		Vec3 at(double share) {
			return from.lerp(to, share);
		}
	}

	private Impacts() {
	}

	/** Loads the class, which registers the game rules. */
	public static void init() {
	}

	/** Called at the end of every level tick: moves falling meteors, strikes, and now and then starts one. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		for (Iterator<Fall> it = FALLS.iterator(); it.hasNext();) {
			Fall fall = it.next();

			if (fall.level != level) {
				continue;
			}

			if (++fall.age >= fall.ticks) {
				it.remove();
				strike(fall);
			} else {
				fly(fall);
			}
		}

		if (!level.getGameRules().get(ASTEROID_IMPACTS)) {
			return;
		}

		Universe universe = Universe.layout();
		RandomSource random = level.getRandom();

		for (ServerPlayer player : level.players()) {
			if (player.isSpectator()) {
				continue;
			}

			Frame frame = universe.frameAt(player.getX(), player.getY(), player.getZ());

			if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
				continue;
			}

			BodySpec body = frame.body();
			double chance = ImpactRate.perTick(ImpactRate.impactsPerHour(BodyGravity.factor(body), LocalAir.density(body))) * rateForTests;

			if (random.nextDouble() < chance) {
				BlockPos site = pickSite(level, player, random);

				if (site != null) {
					start(level, site, random);
				}
			}
		}
	}

	/** A place for a meteor to come down round a player, or null when none of a few tried will do. */
	public static @Nullable BlockPos pickSite(ServerLevel level, ServerPlayer player, RandomSource random) {
		Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());

		if (frame == null || !frame.isFace()) {
			return null;
		}

		for (int i = 0; i < TRIES; i++) {
			double[] offset = ImpactSites.candidate(random.nextDouble(), random.nextDouble());
			int x = Mth.floor(player.getX() + offset[0]), z = Mth.floor(player.getZ() + offset[1]);

			if (!onFace(frame, x, z)) {
				continue;
			}

			BlockPos ground = ground(level, x, z);

			if (ground != null && siteAllowed(level, ground)) {
				return ground;
			}
		}

		return null;
	}

	/** Whether a block column is well inside its face's square, where a whole crater stays on the face's own map. */
	private static boolean onFace(Frame frame, int x, int z) {
		FaceTransform map = frame.transform();
		int r = frame.body().halfWidth();
		return Math.max(Math.abs(x + 0.5 - map.originX()), Math.abs(z + 0.5 - map.originZ())) < r - EDGE_MARGIN;
	}

	/** The top block of dry, solid ground in a loaded column, or null. */
	public static @Nullable BlockPos ground(ServerLevel level, int x, int z) {
		if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
			return null;
		}

		BlockPos top = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z);
		BlockState state = level.getBlockState(top);
		return top.getY() > level.getMinY() && state.getFluidState().isEmpty() && state.isSolid() ? top : null;
	}

	/**
	 * Whether a meteor may come down here, by {@link ImpactSites}: never near a player, and (sparing
	 * bases) away from beds, respawn points, campfires, lightning rods and lived-in chunks.
	 */
	public static boolean siteAllowed(ServerLevel level, BlockPos site) {
		boolean spareBases = level.getGameRules().get(SPARE_BASES);
		List<ImpactSites.Obstacle> obstacles = new ArrayList<>();

		for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
			if (player.level() == level) {
				obstacles.add(new ImpactSites.Obstacle(ImpactSites.Kind.PLAYER, player.getX(), player.getY(), player.getZ()));
			}

			ServerPlayer.RespawnConfig respawn = player.getRespawnConfig();

			if (spareBases && respawn != null && respawn.respawnData().globalPos().dimension() == level.dimension()) {
				BlockPos at = respawn.respawnData().globalPos().pos();
				obstacles.add(new ImpactSites.Obstacle(ImpactSites.Kind.HOME, at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
			}
		}

		long inhabited = 0;

		if (spareBases) {
			PoiManager pois = level.getPoiManager();
			pois.getInRange(poi -> poi.is(PoiTypes.HOME), site, (int) ImpactSites.FROM_HOMES, PoiManager.Occupancy.ANY)
					.forEach(poi -> obstacles.add(new ImpactSites.Obstacle(ImpactSites.Kind.HOME, poi.getPos().getX() + 0.5, poi.getPos().getY(), poi.getPos().getZ() + 0.5)));
			pois.getInRange(poi -> poi.is(PoiTypes.LIGHTNING_ROD), site, (int) ImpactSites.FROM_FIRES, PoiManager.Occupancy.ANY)
					.forEach(poi -> obstacles.add(new ImpactSites.Obstacle(ImpactSites.Kind.FIRE, poi.getPos().getX() + 0.5, poi.getPos().getY(), poi.getPos().getZ() + 0.5)));
			int reach = (int) ImpactSites.FROM_FIRES;

			for (int cx = (site.getX() - reach) >> 4; cx <= (site.getX() + reach) >> 4; cx++) {
				for (int cz = (site.getZ() - reach) >> 4; cz <= (site.getZ() + reach) >> 4; cz++) {
					LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);

					if (chunk == null) {
						continue;
					}

					for (BlockEntity entity : chunk.getBlockEntities().values()) {
						if (entity instanceof CampfireBlockEntity) {
							BlockPos at = entity.getBlockPos();
							obstacles.add(new ImpactSites.Obstacle(ImpactSites.Kind.FIRE, at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
						}
					}
				}
			}

			LevelChunk chunk = level.getChunkSource().getChunkNow(site.getX() >> 4, site.getZ() >> 4);
			inhabited = chunk == null ? 0 : chunk.getInhabitedTime();
		}

		return ImpactSites.allowed(site.getX() + 0.5, site.getY() + 1, site.getZ() + 0.5, obstacles, inhabited, spareBases);
	}

	/**
	 * Starts a meteor coming down onto the top block of ground {@code ground}, on a body's face. It
	 * comes in from over the middle of the face, so its whole path stays over the face. Returns false
	 * where there is no body's face.
	 */
	public static boolean start(ServerLevel level, BlockPos ground, RandomSource random) {
		Frame frame = Universe.layout().frameAt(ground.getX(), ground.getY(), ground.getZ());

		if (frame == null || !frame.isFace()) {
			return false;
		}

		BodySpec body = frame.body();
		FaceTransform map = frame.transform();
		boolean air = LocalAir.hasAir(body);
		double radius = SMALLEST + random.nextDouble() * (LARGEST - SMALLEST);
		int ticks = SHORTEST_FALL + random.nextInt(LONGEST_FALL - SHORTEST_FALL + 1);
		Vec3 to = Vec3.atBottomCenterOf(ground.above());
		// From over the face's middle (or any way, right at it), never past its edges.
		double tx = map.originX() - to.x, tz = map.originZ() - to.z, toward = Math.hypot(tx, tz);
		double angle = toward < 1 ? random.nextDouble() * 2 * Math.PI : Math.atan2(tz, tx) + (random.nextDouble() - 0.5) * 1.2;
		double length = SPEED * ticks, across = length * Math.cos(STEEPNESS), up = length * Math.sin(STEEPNESS);
		double room = body.halfWidth() - 6;

		for (int i = 0; i < 8 && Math.max(Math.abs(to.x + across * Math.cos(angle) - map.originX()), Math.abs(to.z + across * Math.sin(angle) - map.originZ())) > room; i++) {
			across *= 0.7;
		}

		Vec3 from = to.add(across * Math.cos(angle), up, across * Math.sin(angle));
		double rock = air ? 2.2 + random.nextDouble() : 1.6 + random.nextDouble() * 0.8;
		Display.BlockDisplay display = EntityTypes.BLOCK_DISPLAY.create(level, EntitySpawnReason.EVENT);

		if (display == null) {
			return false;
		}

		display.setBlockState(air ? Blocks.MAGMA_BLOCK.defaultBlockState() : Blocks.BLACKSTONE.defaultBlockState());
		Quaternionf tumble = new Quaternionf().rotateXYZ(random.nextFloat() * 6.3f, random.nextFloat() * 6.3f, random.nextFloat() * 6.3f);
		Vector3f half = new Vector3f((float) -rock / 2);
		display.setTransformation(new Transformation(tumble.transform(half, new Vector3f()), tumble, new Vector3f((float) rock), null));
		display.setPosRotInterpolationDuration(2);

		if (air) {
			// A fireball glows.
			display.setBrightnessOverride(new Brightness(15, 15));
		}

		display.addTag(TAG);
		display.snapTo(from.x, from.y, from.z, 0, 0);
		Fall fall = new Fall(level, ground, from, to, ticks, radius, rock, air, random.nextLong(), display.getUUID());
		// Known before it is added, or loading it would take it away as a stray.
		FALLS.add(fall);
		level.addFreshEntity(display);
		return true;
	}

	/** One tick of a meteor's fall: the rock moves on, trailing fire and smoke through air, glinting where there is none. */
	private static void fly(Fall fall) {
		ServerLevel level = fall.level;
		double share = fall.age / (double) fall.ticks;
		Vec3 at = fall.at(share), behind = fall.at(Math.max(0, share - 0.03));

		if (level.getEntity(fall.display) instanceof Display.BlockDisplay display) {
			display.teleportTo(at.x, at.y, at.z);
		}

		if (fall.air) {
			level.sendParticles(ParticleTypes.FLAME, true, true, at.x, at.y, at.z, 8, fall.rock * 0.3, fall.rock * 0.3, fall.rock * 0.3, 0.02);
			level.sendParticles(ParticleTypes.LARGE_SMOKE, true, true, behind.x, behind.y, behind.z, 4, fall.rock * 0.4, fall.rock * 0.4, fall.rock * 0.4, 0.01);

			if (fall.age % 3 == 0) {
				level.sendParticles(ParticleTypes.LAVA, true, true, at.x, at.y, at.z, 1, 0.3, 0.3, 0.3, 0);
			}

			if (fall.age % 20 == 1) {
				level.playSound(null, at.x, at.y, at.z, OuterCraftSounds.METEOR_ROAR, SoundSource.AMBIENT, 6, 0.85f + level.getRandom().nextFloat() * 0.2f);
			}
		} else if (fall.age % 2 == 0) {
			// Sunlight glinting off it: the only sign of it in a black sky.
			level.sendParticles(ParticleTypes.END_ROD, true, true, at.x, at.y, at.z, 1, fall.rock * 0.3, fall.rock * 0.3, fall.rock * 0.3, 0);
		}
	}

	/** The meteor strikes: a blast, a crater lined with melt and ore, rock thrown out, and the meteorite in the middle. */
	private static void strike(Fall fall) {
		ServerLevel level = fall.level;
		Entity display = level.getEntity(fall.display);

		if (display != null) {
			display.discard();
		}

		RandomSource random = RandomSource.create(fall.seed);
		BlockPos ground = fall.ground;
		double radius = fall.radius;
		int reach = (int) Math.ceil(CraterField.EJECTA * radius);
		Block[] ejecta = fall.air ? new Block[] {Blocks.COARSE_DIRT, Blocks.GRAVEL, Blocks.COBBLESTONE} : new Block[] {Blocks.GRAVEL, Blocks.TUFF};
		int floor = ground.getY();

		// Dig the crater column by column, from the ground as it is now.
		for (int dx = -reach; dx <= reach; dx++) {
			for (int dz = -reach; dz <= reach; dz++) {
				double x = Math.hypot(dx, dz) / radius;

				if (x >= CraterField.EJECTA) {
					continue;
				}

				BlockPos column = ground(level, ground.getX() + dx, ground.getZ() + dz);

				if (column == null) {
					continue;
				}

				int top = column.getY(), change = (int) Math.round(CraterField.freshCrater(x, radius)), newTop = top + change;

				if (change < 0) {
					// Blown away, and whatever stood on it.
					for (int y = newTop + 1; y <= top + 12; y++) {
						BlockPos at = column.atY(y);

						if (!level.getBlockState(at).isAir()) {
							level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
						}
					}
				} else {
					for (int y = top + 1; y <= newTop; y++) {
						level.setBlock(column.atY(y), ejecta[random.nextInt(ejecta.length)].defaultBlockState(), Block.UPDATE_ALL);
					}
				}

				// The floor is lined with melt, with ore in it.
				if (x < 0.75) {
					for (int y = newTop - 1; y <= newTop; y++) {
						if (y < newTop && random.nextFloat() < 0.5f) {
							continue;
						}

						level.setBlock(column.atY(y), lining(random, fall.air, Meteorite.kind(fall.seed)), Block.UPDATE_ALL);
					}
				}

				if (dx == 0 && dz == 0) {
					floor = newTop;
				}
			}
		}

		// The meteorite, mostly buried in the middle of the floor.
		double size = 1.3 + 0.15 * radius;
		Vec3 middle = new Vec3(ground.getX() + 0.5, floor + 1 - 0.4 * size, ground.getZ() + 0.5);
		int extent = (int) Math.ceil(size * 1.2);

		for (int dx = -extent; dx <= extent; dx++) {
			for (int dy = -extent; dy <= extent; dy++) {
				for (int dz = -extent; dz <= extent; dz++) {
					BlockPos at = BlockPos.containing(middle.x + dx, middle.y + dy, middle.z + dz);
					Meteorite.Material m = Meteorite.at(at.getX() + 0.5 - middle.x, at.getY() + 0.5 - middle.y, at.getZ() + 0.5 - middle.z, size, fall.seed, at.getX(), at.getY(),
							at.getZ(), false);

					if (m != null) {
						level.setBlock(at, GroundBlocks.meteorite(m), Block.UPDATE_ALL);
					}
				}
			}
		}

		// The blast hurts and throws whatever is near (but the crater is already dug), and the boom.
		Vec3 blast = new Vec3(ground.getX() + 0.5, floor + 1.5, ground.getZ() + 0.5);
		level.explode(null, blast.x, blast.y, blast.z, (float) (1.5 + 0.6 * radius), Level.ExplosionInteraction.NONE);
		level.playSound(null, blast.x, blast.y, blast.z, OuterCraftSounds.METEOR_IMPACT, SoundSource.AMBIENT, 4, 0.9f + random.nextFloat() * 0.2f);

		// Rock thrown out, landing round the crater.
		for (int i = 0; i < 3 + (int) radius; i++) {
			double angle = random.nextDouble() * 2 * Math.PI, out = 0.25 + random.nextDouble() * 0.3;
			BlockPos from = BlockPos.containing(blast.x + Math.cos(angle), floor + 2 + i % 3, blast.z + Math.sin(angle));

			if (level.getBlockState(from).isAir()) {
				FallingBlockEntity thrown = FallingBlockEntity.fall(level, from, ejecta[random.nextInt(ejecta.length)].defaultBlockState());
				thrown.dropItem = false;
				thrown.setDeltaMovement(out * Math.cos(angle), 0.35 + random.nextDouble() * 0.4, out * Math.sin(angle));
			}
		}

		// Dust, or smoke where there is air.
		level.sendParticles(fall.air ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF, true, true, blast.x, blast.y, blast.z, 40, radius * 0.6, 1.5, radius * 0.6, 0.03);
		lastStrike = new BlockPos(ground.getX(), floor, ground.getZ());
		lastRadius = radius;

		for (ServerPlayer player : level.players()) {
			if (!player.isSpectator() && player.distanceToSqr(blast) < WITNESSED * WITNESSED) {
				Milestones.reach(player, Milestone.METEOR_STRIKE);
			}
		}

		OuterCraft.LOGGER.info("A meteor struck at {} (crater {} blocks across)", lastStrike, Math.round(2 * radius));
	}

	/**
	 * A block of a fresh crater's lining: melt (with magma where there is air), now and then ore of the meteorite's one
	 * kind (2026-12-21: "an iron meteor or a copper crater"), a coal one's with a diamond now and then.
	 */
	private static BlockState lining(RandomSource random, boolean air, Meteorite.Kind kind) {
		if (random.nextDouble() < ORE) {
			return (switch (kind) {
				case IRON -> Blocks.IRON_ORE;
				case COPPER -> Blocks.COPPER_ORE;
				case GOLD -> Blocks.GOLD_ORE;
				case COAL -> random.nextDouble() < 0.05 ? Blocks.DIAMOND_ORE : Blocks.COAL_ORE;
			}).defaultBlockState();
		}

		double roll = random.nextDouble();
		return (roll < 0.5 ? Blocks.BLACKSTONE : roll < (air ? 0.8 : 1) ? Blocks.SMOOTH_BASALT : Blocks.MAGMA_BLOCK).defaultBlockState();
	}

	/** How many meteors are falling now. */
	public static int falling() {
		return FALLS.size();
	}

	/** A meteor's rock loaded after its fall ended (or the server restarted) is gone. */
	public static void onLoad(Entity entity, ServerLevel level) {
		if (entity.entityTags().contains(TAG) && FALLS.stream().noneMatch(fall -> fall.display.equals(entity.getUUID()))) {
			entity.discard();
		}
	}
}
