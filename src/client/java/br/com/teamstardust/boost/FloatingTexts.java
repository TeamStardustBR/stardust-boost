package br.com.teamstardust.boost;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/**
 * Os vértices de nomes e textos flutuantes, montados uma vez no espaço do texto: a cada quadro só passam pela pose.
 * Ofuscado e fontes que não são de arquivo continuam no jogo; o contorno nem chega aqui.
 */
public final class FloatingTexts {
	/** Ticks sem uso até a entrada sair. */
	private static final int IDLE = 100;
	private static final int LIMIT = 4096;

	/** O texto é a lista de trechos de um Component ou a própria FormattedCharSequence, que só é igual a si mesma. */
	private record Key(Object text, float x, float y, int color, boolean shadow, Font.DisplayMode mode, int background) {}

	private record Segment(Style style, String text) {}

	/** Vértices seguidos do mesmo tipo: data tem x, y, z, u, v de cada um. */
	record Run(RenderType type, float[] data, int[] colors) {}

	private static final class Entry {
		/** Nulo se o texto fica com o jogo. */
		final Run[] runs;
		int used;

		Entry(Run[] runs) {
			this.runs = runs;
		}
	}

	private static final Map<Key, Entry> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Key, Entry> eldest) {
			return size() > LIMIT;
		}
	};
	private static Language language;
	private static int swept;

	private FloatingTexts() {}

	/** Recarga de fontes, na thread de renderização. */
	public static void clear() {
		CACHE.clear();
	}

	/** @return false se o jogo tem de desenhar */
	public static boolean draw(Font font, Component text, float x, float y, int color, boolean shadow, Matrix4fc pose,
			MultiBufferSource buffers, Font.DisplayMode mode, int background, int light) {
		if (!enabled(font)) return false;
		// pelo conteúdo: o nome é um Component novo a cada quadro, e um mutável pode mudar sem trocar de instância
		List<Segment> segments = new ArrayList<>(4);
		text.visit((style, s) -> {
			segments.add(new Segment(style, s));
			return Optional.empty();
		}, Style.EMPTY);
		return draw(font, new Key(segments, x, y, color, shadow, mode, background), text::getVisualOrderText, pose, buffers, light);
	}

	/** @return false se o jogo tem de desenhar */
	public static boolean draw(Font font, FormattedCharSequence text, float x, float y, int color, boolean shadow, Matrix4fc pose,
			MultiBufferSource buffers, Font.DisplayMode mode, int background, int light) {
		return enabled(font) && draw(font, new Key(text, x, y, color, shadow, mode, background), () -> text, pose, buffers, light);
	}

	private static boolean enabled(Font font) {
		return StardustBoost.enabled && StardustBoost.names && font == Minecraft.getInstance().font;
	}

	private static boolean draw(Font font, Key key, Supplier<FormattedCharSequence> text, Matrix4fc pose, MultiBufferSource buffers, int light) {
		int now = StardustBoost.ticks;
		// traduções e ordem bidi vêm do idioma
		if (language != Language.getInstance()) {
			language = Language.getInstance();
			CACHE.clear();
		}
		if (now - swept >= IDLE) {
			swept = now;
			// em ordem de uso: a primeira recente encerra
			for (var entries = CACHE.values().iterator(); entries.hasNext() && now - entries.next().used >= IDLE;) entries.remove();
		}
		Entry entry = CACHE.get(key);
		if (entry == null) {
			entry = new Entry(build(font, key, text.get()));
			CACHE.put(key, entry);
		}
		entry.used = now;
		if (entry.runs == null) return false;
		for (Run run : entry.runs) write(buffers.getBuffer(run.type), run, pose, light);
		return true;
	}

	private static Run[] build(Font font, Key key, FormattedCharSequence text) {
		// ofuscado muda a cada quadro; fontes de sprite ou de jogador podem trocar de imagem sozinhas
		if (!text.accept((position, style, codepoint) -> !style.isObfuscated() && style.getFont() instanceof FontDescription.Resource)) return null;
		var recorder = new Recorder();
		List<Run> runs = new ArrayList<>();
		var visitor = new Font.GlyphVisitor() {
			RenderType type;

			@Override
			public void acceptGlyph(TextRenderable.Styled glyph) {
				render(glyph);
			}

			@Override
			public void acceptEffect(TextRenderable effect) {
				render(effect);
			}

			private void render(TextRenderable glyph) {
				RenderType next = glyph.renderType(key.mode);
				if (next != type) {
					flush();
					type = next;
					if (next.format() != DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP) recorder.unknown = true;
				}
				recorder.record(glyph);
			}

			void flush() {
				if (type != null) runs.add(recorder.take(type));
			}
		};
		font.prepareText(text, key.x, key.y, key.color, key.shadow, false, key.background).visit(visitor);
		visitor.flush();
		return recorder.unknown ? null : runs.toArray(Run[]::new);
	}

	static void write(VertexConsumer buffer, Run run, Matrix4fc pose, int light) {
		int count = run.colors.length;
		// só a classe exata: quem estende BufferBuilder pode querer ver cada vértice
		if (buffer.getClass() == BufferBuilder.class && EntityVertices.supported()) {
			long address = ((EntityVertices.Batch) buffer).stardust$reserve(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, count);
			if (address != -1) {
				EntityVertices.writeText(address, run.data, run.colors, pose, light);
				return;
			}
		}
		float[] data = run.data;
		Vector3f position = new Vector3f();
		for (int i = 0; i < count; i++) {
			pose.transformPosition(data[i * 5], data[i * 5 + 1], data[i * 5 + 2], position);
			buffer.addVertex(position.x, position.y, position.z).setColor(run.colors[i]).setUv(data[i * 5 + 3], data[i * 5 + 4]).setLight(light);
		}
	}

	/** Grava o que o glifo do jogo escreve com a pose identidade; qualquer outra escrita devolve o texto ao jogo. */
	static final class Recorder implements VertexConsumer {
		/** A luz entra na hora de desenhar: um glifo que escreve outra não serve. */
		private static final int LIGHT = 0x12345678;
		private final Matrix4f identity = new Matrix4f();
		private float[] data = new float[320];
		private int[] colors = new int[64];
		private int count;
		boolean unknown;

		void record(TextRenderable glyph) {
			glyph.render(identity, this, LIGHT, false);
		}

		Run take(RenderType type) {
			var run = new Run(type, Arrays.copyOf(data, count * 5), Arrays.copyOf(colors, count));
			count = 0;
			return run;
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			if (count == colors.length) {
				colors = Arrays.copyOf(colors, count * 2);
				data = Arrays.copyOf(data, count * 10);
			}
			data[count * 5] = x;
			data[count * 5 + 1] = y;
			data[count * 5 + 2] = z;
			count++;
			return this;
		}

		@Override
		public VertexConsumer setColor(int color) {
			colors[count - 1] = color;
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			data[count * 5 - 2] = u;
			data[count * 5 - 1] = v;
			return this;
		}

		@Override
		public VertexConsumer setLight(int light) {
			if (light != LIGHT) unknown = true;
			return this;
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			return unknown();
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			return unknown();
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			return unknown();
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			return unknown();
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			return unknown();
		}

		private VertexConsumer unknown() {
			unknown = true;
			return this;
		}
	}
}
