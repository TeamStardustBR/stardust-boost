package br.com.teamstardust.boost;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import org.jspecify.annotations.Nullable;

/** Só redesenha nos atlas de blocos e de itens as texturas animadas em uso há pouco; o relógio de cada uma segue o do jogo. */
public final class Animations {
	/** Ticks sem uso até parar de desenhar: cobre o HUD reaproveitado e engasgos. */
	static final int KEEP = 20;

	/** O uso de uma textura animada. */
	public static final class Usage {
		private int used;
		private boolean drawn;
		private boolean stale;
		private boolean skip;

		public void touch(int now) {
			used = now;
		}

		public void resume() {
			skip = false;
		}

		public boolean skip() {
			return skip;
		}

		/**
		 * @param wants o jogo desenharia agora
		 * @return se o quadro atual tem de ser desenhado mesmo sem ter mudado
		 */
		public boolean plan(int now, boolean wants, boolean always) {
			// o primeiro desenho sai mesmo sem uso: o atlas começa vazio
			skip = drawn && !always && now - used > KEEP;
			if (skip) {
				stale |= wants;
				skippedAny = true;
				return false;
			}
			boolean redraw = stale;
			drawn = true;
			stale = false;
			return redraw;
		}
	}

	/** Em SpriteContents; nulo nas texturas paradas. */
	public interface Holder {
		@Nullable Usage stardust$usage();
	}

	/** Em SpriteContents.AnimationState. */
	public interface State {
		void stardust$usage(Usage usage);

		void stardust$plan(boolean always);
	}

	/** Em TextureAtlas. */
	public interface Atlas {
		void stardust$draw();
	}

	private record Area(float u0, float v0, float u1, float v1, Usage usage) {}

	private static final Usage[] NONE = {};
	/** Onde ficam as texturas animadas do atlas de blocos; lido pelas threads de compilação. */
	private static volatile Area[] terrain = {};
	private static boolean wake;
	private static boolean skippedAny;

	private Animations() {}

	public static boolean always() {
		return !StardustBoost.enabled || !StardustBoost.animations;
	}

	public static void touch(TextureAtlasSprite sprite) {
		touch(((Holder) sprite.contents()).stardust$usage());
	}

	public static void touch(@Nullable Usage usage) {
		if (usage == null) return;
		usage.touch(StardustBoost.ticks);
		if (usage.stale) wake = true;
	}

	public static void touch(Usage[] usages) {
		for (Usage usage : usages) touch(usage);
	}

	/** Antes de cada quadro: o que voltou a aparecer é desenhado sem esperar o próximo tick. */
	public static void flush() {
		if (!wake && !(skippedAny && always())) return;
		wake = false;
		skippedAny = false;
		var atlases = Minecraft.getInstance().getAtlasManager();
		((Atlas) atlases.getAtlasOrThrow(AtlasIds.BLOCKS)).stardust$draw();
		((Atlas) atlases.getAtlasOrThrow(AtlasIds.ITEMS)).stardust$draw();
	}

	/** Depois de montar o atlas de blocos. */
	public static void terrain(Collection<TextureAtlasSprite> sprites) {
		terrain = sprites.stream().filter(s -> ((Holder) s.contents()).stardust$usage() != null)
			.map(s -> new Area(s.getU0(), s.getV0(), s.getU1(), s.getV1(), ((Holder) s.contents()).stardust$usage()))
			.toArray(Area[]::new);
	}

	/**
	 * As texturas animadas de uma malha de seção, achadas pelo meio do UV de cada face: vale para qualquer renderizador.
	 *
	 * @param found as já achadas em outras camadas, ou nulo
	 */
	public static Usage[] find(Usage @Nullable [] found, ByteBuffer buffer, int vertexSize, int uvOffset, int vertices) {
		if (found == null) found = NONE;
		Area[] areas = terrain;
		ByteBuffer v = buffer.duplicate().order(ByteOrder.nativeOrder());
		for (int quad = v.position() + uvOffset, end = quad + vertices / 4 * 4 * vertexSize; quad < end; quad += 4 * vertexSize) {
			float x = 0, y = 0;
			for (int at = quad; at < quad + 4 * vertexSize; at += vertexSize) {
				x += v.getFloat(at) / 4;
				y += v.getFloat(at + 4) / 4;
			}
			// shortcut: busca linear nas poucas animadas; com um pacote de centenas, usar uma grade de UV
			for (Area area : areas) {
				if (x > area.u0 && x < area.u1 && y > area.v0 && y < area.v1) {
					if (!Arrays.asList(found).contains(area.usage)) {
						found = Arrays.copyOf(found, found.length + 1);
						found[found.length - 1] = area.usage;
					}
					break;
				}
			}
		}
		return found;
	}
}
