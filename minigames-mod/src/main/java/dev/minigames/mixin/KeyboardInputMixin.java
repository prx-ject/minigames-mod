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

/** James Mode but WORSE: forward walks back, left walks right, and the other way round. Key bindings are untouched. */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends ClientInput {
	@Inject(method = "tick()V", at = @At("TAIL"))
	private void minigames$jamesMove(CallbackInfo ci) {
		if (!MinigamesConfig.jamesControls()) return;
		Input k = this.keyPresses;
		this.keyPresses = new Input(k.backward(), k.forward(), k.right(), k.left(), k.jump(), k.shift(), k.sprint());
		this.moveVector = new Vec2(-this.moveVector.x, -this.moveVector.y);
	}
}
