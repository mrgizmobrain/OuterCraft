package dev.outercraft.block;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import dev.outercraft.OuterCraft;
import dev.outercraft.environment.Flames;

/**
 * Torches and lanterns gone out for want of air ({@link Flames}). Set down in a vacuum, a torch or
 * lantern goes out at once, as a burnt-out redstone torch does, and stays where it was put, dark: a
 * stub of stick with a charred tip, or a lantern with no flame in it. Broken, it gives back the torch or
 * lantern it was; struck with flint and steel or a fire charge where there is air, it lights again.
 * Each remembers which kind it was ({@link TorchKind}, {@link LanternKind}).
 */
public final class BurntOut {
	/** Which torch a burnt-out one was. */
	public enum TorchKind implements StringRepresentable {
		TORCH("torch", "wall_torch"), SOUL_TORCH("soul_torch", "soul_wall_torch"), COPPER_TORCH("copper_torch", "copper_wall_torch");

		private final String standing, wall;

		TorchKind(String standing, String wall) {
			this.standing = standing;
			this.wall = wall;
		}

		@Override
		public String getSerializedName() {
			return standing;
		}

		/** The lit torch, standing. */
		public Block standing() {
			return vanilla(standing);
		}

		/** The lit torch, on a wall. */
		public Block wall() {
			return vanilla(wall);
		}
	}

	/** Which lantern a burnt-out one was. */
	public enum LanternKind implements StringRepresentable {
		LANTERN, SOUL_LANTERN, COPPER_LANTERN, EXPOSED_COPPER_LANTERN, WEATHERED_COPPER_LANTERN, OXIDIZED_COPPER_LANTERN, WAXED_COPPER_LANTERN,
		WAXED_EXPOSED_COPPER_LANTERN, WAXED_WEATHERED_COPPER_LANTERN, WAXED_OXIDIZED_COPPER_LANTERN;

		@Override
		public String getSerializedName() {
			return name().toLowerCase(Locale.ROOT);
		}

		/** The lit lantern. */
		public Block lit() {
			return vanilla(getSerializedName());
		}
	}

	public static final EnumProperty<TorchKind> TORCH_KIND = EnumProperty.create("kind", TorchKind.class);
	public static final EnumProperty<LanternKind> LANTERN_KIND = EnumProperty.create("kind", LanternKind.class);

	public static final Block TORCH = register("burnt_out_torch", BurntOutTorchBlock::new,
			BlockBehaviour.Properties.of().noCollision().instabreak().sound(SoundType.WOOD).pushReaction(PushReaction.POPPED));
	public static final Block WALL_TORCH = register("burnt_out_wall_torch", BurntOutWallTorchBlock::new,
			BlockBehaviour.Properties.of().noCollision().instabreak().sound(SoundType.WOOD).pushReaction(PushReaction.POPPED));
	public static final Block LANTERN = register("burnt_out_lantern", BurntOutLanternBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.METAL).forceSolidOn()
			.strength(3.5F).sound(SoundType.LANTERN).noOcclusion().pushReaction(PushReaction.POPPED));

	/** The torch or lantern each lit block is, by block. */
	private static final Map<Block, TorchKind> STANDING = new HashMap<>(), WALL = new HashMap<>();
	private static final Map<Block, LanternKind> LANTERNS = new HashMap<>();

	static {
		for (TorchKind kind : TorchKind.values()) {
			STANDING.put(kind.standing(), kind);
			WALL.put(kind.wall(), kind);
		}

		for (LanternKind kind : LanternKind.values()) {
			LANTERNS.put(kind.lit(), kind);
		}
	}

	private BurntOut() {
	}

	private static Block vanilla(String name) {
		return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(name));
	}

	private static Block register(String name, Function<BlockBehaviour.Properties, Block> factory, BlockBehaviour.Properties properties) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, OuterCraft.id(name));
		return Registry.register(BuiltInRegistries.BLOCK, key, factory.apply(properties.setId(key)));
	}

	/** Called once when the mod starts: registers the blocks above. */
	public static void init() {
	}

	/** Whether a block is a torch or lantern that can burn out. */
	public static boolean burnsOut(BlockState state) {
		Block block = state.getBlock();
		return STANDING.containsKey(block) || WALL.containsKey(block) || LANTERNS.containsKey(block);
	}

	/** The burnt-out block a lit torch or lantern becomes, or null for anything else. */
	public static @Nullable BlockState of(BlockState lit) {
		Block block = lit.getBlock();
		TorchKind torch = STANDING.get(block);

		if (torch != null) {
			return TORCH.defaultBlockState().setValue(TORCH_KIND, torch);
		}

		torch = WALL.get(block);

		if (torch != null) {
			return WALL_TORCH.defaultBlockState().setValue(TORCH_KIND, torch).setValue(WallTorchBlock.FACING, lit.getValue(WallTorchBlock.FACING));
		}

		LanternKind lantern = LANTERNS.get(block);
		return lantern == null ? null
				: LANTERN.defaultBlockState().setValue(LANTERN_KIND, lantern).setValue(LanternBlock.HANGING, lit.getValue(LanternBlock.HANGING))
						.setValue(LanternBlock.WATERLOGGED, lit.getValue(LanternBlock.WATERLOGGED));
	}

	/** The lit torch or lantern a burnt-out one was, or null for anything else. */
	public static @Nullable BlockState lit(BlockState burnt) {
		if (burnt.is(TORCH)) {
			return burnt.getValue(TORCH_KIND).standing().defaultBlockState();
		}

		if (burnt.is(WALL_TORCH)) {
			return burnt.getValue(TORCH_KIND).wall().defaultBlockState().setValue(WallTorchBlock.FACING, burnt.getValue(WallTorchBlock.FACING));
		}

		if (burnt.is(LANTERN)) {
			return burnt.getValue(LANTERN_KIND).lit().defaultBlockState().setValue(LanternBlock.HANGING, burnt.getValue(LanternBlock.HANGING))
					.setValue(LanternBlock.WATERLOGGED, burnt.getValue(LanternBlock.WATERLOGGED));
		}

		return null;
	}

	/** The item a burnt-out torch or lantern gives back: the one it was made from. */
	static ItemStack item(BlockState burnt) {
		BlockState lit = lit(burnt);
		return lit == null ? ItemStack.EMPTY : new ItemStack(burnt.is(WALL_TORCH) ? burnt.getValue(TORCH_KIND).standing() : lit.getBlock());
	}

	/**
	 * Struck with flint and steel or a fire charge where there is air, a burnt-out torch or lantern lights
	 * again; in a vacuum, or with anything else in hand, nothing happens here.
	 */
	static InteractionResult relight(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand) {
		boolean flint = stack.is(Items.FLINT_AND_STEEL), charge = stack.is(Items.FIRE_CHARGE);
		BlockState lit = lit(state);

		if (!flint && !charge || lit == null || Flames.vacuumAt(level, pos)) {
			return InteractionResult.TRY_WITH_EMPTY_HAND;
		}

		level.setBlock(pos, lit, Block.UPDATE_ALL_IMMEDIATE);
		level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
		level.playSound(player, pos, flint ? SoundEvents.FLINTANDSTEEL_USE : SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 1.0F,
				level.getRandom().nextFloat() * 0.4F + 0.8F);

		if (flint) {
			stack.hurtAndBreak(1, player, hand);
		} else {
			stack.consume(1, player);
		}

		return InteractionResult.SUCCESS;
	}
}
