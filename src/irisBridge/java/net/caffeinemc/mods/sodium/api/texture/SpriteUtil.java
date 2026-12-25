package net.caffeinemc.mods.sodium.api.texture;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

public interface SpriteUtil {
	/** O jogo vanilla anima todos os sprites, não há o que marcar. */
	SpriteUtil INSTANCE = sprite -> {};

	void markSpriteActive(TextureAtlasSprite sprite);
}
