package dev.outercraft.advancement;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket.PositionedAdvancement;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;

/**
 * The game's own advancements where they would lead a player astray in an OuterCraft world. (Its files are left as they are: they
 * are every other world's too, and other mods' and packs' to change.)
 */
public final class GamesAdvancements {
	/** "Build, light and enter a Nether Portal", where none lights: the way is through a star. */
	private static final Identifier ENTER_THE_NETHER = Identifier.withDefaultNamespace("story/enter_the_nether");
	/** For entering a stronghold, where there are none: Eyes of Ender lead to the portal in Cradle's moon. */
	private static final Identifier FOLLOW_ENDER_EYE = Identifier.withDefaultNamespace("story/follow_ender_eye");

	private GamesAdvancements() {
	}

	/** A player has found the End portal's frame: they have done what the game gives an advancement for finding a stronghold. */
	static void foundTheEndPortal(ServerPlayer player) {
		AdvancementHolder holder = player.level().getServer().getAdvancements().get(FOLLOW_ENDER_EYE);

		if (holder != null) {
			PlayerAdvancements advancements = player.getAdvancements();
			List<String> left = new ArrayList<>();
			advancements.getOrStartProgress(holder).getRemainingCriteria().forEach(left::add);
			left.forEach(criterion -> advancements.award(holder, criterion));
		}
	}

	/** Advancements as a player is told of them: in an OuterCraft world, the way to the Nether that there is. */
	public static List<PositionedAdvancement> asTold(MinecraftServer server, List<PositionedAdvancement> added) {
		if (!InOuterCraftWorld.is(server)) {
			return added;
		}

		return added.stream().map(one -> one.advancement().id().equals(ENTER_THE_NETHER)
				? new PositionedAdvancement(described(one.advancement(), Component.translatable("outercraft.advancement.enter_the_nether")), one.x(), one.y()) : one).toList();
	}

	/** An advancement with another description, all else as it is. */
	private static AdvancementHolder described(AdvancementHolder holder, Component description) {
		Advancement own = holder.value();
		Optional<DisplayInfo> display = own.display().map(d -> new DisplayInfo(d.icon(), d.title(), description, d.background(), d.type(), d.showToast(), d.announceToChat(), d.hidden()));
		return new AdvancementHolder(holder.id(), new Advancement(own.parent(), display, own.rewards(), own.criteria(), own.requirements(), own.sendsTelemetryEvent()));
	}
}
