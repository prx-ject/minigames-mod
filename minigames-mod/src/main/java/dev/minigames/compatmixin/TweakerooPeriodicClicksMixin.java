package dev.minigames.compatmixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.minigames.TweakerooCompat;
import net.minecraft.client.gui.screens.Screen;

/**
 * Tweakeroo 0.30.x: MiscTweaks.doPeriodicClicks skips (and resets) periodic attack/use whenever
 * GuiUtils.getCurrentScreen() isn't null. This lets it run while a Minigames game screen is open
 * and the "Tweakeroo while playing" switch is on. require = 0: if another Tweakeroo version
 * changes this method, the redirect simply doesn't apply and nothing breaks.
 */
@Pseudo
@Mixin(targets = "fi.dy.masa.tweakeroo.tweaks.MiscTweaks", remap = false)
public abstract class TweakerooPeriodicClicksMixin {
	@Redirect(method = "doPeriodicClicks", require = 0, remap = false, at = @At(value = "INVOKE",
			target = "Lfi/dy/masa/malilib/util/GuiUtils;getCurrentScreen()Lnet/minecraft/client/gui/screens/Screen;", remap = false))
	private static Screen minigames$periodicClicksScreen() {
		return TweakerooCompat.screenForPeriodicClicks();
	}
}
