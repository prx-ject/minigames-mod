package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Style;

/** Clicking a showcased item in Minecraft's chat opens the Minigames item pop-up. */
@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {
	// require = 0: if Minecraft or another mod changes this method, the label just copies the item's name
	@Inject(method = "handleComponentClicked(Lnet/minecraft/network/chat/Style;Z)Z", at = @At("HEAD"), cancellable = true, require = 0)
	private void minigames$openItem(Style style, boolean insert, CallbackInfoReturnable<Boolean> cir) {
		if (style != null && dev.minigames.chat.ItemLinks.open(style.getInsertion())) cir.setReturnValue(true);
	}
}
