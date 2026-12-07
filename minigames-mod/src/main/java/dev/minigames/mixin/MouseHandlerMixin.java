package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import dev.minigames.MinigamesConfig;
import net.minecraft.client.MouseHandler;

/**
 * James Mode: with the camera rolled upside down, raw mouse look feels inverted on screen, so plain
 * James Mode flips it back to feel normal. James Mode but WORSE leaves it raw, which feels inverted.
 * Vanilla's own "Invert mouse" setting is left alone.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
	private static final String TURN = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V";

	@ModifyArg(method = "turnPlayer(D)V", at = @At(value = "INVOKE", target = TURN), index = 0)
	private double minigames$jamesYaw(double dx) {
		return MinigamesConfig.jamesMouseFix() ? -dx : dx;
	}

	@ModifyArg(method = "turnPlayer(D)V", at = @At(value = "INVOKE", target = TURN), index = 1)
	private double minigames$jamesPitch(double dy) {
		return MinigamesConfig.jamesMouseFix() ? -dy : dy;
	}
}
