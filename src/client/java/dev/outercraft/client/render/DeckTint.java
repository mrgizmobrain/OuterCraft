package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.CuboidFace;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.client.resources.model.cuboid.CuboidModelElement;
import net.minecraft.client.resources.model.cuboid.UnbakedCuboidGeometry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.worldgen.WorldLook;

/**
 * A gas giant's deck of cloud in the color the giant has from afar ({@link WorldLook#cloud}). It is made of the game's powder snow, which
 * has no tint of its own: it was white near by, with a line where the loaded chunks ended and the far ground went on in brown (until
 * 2026-12-24). Its model is given a tint as it is loaded, whichever resource pack's it is, and everywhere else that tint is white.
 */
public final class DeckTint implements BlockTintSource {
	private static final Identifier MODEL = Identifier.withDefaultNamespace("block/powder_snow");

	private DeckTint() {
	}

	public static void init() {
		BlockColorRegistry.register(List.of(new DeckTint()), Blocks.POWDER_SNOW);
		ModelLoadingPlugin.register(plugin -> plugin.modifyModelOnLoad().register((model, context) -> context.id().equals(MODEL) ? tintable(model) : model));
	}

	@Override
	public int color(BlockState state) {
		return -1;
	}

	@Override
	public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
		WorldLook look = PlanetTints.lookAt(pos.getX(), pos.getZ());
		return look == null ? -1 : 0xFF000000 | look.cloud(0xFFFFFF);
	}

	@Override
	public int colorAsTerrainParticle(BlockState state, BlockAndTintGetter level, BlockPos pos) {
		return colorInWorld(state, level, pos);
	}

	/** A model with every face that has no tint given the block's first. */
	private static UnbakedModel tintable(UnbakedModel model) {
		if (!(model instanceof CuboidModel cuboid) || !(cuboid.geometry() instanceof UnbakedCuboidGeometry geometry)) {
			return model;
		}

		List<CuboidModelElement> elements = new ArrayList<>();

		for (CuboidModelElement element : geometry.elements()) {
			Map<Direction, CuboidFace> faces = new EnumMap<>(Direction.class);
			element.faces().forEach((side, face) -> faces.put(side, face.tintIndex() != CuboidFace.NO_TINT ? face
					: new CuboidFace(face.cullForDirection(), 0, face.texture(), face.uvs(), face.rotation())));
			elements.add(new CuboidModelElement(element.from(), element.to(), faces, element.rotation(), element.shadeDirectionOverride(), element.lightEmission()));
		}

		return new CuboidModel(new UnbakedCuboidGeometry(elements), cuboid.guiLight(), cuboid.ambientOcclusion(), cuboid.transforms(), cuboid.textureSlots(), cuboid.parent());
	}
}
