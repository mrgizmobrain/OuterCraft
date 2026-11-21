package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.mojang.blaze3d.audio.Channel;

/** The OpenAL source behind a playing sound, so a filter can be put on it. */
@Mixin(Channel.class)
public interface ChannelAccessor {
	@Accessor("source")
	int outercraft$source();
}
