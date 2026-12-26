package dev.outercraft.advancement;

import com.mojang.serialization.MapCodec;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

import dev.outercraft.universe.UniverseDimension;

/**
 * The condition {@code outercraft:in_outercraft_world}: met in a world of the OuterCraft type, anywhere in it. OuterCraft's
 * advancements for having an item ask for it of the player, as with the mod installed the item can be had in any other world
 * too, where what they say of space and the Nether is not so.
 */
public record InOuterCraftWorld() implements LootItemCondition {
	static final MapCodec<InOuterCraftWorld> CODEC = MapCodec.unit(new InOuterCraftWorld());

	/** Whether a server's world is one. */
	static boolean is(MinecraftServer server) {
		return UniverseDimension.is(server.overworld());
	}

	@Override
	public MapCodec<InOuterCraftWorld> codec() {
		return CODEC;
	}

	@Override
	public boolean test(LootContext context) {
		return is(context.getLevel().getServer());
	}
}
