package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import dev.minigames.MinigamesConfig;
import net.minecraft.client.Camera;

/** James Mode (and James Mode but WORSE): rolls the world view upside down. Only the camera turns, so the HUD stays upright. */
@Mixin(Camera.class)
public abstract class CameraMixin {
	@ModifyArg(method = "setRotation(FF)V", at = @At(value = "INVOKE", target = "Lorg/joml/Quaternionf;rotationYXZ(FFF)Lorg/joml/Quaternionf;"), index = 2)
	private float minigames$jamesRoll(float roll) {
		return MinigamesConfig.james() ? roll + (float) Math.PI : roll;
	}
}
