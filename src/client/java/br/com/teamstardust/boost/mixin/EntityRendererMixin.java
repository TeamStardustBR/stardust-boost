package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityCulling;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Renderizadores com raios (guardião, cristal do End) sobrescrevem shouldRender e continuam decidindo por cima deste. */
@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin<T extends Entity> {
	@Shadow
	protected abstract AABB getBoundingBoxForCulling(T entity);

	@Shadow
	protected abstract boolean affectedByCulling(T entity);

	@Shadow
	protected abstract boolean shouldShowName(T entity, double distanceToCameraSq);

	@ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
	private boolean stardust$cull(boolean visible, T entity, Frustum culler, double camX, double camY, double camZ) {
		if (!visible || !affectedByCulling(entity)) return visible;
		// contorno e nome aparecem através das paredes; guia e linha de pesca saem da caixa
		if (entity.isCurrentlyGlowing() || entity instanceof FishingHook || entity instanceof Leashable l && l.getLeashHolder() != null
				|| shouldShowName(entity, entity.distanceToSqr(camX, camY, camZ))) return true;
		AABB box = getBoundingBoxForCulling(entity);
		return box.hasNaN() || box.getSize() == 0 || !EntityCulling.hidden(entity, box.inflate(0.75));
	}
}
