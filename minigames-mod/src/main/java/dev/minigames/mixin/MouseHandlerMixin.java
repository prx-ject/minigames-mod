package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import dev.minigames.MinigamesConfig;
import net.minecraft.client.MouseHandler;

/** James Mode but WORSE: mouse look is inverted both ways. Vanilla's own "Invert mouse" setting is left alone. */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
	private static final String TURN = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V";

	@ModifyArg(method = "turnPlayer(D)V", at = @At(value = "INVOKE", target = TURN), index = 0)
	private double minigames$jamesYaw(double dx) {
		return MinigamesConfig.jamesControls() ? -dx : dx;
	}

	@ModifyArg(method = "turnPlayer(D)V", at = @At(value = "INVOKE", target = TURN), index = 1)
	private double minigames$jamesPitch(double dy) {
		return MinigamesConfig.jamesControls() ? -dy : dy;
	}
}
