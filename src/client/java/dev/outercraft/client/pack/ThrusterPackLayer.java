package dev.outercraft.client.pack;

import com.mojang.blaze3d.vertex.PoseStack;

import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.Unit;

import dev.outercraft.OuterCraft;
import dev.outercraft.pack.Engines;

/**
 * A worn Thruster Pack, on its wearer's back: two tanks on a leather satchel, strapped over the shoulders, and while it fires
 * a flame from each nozzle, blown the opposite way to the push. Drawn on whatever is shaped like a person (players, armor
 * stands, monsters that have picked one up); no cape is drawn under it.
 */
public final class ThrusterPackLayer<S extends HumanoidRenderState, M extends HumanoidModel<S>> extends RenderLayer<S, M> {
	/** Set for whatever wears one: the engines it fires (see {@link Engines#firing}). */
	public static final RenderStateDataKey<Integer> WORN = RenderStateDataKey.create(() -> "outercraft:thruster_pack");

	private static final ModelLayerLocation PACK = new ModelLayerLocation(OuterCraft.id("thruster_pack"), "main"), FLAMES = new ModelLayerLocation(OuterCraft.id("thruster_pack"), "flames");
	private static final Identifier TEXTURE = OuterCraft.id("textures/entity/thruster_pack.png");

	private final Model.Simple pack;
	private final Flames flames;

	private ThrusterPackLayer(RenderLayerParent<S, M> renderer, EntityModelSet models) {
		super(renderer);
		this.pack = new Model.Simple(models.bakeLayer(PACK), RenderTypes::entityCutout);
		this.flames = new Flames(models.bakeLayer(FLAMES));
	}

	/** Called once when the client starts. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	public static void init() {
		ModelLayerRegistry.registerModelLayer(PACK, ThrusterPackLayer::packShape);
		ModelLayerRegistry.registerModelLayer(FLAMES, Flames::shape);
		LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
			if (renderer.getModel() instanceof HumanoidModel<?>) {
				helper.register(new ThrusterPackLayer((RenderLayerParent) renderer, context.getModelSet()));
			}
		});
		LivingEntityFeatureRenderEvents.ALLOW_CAPE_RENDER.register(state -> state.getData(WORN) == null);
	}

	/** The pack, in the sixteenths of a block that models are made in, on a body 8 wide, 12 tall and 4 deep: its back is at z 2, its neck at y 0. */
	private static LayerDefinition packShape() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition root = mesh.getRoot();
		root.addOrReplaceChild("satchel", CubeListBuilder.create().texOffs(0, 0).addBox(-2, 1.5f, 2.3f, 4, 8, 3), PartPose.ZERO);
		// A belt, and a strap over each shoulder down to it, a little off the body.
		CubeDeformation off = new CubeDeformation(0.35f);
		root.addOrReplaceChild("belt", CubeListBuilder.create().texOffs(26, 9).addBox(-4, 9, -2, 8, 1, 4, off), PartPose.ZERO);

		for (int side : new int[]{-1, 1}) {
			root.addOrReplaceChild(side < 0 ? "right_strap" : "left_strap", CubeListBuilder.create()
					.texOffs(38, 0).addBox(-0.5f, 0, -2, 1, 9, 0, off)
					.texOffs(42, 0).addBox(-0.5f, 0, -2, 1, 0, 4, off), PartPose.offset(3 * side, 0, 0));
			root.addOrReplaceChild(side < 0 ? "right_tank" : "left_tank", CubeListBuilder.create().mirror(side < 0)
					.texOffs(14, 0).addBox(-1.5f, 0, -1.5f, 3, 10, 3)
					.texOffs(26, 0).addBox(-0.5f, -1, -0.5f, 1, 1, 1)
					.texOffs(26, 2).addBox(-1, 10, -1, 2, 1, 2)
					.texOffs(26, 5).addBox(-1.5f, 11, -1.5f, 3, 1, 3, new CubeDeformation(0.2f)), PartPose.offset(3.5f * side, 0.5f, 4.2f));
		}

		return LayerDefinition.create(mesh, 64, 32);
	}

	@Override
	public void submit(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords, S state, float yRot, float xRot) {
		Integer engines = state.getData(WORN);

		if (engines == null || state.isInvisible || state.isBaby) {
			return;
		}

		poseStack.pushPose();
		M wearer = getParentModel();
		wearer.root().translateAndRotate(poseStack);
		wearer.body.translateAndRotate(poseStack);
		collector.submitModel(pack, Unit.INSTANCE, poseStack, RenderTypes.entityCutout(TEXTURE), lightCoords, LivingEntityRenderer.getOverlayCoords(state, 0), state.outlineColor);

		if ((engines & (Engines.PACK | Engines.HOVER)) != 0) {
			collector.submitModel(flames, new Firing(engines, state.ageInTicks), poseStack, RenderTypes.entityTranslucentEmissive(TEXTURE), LightCoordsUtil.FULL_BRIGHT,
					OverlayTexture.NO_OVERLAY, 0);
		}

		poseStack.popPose();
	}

	/** The engines being fired, and the time, for the flames' flicker. */
	private record Firing(int engines, float ticks) {
		private boolean has(int engine) {
			return (engines & engine) != 0;
		}

		/** 1, -1 or 0: pushing one way, the other, or neither (or both). */
		private int way(int plus, int minus) {
			return (has(plus) ? 1 : 0) - (has(minus) ? 1 : 0);
		}
	}

	/** The flames: two flat tongues, crossed, under each nozzle. */
	private static final class Flames extends Model<Firing> {
		private final ModelPart left, right;

		private Flames(ModelPart root) {
			super(root, RenderTypes::entityTranslucentEmissive);
			this.left = root.getChild("left");
			this.right = root.getChild("right");
		}

		private static LayerDefinition shape() {
			MeshDefinition mesh = new MeshDefinition();

			for (int side : new int[]{-1, 1}) {
				PartDefinition flame = mesh.getRoot().addOrReplaceChild(side < 0 ? "right" : "left", CubeListBuilder.create().texOffs(0, 12).addBox(-1.5f, 0, 0, 3, 9, 0),
						PartPose.offset(3.5f * side, 12.5f, 4.2f));
				flame.addOrReplaceChild("across", CubeListBuilder.create().texOffs(0, 12).addBox(-1.5f, 0, 0, 3, 9, 0), PartPose.rotation(0, Mth.HALF_PI, 0));
			}

			return LayerDefinition.create(mesh, 64, 32);
		}

		@Override
		public void setupAnim(Firing firing) {
			super.setupAnim(firing);
			pose(right, firing, -1);
			pose(left, firing, 1);
		}

		/**
		 * Turns a flame away from the push and has it flicker. In a model x is to the wearer's left, y down and z behind them. A
		 * flame that would run up the pack, pushing down, or into the wearer's legs, pushing back, goes out to the side or
		 * nearly straight down instead.
		 */
		private static void pose(ModelPart flame, Firing firing, int side) {
			int forward = firing.way(Engines.FORWARD, Engines.BACK), left = firing.way(Engines.LEFT, Engines.RIGHT), up = firing.way(Engines.UP, Engines.DOWN);
			boolean pushing = forward != 0 || left != 0 || up != 0;
			float x = -left + (up < 0 || !pushing ? side : 0), y = up > 0 ? 1 : 0.35f, z = forward > 0 ? 1 : forward < 0 ? -0.15f : 0;
			flame.xRot = (float) Mth.atan2(z, Math.hypot(x, y));
			flame.zRot = (float) -Mth.atan2(x, y);
			float strength = firing.has(Engines.BOOST) ? 1.5f : pushing ? 1 : 0.6f;
			float flicker = Mth.sin(firing.ticks() * 2.7f + side) * 0.12f + Mth.sin(firing.ticks() * 4.3f + side * 2) * 0.1f;
			flame.yScale = strength * (0.9f + flicker);
			flame.xScale = flame.zScale = 0.8f + 0.2f * strength;
		}
	}
}
