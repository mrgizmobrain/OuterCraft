package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;

import dev.outercraft.client.settings.SettingsScreen;

/** A button to OuterCraft's own settings, under the game's own in Options: as wide as two of them. */
@Mixin(OptionsScreen.class)
abstract class OptionsScreenMixin extends Screen {
	@Shadow
	@Final
	private Options options;

	private OptionsScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToContents(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"))
	private void outercraft$addSettings(CallbackInfo info, @Local GridLayout.RowHelper grid) {
		grid.addChild(Button.builder(Component.translatable("outercraft.settings.button"), button -> minecraft.gui.setScreen(new SettingsScreen(this, options)))
				.width(2 * Button.DEFAULT_WIDTH + 8).build(), 2);
	}
}
