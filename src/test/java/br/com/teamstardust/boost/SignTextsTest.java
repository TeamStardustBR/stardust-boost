package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class SignTextsTest {
	private static final String HEAD = "uniform DynamicTransforms {\n\tmat4 ModelViewMat;\n\tvec3 ModelOffset;\n};\nin vec3 Position;\n";

	@Test
	void somaODeslocamentoEmTodoUsoDaPosicao() {
		String main = "void main() { gl_Position = ModelViewMat * vec4(Position, 1.0); d = fog(Position); }";
		assertEquals(HEAD + main.replace("(Position,", "((Position + ModelOffset),").replace("fog(Position)", "fog((Position + ModelOffset))"),
			SignTexts.derive(HEAD + main));
	}

	@Test
	void desisteDeFonteInesperado() {
		assertNull(SignTexts.derive("in vec3 Position;\nvoid main() { gl_Position = vec4(Position, 1.0); }"));
		assertNull(SignTexts.derive(HEAD + "void main() {}"));
		assertNull(SignTexts.derive(HEAD + "void main() { gl_Position = vec4(Position + ModelOffset, 1.0); }"));
	}

	@Test
	void deixaNoJogoOQueMudaSozinho() {
		assertFalse(SignTexts.special(Component.literal("Loja").withStyle(ChatFormatting.BOLD, ChatFormatting.RED)));
		assertTrue(SignTexts.special(Component.literal("a").append(Component.literal("b").withStyle(ChatFormatting.OBFUSCATED))));
		assertTrue(SignTexts.special(Component.literal("\u00a7kabc")));
		var sprite = new FontDescription.AtlasSprite(Identifier.withDefaultNamespace("blocks"), Identifier.withDefaultNamespace("block/stone"));
		assertTrue(SignTexts.special(Component.literal("x").withStyle(Style.EMPTY.withFont(sprite))));
	}
}
