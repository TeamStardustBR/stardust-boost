package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

class GraphicsScreenTest {
	@Test
	void tempoDosChunks() {
		assertEquals("0.75s", GraphicsScreen.value(Component.translatable("options.chunkFade.seconds", "0.75")).getString());
	}

	@Test
	void tiraSoOValorDoRotulo() {
		Component value = Component.translatable("options.chunks", 16);
		assertSame(value, GraphicsScreen.value(Component.translatable("options.generic_value", Component.literal("Nome"), value)));
		assertEquals("75%", GraphicsScreen.value(Component.translatable("options.percent_value", Component.literal("Nome"), 75)).getString());
	}

	@Test
	void semPadraoFicaORotuloInteiro() {
		Component label = Component.translatable("outro.rotulo", "0.75");
		assertSame(label, GraphicsScreen.value(label));
	}
}
