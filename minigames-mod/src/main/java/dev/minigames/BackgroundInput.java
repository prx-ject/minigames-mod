package dev.minigames;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.mixin.MinecraftAccessor;
import dev.minigames.ui.UiScreen;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Lets the player act in the world while a Minigames screen is open (each part behind a toggle):
 * movement keys keep working, and clicks outside the panel attack or use the held item.
 *
 * <p>Minecraft stops reading key bindings while any screen is open, so each tick this copies the
 * physical state of the movement keys into their key mappings, and releases them again as soon as
 * it stops (screen closed, toggle off, or typing in a text box), so the player never keeps walking.
 */
public final class BackgroundInput {
	private static boolean moving;
	/** Last state written into each movement mapping, so toggle-style mappings (toggle sprint/sneak) only flip on real presses. */
	private static final boolean[] written = new boolean[7];
	private static boolean attackHeld, useHeld;
	private static Object lastScreen;

	private BackgroundInput() {
	}

	private static KeyMapping[] movementKeys(Minecraft mc) {
		var o = mc.options;
		return new KeyMapping[] {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keySprint};
	}

	/** Called at the end of every client tick. */
	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		MinigamesConfig cfg = MinigamesClient.config();
		boolean ourScreen = mc.gui.screen() instanceof UiScreen;
		boolean active = cfg != null && cfg.moveWhilePlaying && ourScreen && mc.player != null
				&& !((UiScreen) mc.gui.screen()).isTyping();

		KeyMapping[] keys = movementKeys(mc);
		if (mc.gui.screen() != lastScreen) {
			// opening a screen releases every key mapping, so start over from "nothing written"
			lastScreen = mc.gui.screen();
			java.util.Arrays.fill(written, false);
		}
		if (active) {
			for (int i = 0; i < keys.length; i++) {
				boolean down = isPhysicallyDown(keys[i]);
				if (down != written[i]) {
					keys[i].setDown(down);
					written[i] = down;
				}
			}
			moving = true;
		} else if (moving) {
			// stop: release everything we pressed (vanilla takes over again once the screen closes)
			for (int i = 0; i < keys.length; i++) {
				if (written[i]) keys[i].setDown(false);
				written[i] = false;
			}
			moving = false;
		}

		// held attack (mining) and held use
		boolean world = cfg != null && cfg.attackOutside && ourScreen && mc.player != null && mc.gameMode != null;
		if (attackHeld) {
			if (!world || !mc.mouseHandler.isLeftPressed()) {
				attackHeld = false;
				if (mc.player != null && mc.gameMode != null) mc.gameMode.stopDestroyBlock();
			} else {
				MinecraftAccessor acc = (MinecraftAccessor) mc;
				acc.minigames$setMissTime(0);
				acc.minigames$continueAttack(true);
			}
		}
		if (useHeld && (!world || !mc.mouseHandler.isRightPressed())) {
			useHeld = false;
			boolean tweakerooHolding = TweakerooCompat.active(mc) && (mc.options.keyUse.isDown() || TweakerooCompat.holdUseOn());
			if (!tweakerooHolding && mc.player != null && mc.gameMode != null && mc.player.isUsingItem()) mc.gameMode.releaseUsingItem(mc.player);
		}

		tweakerooHolds(mc);
	}

	private static boolean tweakAttacking, tweakUsing;

	/**
	 * Tweakeroo's "periodic hold attack/use" press the attack/use key mappings instead of clicking.
	 * Minecraft ignores key mappings while a screen is open, so with the Tweakeroo switch on this
	 * does what Minecraft would do with them. (With a screen open, only Tweakeroo sets these.)
	 */
	private static void tweakerooHolds(Minecraft mc) {
		boolean compat = TweakerooCompat.active(mc);
		if (compat) {
			// clicks queued by Tweakeroo would otherwise all fire at once when the screen closes
			while (mc.options.keyAttack.consumeClick()) {
			}
			while (mc.options.keyUse.consumeClick()) {
			}
		}
		MinecraftAccessor acc = (MinecraftAccessor) mc;
		// Key held by Tweakeroo's periodic hold (key mapping set), or its hold toggle (which only
		// presses the key inside handleKeybinds, skipped while a screen is open).
		boolean holdAttackToggle = TweakerooCompat.holdAttackOn();
		boolean holdUseToggle = TweakerooCompat.holdUseOn();
		if (compat && (mc.options.keyAttack.isDown() || holdAttackToggle)) {
			acc.minigames$setMissTime(0);
			acc.minigames$continueAttack(true);
			tweakAttacking = true;
		} else if (tweakAttacking) {
			tweakAttacking = false;
			// with the toggle still on, vanilla + Tweakeroo carry on once the screen closes
			if (!attackHeld && !holdAttackToggle && mc.player != null && mc.gameMode != null) mc.gameMode.stopDestroyBlock();
		}
		if (compat && (mc.options.keyUse.isDown() || holdUseToggle)) {
			// vanilla's held-use path from handleKeybinds: use again once the delay runs out, never release
			if (!mc.player.isUsingItem() && acc.minigames$getRightClickDelay() == 0) acc.minigames$startUseItem();
			tweakUsing = true;
		} else if (tweakUsing) {
			tweakUsing = false;
			if (!useHeld && !holdUseToggle && mc.player != null && mc.gameMode != null && mc.player.isUsingItem()) {
				mc.gameMode.releaseUsingItem(mc.player);
			}
		}
	}

	private static boolean isPhysicallyDown(KeyMapping km) {
		InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(km);
		if (key == null || key == InputConstants.UNKNOWN) return false;
		Minecraft mc = Minecraft.getInstance();
		return switch (key.getType()) {
			case KEYBOARD -> InputConstants.isKeyDown(key.getValue());
			case MOUSE -> key.getValue() == InputConstants.MOUSE_BUTTON_LEFT ? mc.mouseHandler.isLeftPressed()
					: key.getValue() == InputConstants.MOUSE_BUTTON_RIGHT ? mc.mouseHandler.isRightPressed()
					: key.getValue() == InputConstants.MOUSE_BUTTON_MIDDLE && mc.mouseHandler.isMiddlePressed();
			default -> false;
		};
	}

	/**
	 * A click outside the panel of one of our screens. Returns true if it was turned into an attack
	 * or a use (the screen should then ignore it).
	 */
	public static boolean click(int button) {
		Minecraft mc = Minecraft.getInstance();
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null || !cfg.attackOutside || mc.player == null || mc.gameMode == null) return false;
		MinecraftAccessor acc = (MinecraftAccessor) mc;
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			acc.minigames$setMissTime(0);
			acc.minigames$startAttack();
			attackHeld = true;
			return true;
		}
		if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
			acc.minigames$startUseItem();
			useHeld = true;
			return true;
		}
		return false;
	}
}
