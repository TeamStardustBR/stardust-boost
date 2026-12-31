package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Quem lê o UV vai desenhar o sprite: partículas, fogo, sobreposições, HUD e modelos de entidade. */
@Mixin(TextureAtlasSprite.class)
abstract class TextureAtlasSpriteMixin {
	@ModifyReturnValue(method = {"getU0", "getU1", "getV0", "getV1", "getU", "getV"}, at = @At("RETURN"))
	private float stardust$used(float uv) {
		Animations.touch((TextureAtlasSprite) (Object) this);
		return uv;
	}
}
