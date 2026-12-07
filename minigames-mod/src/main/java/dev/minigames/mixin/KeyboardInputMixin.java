package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.minigames.MinigamesConfig;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/**
 * With the camera rolled upside down, raw strafing looks mirrored on screen (A seems to go right).
 * James Mode swaps A/D back so it feels normal. James Mode but WORSE leaves A/D raw (feels swapped)
 * and swaps W/S on top. Key bindings are untouched.
 */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends ClientInput {
	@Inject(method = "tick()V", at = @At("TAIL"))
	private void minigames$jamesMove(CallbackInfo ci) {
		boolean fixStrafe = MinigamesConfig.jamesMouseFix();
		boolean swapForward = MinigamesConfig.jamesControls();
		if (!fixStrafe && !swapForward) return;
		Input k = this.keyPresses;
		this.keyPresses = new Input(
				swapForward ? k.backward() : k.forward(), swapForward ? k.forward() : k.backward(),
				fixStrafe ? k.right() : k.left(), fixStrafe ? k.left() : k.right(),
				k.jump(), k.shift(), k.sprint());
		// moveVector is (strafe, forward)
		this.moveVector = new Vec2(fixStrafe ? -this.moveVector.x : this.moveVector.x,
				swapForward ? -this.moveVector.y : this.moveVector.y);
	}
}
