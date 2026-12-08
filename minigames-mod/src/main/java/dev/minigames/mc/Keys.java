package dev.minigames.mc;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/** The mod's key binds (Fabric 26.3). */
public final class Keys {
	static KeyMapping open, focus, chat, showItem, james, jamesWorse;

	private Keys() {
	}

	static void register() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("minigames", "main"));
		open = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_G, category));
		focus = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.focus", InputConstants.Type.KEYBOARD, InputConstants.KEY_LALT, category));
		// "Open Minigames chat": unbound until the player picks a key (InputConstants.UNKNOWN, never -1)
		chat = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.chat", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), category));
		// "Show item in Minigames chat": unbound until the player picks a key
		showItem = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.show_item", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), category));
		// James Mode toggles get their own section in Controls, unbound until the player picks a key.
		// Unbound must be InputConstants.UNKNOWN: a raw -1 crashes 26.3 on world join (KeyMapping.setAll
		// reads the key-state buffer at index -1).
		KeyMapping.Category jamesCategory = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("minigames", "james"));
		InputConstants.Key none = InputConstants.UNKNOWN;
		james = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.james", none.getType(), none.getValue(), jamesCategory));
		jamesWorse = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.james_worse", none.getType(), none.getValue(), jamesCategory));
	}

	/** 1.14.0 registered the James keys at key code -1, which options.txt may have kept: put them back to unbound. */
	static void fixBrokenBindings() {
		for (KeyMapping km : new KeyMapping[] {james, jamesWorse}) {
			InputConstants.Key k = KeyMappingHelper.getBoundKeyOf(km);
			if (k != null && k != InputConstants.UNKNOWN && k.getType() == InputConstants.Type.KEYBOARD && k.getValue() < 0) {
				km.setKey(InputConstants.UNKNOWN);
			}
		}
	}

	public static String openName() {
		return open == null ? "G" : open.getTranslatedKeyMessage().getString();
	}

	/** "press K" for the chat key when it's bound, otherwise the menu key. */
	public static String chatHint() {
		if (chat != null && !chat.isUnbound()) return "press " + chat.getTranslatedKeyMessage().getString();
		return "press " + openName();
	}

	public static String focusName() {
		return focus == null ? "Left Alt" : focus.getTranslatedKeyMessage().getString();
	}

	/** True if this key press is the "focus the pinned match" key. */
	public static boolean focusMatches(KeyEvent event) {
		return focus != null && focus.matches(event.raw());
	}

	static boolean showItemMatches(net.minecraft.client.input.KeyEvent event) {
		return showItem != null && !showItem.isUnbound() && showItem.matches(event);
	}
}
