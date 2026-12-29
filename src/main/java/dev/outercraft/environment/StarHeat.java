package dev.outercraft.environment;

import org.joml.Vector3d;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;

/**
 * The star's heat. It rises from nothing at {@link BodySpec#scorchRadius()} to 1 at the star's
 * surface (1.5 at its center). Anything inside catches fire. Beyond what a creature can bear, the
 * star's fire itself does harm, more the further past. Fire Resistance keeps both off for as long as it
 * lasts (asked for on 2026-12-28; before, it only helped a little). Without it, armor does not stop the
 * star's fire, but Fire Protection raises what can be borne:
 * <ul>
 *   <li>nothing: 0.2 (the outer fringe only);</li>
 *   <li>each level of Fire Protection on worn armor: +0.05 (four pieces of IV: 1, a star's ground).</li>
 * </ul>
 */
public final class StarHeat {
	public static final ResourceKey<DamageType> STARFIRE = ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "starfire"));

	private static final double BARE = 0.2, PER_FIRE_PROTECTION_LEVEL = 0.05;
	/** Faster than this, in blocks a tick, the star burns every tick rather than every half second. */
	private static final double FAST = 4;
	private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

	private StarHeat() {
	}

	/** Heat at a distance from the star's center: 0 at the edge of its reach, 1 at its surface. */
	public static double heat(BodySpec star, double distance) {
		double outer = star.scorchRadius(), surface = star.halfWidth();
		return (outer - distance) / (outer - surface);
	}

	/** How much heat an entity can bear: with Fire Resistance, any. */
	public static double tolerance(Entity entity) {
		if (!(entity instanceof LivingEntity living)) {
			return BARE;
		}

		if (living.hasEffect(MobEffects.FIRE_RESISTANCE)) {
			return Double.POSITIVE_INFINITY;
		}

		double tolerance = BARE;
		Holder<Enchantment> fireProtection = living.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FIRE_PROTECTION);

		for (EquipmentSlot slot : ARMOR) {
			tolerance += PER_FIRE_PROTECTION_LEVEL * EnchantmentHelper.getItemEnchantmentLevel(fireProtection, living.getItemBySlot(slot));
		}

		return tolerance;
	}

	/**
	 * Once a tick for everything in the star's space or on its ground. On its ground (Phase 7d) the heat is
	 * at most the surface's, 1, even in its sea: full Fire Protection IV bears it, and the lava's own burns are
	 * all there is to a short swim.
	 */
	public static void tick(ServerLevel level, Frame frame, Entity entity) {
		BodySpec star = frame.body();
		double distance = frame.transform().plotToBody(new Vector3d(entity.getX(), entity.getY(), entity.getZ()), new Vector3d()).length();
		double heat = frame.isFace() ? Math.min(1, heat(star, distance)) : heat(star, distance);

		if (heat <= 0) {
			return;
		}

		if (!entity.fireImmune()) {
			entity.igniteForTicks(100);
		}

		double tolerance = tolerance(entity);
		long time = level.getGameTime();
		// Burns come every half second, or every tick for something fast enough to pass through in less.
		Vec3 moving = entity instanceof ServerPlayer player ? player.getKnownMovement() : entity.getDeltaMovement();

		if (heat > tolerance && (time % 10 == 0 || moving.lengthSqr() > FAST * FAST)) {
			entity.hurtServer(level, new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(STARFIRE)),
					(float) (2 + 10 * (heat - tolerance)));
		}

		if (entity instanceof ServerPlayer player && time % 20 == 0) {
			long percent = Math.round(heat * 100);
			player.sendOverlayMessage((Double.isInfinite(tolerance) ? Component.translatable("outercraft.heat.safe", star.name(), percent)
					: Component.translatable("outercraft.heat", star.name(), percent, Math.round(tolerance * 100))).withStyle(heat > tolerance ? ChatFormatting.RED : ChatFormatting.GOLD));
		}
	}
}
