package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.ImmediateUploads;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VertexFormat.class)
abstract class VertexFormatMixin {
	@Inject(method = "uploadImmediateVertexBuffer", at = @At("HEAD"), cancellable = true)
	private void stardust$ring(ByteBuffer data, CallbackInfoReturnable<GpuBuffer> cir) {
		GpuBuffer buffer = ImmediateUploads.upload(data);
		if (buffer != null) cir.setReturnValue(buffer);
	}
}
