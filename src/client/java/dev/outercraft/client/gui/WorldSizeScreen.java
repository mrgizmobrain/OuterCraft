package dev.outercraft.client.gui;

import java.util.Locale;
import java.util.Optional;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.HarshStart;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * The OuterCraft world type's "Customize" screen: a slider for the world's size ({@link WorldScale}),
 * one for how far apart its bodies are ({@link WorldScale#ORBITS_DEFAULT}), and a button for where its players begin
 * ({@link HarshStart}), with what they mean underneath. Done gives the world a generator like that and a dimension
 * type tall enough for it.
 */
public final class WorldSizeScreen extends Screen {
	/** The OuterCraft world type, as the world-creation screen knows it. */
	public static final Optional<ResourceKey<WorldPreset>> PRESET = Optional.of(ResourceKey.create(Registries.WORLD_PRESET, OuterCraft.id("universe")));

	/** What the world-creation screen opens for the OuterCraft world type. */
	public static final PresetEditor EDITOR = WorldSizeScreen::new;

	private final CreateWorldScreen parent;
	private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
	private double scale, orbits;
	private boolean harshStart;
	private StringWidget bodies, times, note, sky, start;

	private WorldSizeScreen(CreateWorldScreen parent, WorldCreationContext settings) {
		super(Component.translatable("outercraft.world_size.title"));
		this.parent = parent;
		UniverseChunkGenerator generator = settings.selectedDimensions().overworld() instanceof UniverseChunkGenerator g ? g : null;
		this.scale = generator != null ? generator.scale() : WorldScale.DEFAULT;
		this.orbits = generator != null ? generator.orbits() : WorldScale.ORBITS_DEFAULT;
		this.harshStart = generator != null && generator.harshStart();
	}

	@Override
	protected void init() {
		this.layout.addTitleHeader(this.getTitle(), this.font);
		LinearLayout contents = this.layout.addToContents(LinearLayout.vertical().spacing(6));
		contents.defaultCellSetting().alignHorizontallyCenter();
		contents.addChild(new SizeSlider());
		this.bodies = contents.addChild(new StringWidget(310, 9, Component.empty(), this.font));
		this.times = contents.addChild(new StringWidget(310, 9, Component.empty(), this.font));
		this.note = contents.addChild(new StringWidget(310, 9, Component.empty(), this.font));
		contents.addChild(new OrbitSlider());
		this.sky = contents.addChild(new StringWidget(310, 9, Component.empty(), this.font));
		contents.addChild(CycleButton.booleanBuilder(Component.translatable("outercraft.world_size.start.harsh"), Component.translatable("outercraft.world_size.start.home"),
				harshStart).create(0, 0, 310, 20, Component.translatable("outercraft.world_size.start"), (button, harsh) -> {
					harshStart = harsh;
					describe();
				}));
		this.start = contents.addChild(new StringWidget(310, 9, Component.empty(), this.font));
		LinearLayout footer = this.layout.addToFooter(LinearLayout.horizontal().spacing(8));
		footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> {
			apply();
			this.onClose();
		}).build());
		footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> this.onClose()).build());
		this.layout.visitWidgets(this::addRenderableWidget);
		this.repositionElements();
		describe();
	}

	@Override
	protected void repositionElements() {
		this.layout.arrangeElements();
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(this.parent);
	}

	/** The lines under the sliders and the button: how big the bodies come out, how much longer things take, how big the star and moon look, and where one begins. */
	private void describe() {
		this.bodies.setMessage(Component.translatable("outercraft.world_size.bodies", across(SystemGenerator.HOME_HALF_WIDTH),
				across(SystemGenerator.HOME_MOON_HALF_WIDTH), across(SystemGenerator.STAR_HALF_WIDTH)));
		this.times.setMessage(Component.translatable("outercraft.world_size.times", String.format(Locale.ROOT, "%.1f", WorldScale.speed(scale))));
		this.note.setMessage(scale > 4
				? Component.translatable("outercraft.world_size.slow").withStyle(ChatFormatting.GOLD)
				: Component.translatable("outercraft.world_size.same").withStyle(ChatFormatting.GRAY));
		this.sky.setMessage(Component.translatable("outercraft.world_size.sky", format(1 / orbits)).withStyle(ChatFormatting.GRAY));
		this.start.setMessage(Component.translatable(harshStart ? "outercraft.world_size.start.harsh.about" : "outercraft.world_size.start.home.about")
				.withStyle(harshStart ? ChatFormatting.GOLD : ChatFormatting.GRAY));
	}

	private String across(int baseHalfWidth) {
		return Integer.toString(2 * WorldScale.halfWidth(baseHalfWidth, scale));
	}

	private void apply() {
		useSize(this.parent.getUiState(), scale, orbits, harshStart);
	}

	/** Makes the world being created this size: a generator of that size, in a dimension type tall enough for it. */
	public static void useSize(WorldCreationUiState state, double scale) {
		useSize(state, scale, WorldScale.ORBITS_DEFAULT);
	}

	/** Makes the world being created this size, with its bodies this much nearer or farther apart than usual. */
	public static void useSize(WorldCreationUiState state, double scale, double orbits) {
		useSize(state, scale, orbits, false);
	}

	/** And with its players beginning on a harsh world, or on Cradle as usual ({@link HarshStart}). */
	public static void useSize(WorldCreationUiState state, double scale, double orbits, boolean harshStart) {
		state.updateDimensions((registries, dimensions) -> UniverseDimension.sized(registries, dimensions, scale, orbits, SystemGenerator.RULES_CURRENT, harshStart));
	}

	/** Steps through {@link WorldScale#STEPS}. */
	private final class SizeSlider extends AbstractSliderButton {
		private SizeSlider() {
			super(0, 0, 310, 20, Component.empty(), position(scale));
			updateMessage();
		}

		private static double position(double scale) {
			return WorldScale.STEPS.indexOf(WorldScale.nearestStep(scale)) / (WorldScale.STEPS.size() - 1.0);
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("outercraft.world_size.slider", format(scale)));
		}

		@Override
		protected void applyValue() {
			int step = (int) Math.round(this.value * (WorldScale.STEPS.size() - 1));
			scale = WorldScale.STEPS.get(step);
			this.value = position(scale);

			if (bodies != null) {
				describe();
			}
		}
	}

	/** Steps through {@link WorldScale#ORBIT_STEPS}. */
	private final class OrbitSlider extends AbstractSliderButton {
		private OrbitSlider() {
			super(0, 0, 310, 20, Component.empty(), position(orbits));
			updateMessage();
		}

		private static double position(double orbits) {
			return WorldScale.ORBIT_STEPS.indexOf(WorldScale.nearestOrbitStep(orbits)) / (WorldScale.ORBIT_STEPS.size() - 1.0);
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("outercraft.world_size.orbits", format(orbits)));
		}

		@Override
		protected void applyValue() {
			int step = (int) Math.round(this.value * (WorldScale.ORBIT_STEPS.size() - 1));
			orbits = WorldScale.ORBIT_STEPS.get(step);
			this.value = position(orbits);

			if (sky != null) {
				describe();
			}
		}
	}

	/** 1.5 as "1.5", 2 as "2", 0.25 as "0.25". */
	static String format(double scale) {
		String text = String.format(Locale.ROOT, "%.2f", scale);
		return text.replaceAll("0+$", "").replaceAll("\\.$", "");
	}
}
