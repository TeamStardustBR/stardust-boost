package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.VulkanStartup;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Se a janela do Vulkan for descartada, o OpenGL ainda precisa do GLFW iniciado. */
@Mixin(Window.class)
abstract class WindowMixin {
	@WrapWithCondition(method = "close", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwTerminate()V", remap = false))
	private boolean stardust$keepGlfw() {
		return !VulkanStartup.keepGlfw();
	}
}
