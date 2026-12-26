package dev.outercraft.advancement;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.advancements.triggers.SimpleCriterionTrigger;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

/**
 * The advancements' trigger {@code outercraft:milestone}: one for all that OuterCraft's advancements ask for and the game has no
 * trigger for. Each criterion says which {@link Milestone} it is met by:
 *
 * <pre>{@code {"trigger": "outercraft:milestone", "conditions": {"milestone": "space"}}}</pre>
 */
public final class MilestoneTrigger extends SimpleCriterionTrigger<MilestoneTrigger.Instance> {
	static final MilestoneTrigger MILESTONE = new MilestoneTrigger();

	private MilestoneTrigger() {
	}

	@Override
	public Codec<Instance> codec() {
		return Instance.CODEC;
	}

	void trigger(ServerPlayer player, Milestone reached) {
		trigger(player, instance -> instance.milestone == reached);
	}

	/** One criterion's: the milestone, and what else must hold of the player, if anything. */
	public record Instance(Optional<Holder<LootItemCondition>> player, Milestone milestone) implements SimpleCriterionTrigger.SimpleInstance {
		static final Codec<Instance> CODEC = RecordCodecBuilder.create(i -> i.group(
				LootItemCondition.CODEC.optionalFieldOf("player").forGetter(Instance::player),
				Milestone.CODEC.fieldOf("milestone").forGetter(Instance::milestone)
		).apply(i, Instance::new));
	}
}
