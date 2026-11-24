package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.MonsterRoomFeature;
import net.minecraft.world.level.storage.loot.LootTable;

import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.Dungeons;

/** On planets, about a third of dungeons have a creeper spawner and gunpowder in their chests (see {@link Dungeons}). */
@Mixin(MonsterRoomFeature.class)
abstract class MonsterRoomFeatureMixin {
	@WrapOperation(method = "place", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/feature/MonsterRoomFeature;randomEntityId(Lnet/minecraft/util/RandomSource;)Lnet/minecraft/world/entity/EntityType;"))
	private EntityType<?> outercraft$creepers(MonsterRoomFeature feature, RandomSource random, Operation<EntityType<?>> original,
			@Local(argsOnly = true) WorldGenLevel level, @Local(argsOnly = true) BlockPos origin) {
		EntityType<?> game = original.call(feature, random);
		return creeperRoom(level, origin) ? EntityTypes.CREEPER : game;
	}

	@WrapOperation(method = "place", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/RandomizableContainer;setBlockEntityLootTable(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Lnet/minecraft/resources/ResourceKey;)V"))
	private void outercraft$gunpowder(BlockGetter getter, RandomSource random, BlockPos chest, ResourceKey<LootTable> table, Operation<Void> original,
			@Local(argsOnly = true) WorldGenLevel level, @Local(argsOnly = true) BlockPos origin) {
		original.call(getter, random, chest, creeperRoom(level, origin) ? Dungeons.CREEPER_CHEST : table);
	}

	private static boolean creeperRoom(WorldGenLevel level, BlockPos origin) {
		return UniverseDimension.is(level.getLevel()) && Dungeons.creeper(level.getSeed(), origin.getX(), origin.getY(), origin.getZ());
	}
}
