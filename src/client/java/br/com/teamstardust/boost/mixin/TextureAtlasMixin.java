package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import java.util.List;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Só os atlas de blocos e de itens: nos outros o uso não é todo visto, e seguem o jogo. */
@Mixin(TextureAtlas.class)
abstract class TextureAtlasMixin implements Animations.Atlas {
	@Shadow @Final private Identifier location;
	@Shadow private List<TextureAtlasSprite> sprites;
	@Shadow private List<SpriteContents.AnimationState> animatedTexturesStates;

	@Shadow
	private void uploadAnimationFrames() {}

	@Override
	public void stardust$draw() {
		uploadAnimationFrames();
	}

	@SuppressWarnings("deprecation")
	@Inject(method = "uploadAnimationFrames", at = @At("HEAD"))
	private void stardust$plan(CallbackInfo ci) {
		if (!location.equals(TextureAtlas.LOCATION_BLOCKS) && !location.equals(TextureAtlas.LOCATION_ITEMS)) return;
		boolean always = Animations.always();
		for (SpriteContents.AnimationState state : animatedTexturesStates) ((Animations.State) state).stardust$plan(always);
	}

	@SuppressWarnings("deprecation")
	@Inject(method = "upload", at = @At("TAIL"))
	private void stardust$terrain(CallbackInfo ci) {
		if (location.equals(TextureAtlas.LOCATION_BLOCKS)) Animations.terrain(sprites);
	}
}
