package dev.outercraft.client.mixin;

import java.io.IOException;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;

import dev.outercraft.client.render.seam.TerrainLightPatch;

/** The terrain vertex shaders (the game's and Sodium's, which it loads too) changed as they are read (see {@link TerrainLightPatch}). */
@Mixin(ShaderManager.class)
abstract class ShaderManagerMixin {
	@WrapOperation(method = "loadShader", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/resources/Resource;readAllAsString()Ljava/lang/String;"))
	private static String outercraft$lightOverEdges(Resource resource, Operation<String> original, @Local(argsOnly = true) Identifier location) throws IOException {
		return TerrainLightPatch.patch(location, original.call(resource));
	}
}
