package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.VulkanStartup;
import com.mojang.blaze3d.systems.GpuBackend;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Põe o Vulkan antes do OpenGL na lista que o jogo percorre ao abrir. */
@Mixin(Minecraft.class)
abstract class BackendMixin {
	@ModifyVariable(method = "<init>", at = @At("STORE"), ordinal = 0)
	private GpuBackend[] stardust$addVulkan(GpuBackend[] backends) {
		return VulkanStartup.backends(backends);
	}
}
