package dev.outercraft.item;

import com.mojang.serialization.Codec;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.item.equipment.Equippable;

import dev.outercraft.OuterCraft;
import dev.outercraft.physics.ThrusterPush;

/** OuterCraft's items, the data they carry, and their recipes. */
public final class OuterCraftItems {
	/** Ticks of burn left in a fuel tank (see {@link FuelTank}): a thruster's or a thruster pack's. */
	public static final DataComponentType<Integer> FUEL = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, OuterCraft.id("fuel"),
			DataComponentType.<Integer>builder().persistent(Codec.intRange(0, FuelTank.MOST)).networkSynchronized(ByteBufCodecs.VAR_INT).build());

	/** A thruster's strength, 1 to {@link dev.outercraft.physics.ThrusterPush#MAX_TIER}. */
	public static final DataComponentType<Integer> THRUST = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, OuterCraft.id("thrust"),
			DataComponentType.<Integer>builder().persistent(Codec.intRange(1, ThrusterPush.MAX_TIER)).networkSynchronized(ByteBufCodecs.VAR_INT).build());

	public static final Item THRUSTER = register("thruster", new ThrusterItem(properties("thruster").stacksTo(1).component(FUEL, 0).component(THRUST, 1)
			// No slowing down while it fires, unlike drawing a bow or eating.
			.component(DataComponents.USE_EFFECTS, new UseEffects(true, true, 1.0F))));

	/** Worn in the chest slot, as an elytra is (and, like one, not worn out by being hit); drawn on the wearer's back by the client's {@code ThrusterPackLayer}. */
	public static final Item THRUSTER_PACK = register("thruster_pack", new ThrusterPackItem(properties("thruster_pack").stacksTo(1).component(FUEL, 0)
			.component(DataComponents.EQUIPPABLE, Equippable.builder(EquipmentSlot.CHEST).setEquipSound(SoundEvents.ARMOR_EQUIP_ELYTRA).setDamageOnHurt(false).build())));

	private OuterCraftItems() {
	}

	private static Item.Properties properties(String name) {
		return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, OuterCraft.id(name)));
	}

	private static Item register(String name, Item item) {
		return Registry.register(BuiltInRegistries.ITEM, OuterCraft.id(name), item);
	}

	/** Called once when the mod starts: makes sure everything above is registered, and adds the recipes and creative-menu entries. */
	public static void init() {
		// (It was the Rocket Pack until 2026-12-25: those in worlds from before are this.)
		BuiltInRegistries.ITEM.addAlias(OuterCraft.id("rocket_pack"), OuterCraft.id("thruster_pack"));
		Registry.register(BuiltInRegistries.RECIPE_SERIALIZER, OuterCraft.id("thruster_refuel"), ThrusterRecipes.Refuel.SERIALIZER);
		Registry.register(BuiltInRegistries.RECIPE_SERIALIZER, OuterCraft.id("refuel_in_book"), ThrusterRecipes.InBook.SERIALIZER);
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
				.register(output -> output.insertAfter(Items.FIREWORK_ROCKET, ThrusterItem.full(1), ThrusterItem.full(2), ThrusterItem.full(3), ThrusterItem.full(4), ThrusterPackItem.full()));
	}
}
