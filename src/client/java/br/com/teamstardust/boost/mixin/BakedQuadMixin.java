package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** O UV das faces é fixado na carga; todo caminho que desenha uma (jogo, mod ou Fabric) pede o material dela. */
@Mixin(BakedQuad.class)
abstract class BakedQuadMixin {
	@ModifyReturnValue(method = "materialInfo", at = @At("RETURN"))
	private BakedQuad.MaterialInfo stardust$used(BakedQuad.MaterialInfo material) {
		Animations.touch(material.sprite());
		return material;
	}
}
