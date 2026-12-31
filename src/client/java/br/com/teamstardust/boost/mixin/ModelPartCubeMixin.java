package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityVertices;
import br.com.teamstardust.boost.StardustBoost;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.Cube.class)
abstract class ModelPartCubeMixin {
	@Shadow @Final public ModelPart.Polygon[] polygons;

	@Unique private EntityVertices.Geometry stardust$geometry;

	@Inject(method = "compile", at = @At("HEAD"), cancellable = true)
	private void stardust$compile(PoseStack.Pose pose, VertexConsumer builder, int light, int overlay, int color, CallbackInfo ci) {
		// só a classe exata: quem estende BufferBuilder pode querer ver cada vértice
		if (!StardustBoost.enabled || !StardustBoost.vertices || builder.getClass() != BufferBuilder.class || !EntityVertices.supported()) return;
		var geometry = stardust$geometry;
		if (geometry == null || !geometry.matches(polygons)) stardust$geometry = geometry = EntityVertices.Geometry.of(polygons);
		if (geometry.data() == null) return;
		long address = ((EntityVertices.Batch) builder).stardust$reserve(DefaultVertexFormat.ENTITY, geometry.data().length / 5);
		if (address == -1) return;
		EntityVertices.write(address, geometry, pose, color, overlay, light);
		ci.cancel();
	}
}
