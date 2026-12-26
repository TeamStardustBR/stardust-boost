package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import java.util.Set;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SectionCompiler.Results.class)
abstract class SectionResultsMixin implements StaticModels.SignMesh {
	@Unique private Set<BlockEntity> stardust$signs;

	@Override
	public Set<BlockEntity> stardust$signs() {
		return stardust$signs;
	}

	@Override
	public void stardust$signs(Set<BlockEntity> signs) {
		stardust$signs = signs;
	}
}
