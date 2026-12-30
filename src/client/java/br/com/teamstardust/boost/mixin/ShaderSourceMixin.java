package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.SignTexts;
import br.com.teamstardust.boost.TerrainRenderer;
import br.com.teamstardust.boost.TerrainShader;
import br.com.teamstardust.boost.pack.Shaders;
import com.mojang.blaze3d.shaders.ShaderType;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Responde ao id do nosso shader com o terreno carregado (inclusive de resource pack), modificado. */
@Mixin(targets = "net.minecraft.client.renderer.ShaderManager$CompilationCache")
abstract class ShaderSourceMixin {
	@Shadow
	public abstract String getShaderSource(Identifier id, ShaderType type);

	@Inject(method = "getShaderSource", at = @At("HEAD"), cancellable = true)
	private void stardust$deriveTerrain(Identifier id, ShaderType type, CallbackInfoReturnable<String> cir) {
		if (id.getNamespace().equals("stardust-boost") && id.getPath().startsWith("pack/")) {
			cir.setReturnValue(Shaders.source(id, type));
			return;
		}
		Identifier text = SignTexts.gameShader(id);
		if (text != null) {
			String source = getShaderSource(text, type);
			cir.setReturnValue(source == null || type != ShaderType.VERTEX ? source : SignTexts.derive(source));
			return;
		}
		if (!TerrainRenderer.SHADER.equals(id)) return;
		String source = getShaderSource(Identifier.withDefaultNamespace("core/terrain"), type);
		cir.setReturnValue(source == null ? null : TerrainShader.derive(source, type == ShaderType.VERTEX));
	}
}
