package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.minigames.Pranks;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;

/** The Dinnerbone prank: while it runs, every mob and player is drawn upside down (only on this screen). */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {
	@Inject(method = "isEntityUpsideDown", at = @At("HEAD"), cancellable = true, require = 1)
	private static void minigames$dinnerbone(LivingEntity entity, CallbackInfoReturnable<Boolean> cir) {
		if (Pranks.dinnerbone()) cir.setReturnValue(true);
	}
}
