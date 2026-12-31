package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
abstract class ParticleMixin {
	@Shadow protected double x;
	@Shadow protected double y;
	@Shadow protected double z;

	@Unique private long stardust$pos;
	@Unique private int stardust$tick;
	@Unique private int stardust$light;

	/** O jogo consulta o mundo a cada quadro; a luz só é relida quando a partícula muda de bloco ou passa um tick. */
	@WrapMethod(method = "getLightCoords")
	private int stardust$lightCoords(float a, Operation<Integer> original) {
		if (!StardustBoost.enabled || !StardustBoost.particles) return original.call(a);
		long pos = BlockPos.asLong(Mth.floor(x), Mth.floor(y), Mth.floor(z));
		int tick = StardustBoost.ticks;
		if (stardust$tick != tick || stardust$pos != pos) {
			stardust$light = original.call(a);
			stardust$tick = tick;
			stardust$pos = pos;
		}
		return stardust$light;
	}
}
