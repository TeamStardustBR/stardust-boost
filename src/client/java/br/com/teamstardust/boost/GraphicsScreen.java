package br.com.teamstardust.boost;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.minecraft.client.GraphicsPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/** A tela de vídeo do jogo, redesenhada; herda para o resto do jogo continuar tratando como a dele. */
public class GraphicsScreen extends VideoSettingsScreen {
	static final int YELLOW = 0xFFFFD45E, DARK = 0xFF0A0E14, WHITE = 0xFFFFFFFF, LINE = 0x40FFFFFF, DIM = 0xFF7D858F, SOFT = 0xFFDFE5EE;
	private static final GraphicsPreset[] PROFILES = {GraphicsPreset.FAST, GraphicsPreset.FANCY, GraphicsPreset.FABULOUS};
	private static final String[] PROFILE_KEYS = {"low", "medium", "high"};
	private static final String[] TABS = {"quality", "display", "preferences"};

	private final List<AbstractButton> profiles = new ArrayList<>(), tabs = new ArrayList<>();
	/** Valores de quando a tela abriu, para desfazer. */
	private final Map<OptionInstance<?>, Object> opened = new LinkedHashMap<>();
	private GraphicsList rows;
	private AbstractButton undo, done;
	private GraphicsPreset base;
	private int tab, margin, column;

	public GraphicsScreen(Screen lastScreen, Minecraft minecraft, Options options) {
		super(lastScreen, minecraft, options);
	}

	/** Troca a tela de vídeo do jogo pela nossa, venha de onde vier. */
	public static Screen replace(Screen screen, Minecraft mc) {
		return screen != null && screen.getClass() == VideoSettingsScreen.class
			? new GraphicsScreen(((VideoSettingsScreen) screen).lastScreen, mc, mc.options) : screen;
	}

	static Component text(String key, Object... args) {
		return Component.translatable("stardust-boost.graphics." + key, args);
	}

	/** Só o valor de um rótulo "nome: valor" do jogo; sem padrão conhecido, o rótulo inteiro. */
	static Component value(Component label) {
		if (label.getContents() instanceof TranslatableContents t) {
			Object[] args = t.getArgs();
			switch (t.getKey()) {
				case "options.generic_value", "options.percent_value", "options.pixel_value" -> {
					if (args.length == 2) {
						String suffix = t.getKey().equals("options.percent_value") ? "%" : t.getKey().equals("options.pixel_value") ? "px" : "";
						return suffix.isEmpty() && args[1] instanceof Component c ? c
							: Component.literal((args[1] instanceof Component c ? c.getString() : String.valueOf(args[1])) + suffix);
					}
				}
				case "options.chunkFade.seconds" -> {
					return Component.literal(args[0] + "s");
				}
				case "options.chunkFade.none" -> {
					return CommonComponents.OPTION_OFF;
				}
				case "options.on.composed" -> {
					return CommonComponents.OPTION_ON;
				}
				case "options.off.composed" -> {
					return CommonComponents.OPTION_OFF;
				}
				default -> {}
			}
		}
		return label;
	}

	@Override
	protected void addTitle() {}

	@Override
	protected void addFooter() {}

	@Override
	protected void addContents() {
		profiles.clear();
		tabs.clear();
		for (int i = 0; i < PROFILES.length; i++) {
			int n = i;
			Component name = text("profile." + PROFILE_KEYS[i]), summary = text("profile." + PROFILE_KEYS[i] + ".summary");
			profiles.add(addRenderableWidget(new FlatButton(CommonComponents.joinForNarration(name, summary), () -> applyProfile(n), (g, b) -> {
				boolean on = options.graphicsPreset().get() == PROFILES[n];
				boolean origin = options.graphicsPreset().get() == GraphicsPreset.CUSTOM && base == PROFILES[n];
				box(g, b, on ? YELLOW : 0, b.isHoveredOrFocused() ? (b.isFocused() && !on ? YELLOW : WHITE) : on || origin ? YELLOW : 0x66FFFFFF);
				int color = on ? DARK : WHITE;
				string(g, name, b.getX() + 6, b.getRight() - 4, b.getY() + 6, color, !on);
				string(g, summary, b.getX() + 6, b.getRight() - 4, b.getY() + 17, on ? DARK : SOFT, !on);
			})));
		}
		for (int i = 0; i < TABS.length; i++) {
			int n = i;
			Component name = text("tab." + TABS[i]);
			tabs.add(addRenderableWidget(new FlatButton(name, () -> showTab(n), (g, b) -> {
				if (tab == n) g.fill(b.getX(), b.getY() + 2, b.getX() + 2, b.getBottom() - 2, YELLOW);
				if (b.isHoveredOrFocused()) g.outline(b.getX(), b.getY(), b.getWidth(), b.getHeight(), b.isFocused() ? YELLOW : WHITE);
				string(g, name, b.getX() + 7, b.getRight() - 2, b.getY() + 5, tab == n ? WHITE : SOFT, true);
			})));
		}
		rows = new GraphicsList(minecraft, width, this);
		list = rows;
		addOptions(); // a do jogo: a lista só guarda a resolução em tela cheia, criada lá dentro
		rows.build(options);
		addRenderableWidget(rows);
		if (opened.isEmpty()) {
			opened.put(options.graphicsPreset(), options.graphicsPreset().get());
			for (OptionInstance<?> option : rows.options()) opened.put(option, option.get());
		}
		Component undoText = text("undo");
		undo = addRenderableWidget(new FlatButton(undoText, this::undoChanges, (g, b) -> {
			box(g, b, 0, b.active && b.isHoveredOrFocused() ? (b.isFocused() ? YELLOW : WHITE) : b.active ? 0x99FFFFFF : 0x40FFFFFF);
			centered(g, undoText, b, b.active ? WHITE : DIM, true);
		}));
		done = addRenderableWidget(new FlatButton(CommonComponents.GUI_DONE, this::onClose, (g, b) -> {
			box(g, b, WHITE, b.isHoveredOrFocused() ? YELLOW : WHITE);
			centered(g, CommonComponents.GUI_DONE, b, DARK, false);
		}));
		rows.show(tab);
		refresh();
	}

	@Override
	protected void repositionElements() {
		margin = width < 400 ? 8 : 12;
		column = Mth.clamp(width * 30 / 100, 104, 170);
		int x = column + margin;
		int row = width - x - margin - 8;
		int each = (row - 8) / 3;
		for (int i = 0; i < profiles.size(); i++) profiles.get(i).setRectangle(each, 30, x + i * (each + 4), margin);
		int y = bodyTop();
		for (AbstractButton b : tabs) {
			b.setRectangle(column - 2 * margin, 18, margin, y);
			y += 18;
		}
		int footer = height - margin - 20;
		rows.place(x, bodyTop(), row, footer - 4 - bodyTop());
		int undoWidth = (row - 4) * 55 / 100;
		undo.setRectangle(undoWidth, 20, x, footer);
		done.setRectangle(row - 4 - undoWidth, 20, x + undoWidth + 4, footer);
	}

	/** Abaixo da faixa do título e dos perfis. */
	private int bodyTop() {
		return margin + 41;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		if (minecraft.level == null) extractPanorama(g, a);
		g.fill(0, 0, width, height, 0x8C0A0E14);
		minecraft.gui.extractDeferredSubtitles();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		refresh();
		super.extractRenderState(g, mouseX, mouseY, a);
		g.fill(margin, margin + 36, width - margin, margin + 37, LINE);
		g.fill(column, bodyTop(), column + 1, height - margin, LINE);
		g.text(font, text("title"), margin, margin, WHITE);
		GraphicsPreset preset = options.graphicsPreset().get();
		Component status = preset != GraphicsPreset.CUSTOM ? text("status.profile", profileName(preset))
			: base == null ? text("status.custom") : text("status.custom_from", profileName(base));
		int y = margin + 13;
		for (FormattedCharSequence line : font.split(status, column - 2 * margin).stream().limit(2).toList()) {
			g.text(font, line, margin, y, SOFT);
			y += 10;
		}
	}

	private static Component profileName(GraphicsPreset preset) {
		return text("profile." + PROFILE_KEYS[preset.ordinal()]);
	}

	private void refresh() {
		if (options.graphicsPreset().get() != GraphicsPreset.CUSTOM) base = options.graphicsPreset().get();
		undo.active = opened.entrySet().stream().anyMatch(e -> !Objects.equals(e.getKey().get(), e.getValue()));
	}

	void showTab(int index) {
		rows.applyUnsavedChanges(); // slider com aplicação atrasada some da vista antes de aplicar
		tab = index;
		rows.show(index);
	}

	void applyProfile(int index) {
		rows.applyUnsavedChanges();
		options.graphicsPreset().set(PROFILES[index]);
		// set() não faz nada se o perfil já é o atual, mas os valores podem não ser os dele
		options.applyGraphicsPreset(PROFILES[index]);
		options.save();
		refresh();
	}

	private void undoChanges() {
		rows.applyUnsavedChanges();
		opened.forEach((option, value) -> {
			if (option != options.graphicsPreset()) restore(option, value);
		});
		// direto no campo: set() reaplicaria o perfil por cima dos valores restaurados
		options.graphicsPreset().value = (GraphicsPreset) opened.get(options.graphicsPreset());
		base = null; // o perfil de partida também foi desfeito; refresh() o recupera se não for personalizado
		options.save();
		refresh();
	}

	@SuppressWarnings("unchecked")
	private <T> void restore(OptionInstance<T> option, Object value) {
		if (Objects.equals(option.get(), value)) return;
		option.set((T) value);
		rows.resetOption(option);
	}

	private static void box(GuiGraphicsExtractor g, AbstractButton b, int fill, int border) {
		if (fill != 0) g.fill(b.getX(), b.getY(), b.getRight(), b.getBottom(), fill);
		g.outline(b.getX(), b.getY(), b.getWidth(), b.getHeight(), border);
	}

	private void centered(GuiGraphicsExtractor g, Component text, AbstractButton b, int color, boolean shadow) {
		int w = Math.min(font.width(text), b.getWidth() - 6);
		int x = b.getX() + (b.getWidth() - w) / 2;
		string(g, text, x, x + w, b.getY() + 6, color, shadow);
	}

	/** Texto entre x0 e x1; o que não cabe rola, sem invadir o vizinho. */
	void string(GuiGraphicsExtractor g, Component text, int x0, int x1, int y, int color, boolean shadow) {
		if (font.width(text) <= x1 - x0) {
			g.text(font, text, x0, y, color, shadow);
		} else {
			g.textRenderer().acceptScrollingWithDefaultCenter(text.copy().withColor(color & 0xFFFFFF), x0, x1, y, y + 9);
		}
	}

	private static final class FlatButton extends AbstractButton {
		private final Runnable action;
		private final BiConsumer<GuiGraphicsExtractor, AbstractButton> painter;

		FlatButton(Component message, Runnable action, BiConsumer<GuiGraphicsExtractor, AbstractButton> painter) {
			super(0, 0, 0, 0, message);
			this.action = action;
			this.painter = painter;
		}

		@Override
		public void onPress(InputWithModifiers input) {
			action.run();
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
			painter.accept(g, this);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}
}
