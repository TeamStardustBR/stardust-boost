package br.com.teamstardust.boost;

import static br.com.teamstardust.boost.GraphicsScreen.DARK;
import static br.com.teamstardust.boost.GraphicsScreen.DIM;
import static br.com.teamstardust.boost.GraphicsScreen.SOFT;
import static br.com.teamstardust.boost.GraphicsScreen.WHITE;
import static br.com.teamstardust.boost.GraphicsScreen.YELLOW;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.ResettableOptionWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** A lista de opções com linhas próprias; herda para o código da tela do jogo achar os widgets. */
final class GraphicsList extends OptionsList {
	private final GraphicsScreen screen;
	private final List<List<AbstractEntry>> pages = new ArrayList<>();
	private final List<Row> rows = new ArrayList<>();
	private OptionInstance<?> resolution;
	private int rowWidth = 200;

	GraphicsList(Minecraft minecraft, int width, GraphicsScreen screen) {
		super(minecraft, width, screen);
		this.screen = screen;
	}

	@Override
	public void addHeader(Component text) {}

	@Override
	public void addSmall(OptionInstance<?>... options) {}

	/** O jogo só chama com a resolução em tela cheia e o perfil; o perfil são os três botões. */
	@Override
	public void addBig(OptionInstance<?> option) {
		if (option != minecraft.options.graphicsPreset()) resolution = option;
	}

	void build(Options o) {
		page();
		group("world", o.renderDistance(), o.simulationDistance(), o.cutoutLeaves(), o.biomeBlendRadius(), o.prioritizeChunkUpdates());
		group("sky", o.cloudStatus(), o.cloudRange(), o.weatherRadius());
		group("light", o.ambientOcclusion(), o.mipmapLevels(), o.textureFiltering(), o.maxAnisotropyBit(), o.improvedTransparency());
		group("entities", o.entityShadows(), o.entityDistanceScaling(), o.particles(), o.menuBackgroundBlurriness());
		page();
		group("frames", o.framerateLimit(), o.enableVsync(), o.inactivityFpsLimit());
		group("window", o.fullscreen(), o.exclusiveFullscreen(), resolution, o.guiScale(), o.gamma());
		page();
		group("screen", o.attackIndicator(), o.vignette(), o.showAutosaveIndicator(), o.chunkSectionFadeInTime());
	}

	private void page() {
		pages.add(new ArrayList<>());
	}

	private void group(String key, OptionInstance<?>... options) {
		List<AbstractEntry> page = pages.getLast();
		page.add(new Header(GraphicsScreen.text("group." + key)));
		for (OptionInstance<?> option : options) {
			Row row = new Row(option, option.createButton(minecraft.options));
			row.widget.setAlpha(0); // o widget do jogo cuida de clique, foco, narração e dica; o desenho é da linha
			rows.add(row);
			page.add(row);
		}
	}

	List<OptionInstance<?>> options() {
		return rows.stream().<OptionInstance<?>>map(r -> r.option).toList();
	}

	void show(int page) {
		setFocused(null);
		clearEntries();
		for (AbstractEntry entry : pages.get(page)) addEntry(entry, entry instanceof Header ? 18 : 22);
		setScrollAmount(0);
	}

	void place(int x, int y, int row, int height) {
		rowWidth = row;
		updateSizeAndPosition(row + 8, height, x, y);
	}

	@Override
	public int getRowWidth() {
		return rowWidth;
	}

	@Override
	public int getRowLeft() {
		return getX();
	}

	@Override
	protected int scrollBarX() {
		return getRight() - scrollbarWidth();
	}

	@Override
	protected void extractListBackground(GuiGraphicsExtractor g) {}

	@Override
	protected void extractListSeparators(GuiGraphicsExtractor g) {}

	@Override
	protected void extractScrollbar(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		if (!scrollable()) return;
		g.fill(getRight() - 4, scrollBarY(), getRight() - 2, scrollBarY() + scrollerHeight(), 0x99FFFFFF);
	}

	@Override
	public @Nullable AbstractWidget findOption(OptionInstance<?> option) {
		for (Row row : rows) {
			if (row.option == option) return row.widget;
		}
		return null;
	}

	@Override
	public void resetOption(OptionInstance<?> option) {
		if (findOption(option) instanceof ResettableOptionWidget widget) widget.resetValue();
	}

	@Override
	public void applyUnsavedChanges() {
		for (Row row : rows) {
			if (row.widget instanceof OptionInstance.OptionInstanceSliderButton<?> slider) slider.applyUnsavedValue();
		}
	}

	private final class Header extends AbstractEntry {
		private final Component text;

		Header(Component text) {
			this.text = text;
		}

		@Override
		public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float a) {
			screen.string(g, text, getX() + 2, getX() + getWidth() - 2, getY() + 7, YELLOW, true);
		}

		@Override
		public List<? extends GuiEventListener> children() {
			return List.of();
		}

		@Override
		public List<? extends NarratableEntry> narratables() {
			return List.of();
		}
	}

	private final class Row extends AbstractEntry {
		private final OptionInstance<?> option;
		private final AbstractWidget widget;

		Row(OptionInstance<?> option, AbstractWidget widget) {
			this.option = option;
			this.widget = widget;
		}

		private int controlWidth() {
			return Math.clamp(getWidth() * 45 / 100, 110, 220);
		}

		@Override
		public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float a) {
			int control = controlWidth(), right = getX() + getWidth() - 2, x = right - control, y = getY();
			int color = widget.active ? WHITE : DIM, ty = y + 6;
			screen.string(g, Component.literal(option.toString()), getX() + 2, x - 4, ty, color, true);
			if (widget instanceof AbstractSliderButton slider) {
				int valueWidth = Math.clamp(control / 2, 56, 100), track = control - 12 - valueWidth;
				widget.setRectangle(track + 8, 20, x, y);
				widget.extractRenderState(g, mouseX, mouseY, a);
				g.fill(x + 4, y + 9, x + 4 + track, y + 11, 0x80FFFFFF);
				int knob = x + 2 + (int) (slider.value * track);
				g.fill(knob, y + 4, knob + 4, y + 16, color);
				Component value = GraphicsScreen.value(widget.getMessage());
				int w = Math.min(screen.getFont().width(value), valueWidth);
				screen.string(g, value, right - w, right, ty, color, true);
			} else {
				widget.setRectangle(control, 20, x, y);
				widget.extractRenderState(g, mouseX, mouseY, a);
				if (widget instanceof CycleButton<?> cycle && cycle.getValue() instanceof Boolean on) {
					int sx = right - 24;
					if (on) g.fill(sx, y + 4, sx + 22, y + 16, widget.active ? YELLOW : DIM);
					else g.outline(sx, y + 4, 22, 12, color);
					int knob = on ? sx + 12 : sx + 2;
					g.fill(knob, y + 6, knob + 8, y + 14, on ? DARK : color);
					Component value = on ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
					int w = Math.min(screen.getFont().width(value), sx - x - 8);
					screen.string(g, value, sx - 6 - w, sx - 6, ty, widget.active ? SOFT : DIM, true);
				} else {
					arrow(g, x + 4, y + 10, 1, color);
					arrow(g, right - 4, y + 10, -1, color);
					Component value = GraphicsScreen.value(widget.getMessage());
					int w = Math.min(screen.getFont().width(value), control - 28);
					int vx = x + (control - w) / 2;
					screen.string(g, value, vx, vx + w, ty, color, true);
				}
			}
			if (widget.isFocused() || widget.isHovered()) {
				g.outline(widget.getX(), y, widget.getWidth(), 20, widget.isFocused() ? YELLOW : WHITE);
			}
		}

		/** Seta de 2 px de traço; {@code side} 1 aponta para a esquerda, -1 para a direita. */
		private void arrow(GuiGraphicsExtractor g, int tip, int cy, int side, int color) {
			for (int dy = -3; dy <= 3; dy++) {
				int px = tip + side * Math.abs(dy);
				g.fill(Math.min(px, px + side * 2), cy + dy, Math.max(px, px + side * 2), cy + dy + 1, color);
			}
		}

		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			// seta esquerda volta um valor; a rolagem para cima do CycleButton já faz isso
			if (event.button() == 0 && widget instanceof CycleButton<?> cycle && !(cycle.getValue() instanceof Boolean)
				&& widget.isMouseOver(event.x(), event.y()) && event.x() < widget.getX() + 16) {
				widget.playDownSound(minecraft.getSoundManager());
				widget.mouseScrolled(event.x(), event.y(), 0, 1);
				setFocused(widget);
				return true;
			}
			return super.mouseClicked(event, doubleClick);
		}

		@Override
		public List<? extends GuiEventListener> children() {
			return List.of(widget);
		}

		@Override
		public List<? extends NarratableEntry> narratables() {
			return List.of(widget);
		}
	}
}
