package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import java.util.List;
import java.util.Set;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SectionCompiler.Results.class)
abstract class SectionResultsMixin implements StaticModels.SignResults {
	@Unique private Set<BlockEntity> stardust$signs;
	@Unique private List<SignBlockEntity> stardust$texts;

	@Override
	public List<SignBlockEntity> stardust$texts() {
		return stardust$texts;
	}

	@Override
	public void stardust$texts(List<SignBlockEntity> texts) {
		stardust$texts = texts;
	}

	@Override
	public Set<BlockEntity> stardust$signs() {
		return stardust$signs;
	}

	@Override
	public void stardust$signs(Set<BlockEntity> signs) {
		stardust$signs = signs;
	}
}
