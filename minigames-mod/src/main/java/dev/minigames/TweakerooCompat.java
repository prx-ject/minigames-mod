package dev.minigames;

import dev.minigames.mixin.MinecraftAccessor;
import dev.minigames.ui.GameScreenBase;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Optional Tweakeroo support. Tweakeroo's periodic attack/use (and their "hold" versions) only run
 * while no screen is open: MiscTweaks.doPeriodicClicks checks malilib's GuiUtils.getCurrentScreen()
 * and resets itself when it isn't null. With the "Tweakeroo while playing" switch on, an optional
 * mixin (only applied when Tweakeroo is installed, see dev.minigames.compatmixin) makes that check
 * see no screen while one of our game screens is open.
 *
 * <p>Tweakeroo's clicks call Minecraft's attack/use methods directly; they never go through the
 * mouse, so they can't click anything on our screens.
 */
public final class TweakerooCompat {
	public static final boolean PRESENT = FabricLoader.getInstance().isModLoaded("tweakeroo");

	private TweakerooCompat() {
	}

	/** True when Tweakeroo should run its periodic clicks even though a screen is open. */
	public static boolean active(Minecraft mc) {
		MinigamesConfig cfg = MinigamesClient.config();
		return PRESENT && cfg != null && cfg.tweakerooCompat && mc.player != null && mc.gameMode != null
				&& mc.gui.screen() instanceof GameScreenBase gs && !gs.isTyping();
	}

	// Tweakeroo's "hold attack" / "hold use" toggles (tweakHoldAttack / tweakHoldUse). Tweakeroo only
	// presses the keys for them from a mixin at the start of Minecraft.handleKeybinds, which Minecraft
	// skips while a screen is open, so we read the toggles ourselves. Looked up by name: if a
	// Tweakeroo version renames them, these just read as off.
	private static Object holdAttackToggle, holdUseToggle;
	private static java.lang.reflect.Method getBooleanValue;
	private static boolean lookedUp;

	private static void lookUp() {
		lookedUp = true;
		if (!PRESENT) return;
		try {
			Class<?> toggles = Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle");
			holdAttackToggle = toggles.getField("TWEAK_HOLD_ATTACK").get(null);
			holdUseToggle = toggles.getField("TWEAK_HOLD_USE").get(null);
			getBooleanValue = toggles.getMethod("getBooleanValue");
		} catch (Throwable t) {
			holdAttackToggle = holdUseToggle = null;
			MinigamesClient.LOGGER.warn("Minigames: couldn't read Tweakeroo's hold attack/use toggles ({})", t.toString());
		}
	}

	private static boolean isOn(Object toggle) {
		if (toggle == null || getBooleanValue == null) return false;
		try {
			return (Boolean) getBooleanValue.invoke(toggle);
		} catch (Throwable t) {
			return false;
		}
	}

	/** True when Tweakeroo's "hold attack" toggle is on. */
	public static boolean holdAttackOn() {
		if (!lookedUp) lookUp();
		return isOn(holdAttackToggle);
	}

	/** True when Tweakeroo's "hold use" toggle is on. */
	public static boolean holdUseOn() {
		if (!lookedUp) lookUp();
		return isOn(holdUseToggle);
	}

	/** Replaces Tweakeroo's "is a screen open?" check in its periodic clicks. */
	public static Screen screenForPeriodicClicks() {
		Minecraft mc = Minecraft.getInstance();
		if (active(mc)) {
			// Minecraft blocks attacks while a screen is open (missTime 10000); allow this one
			((MinecraftAccessor) mc).minigames$setMissTime(0);
			return null;
		}
		return mc.gui.screen();
	}
}
