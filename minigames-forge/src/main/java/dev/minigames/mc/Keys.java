package dev.minigames.mc;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;

/** The mod's key binds (Forge 1.20.1). */
public final class Keys {
	private static final String MAIN = "key.categories.minigames", JAMES = "key.categories.minigames_james";

	static final KeyMapping open = new KeyMapping("key.minigames.open", InputConstants.Type.KEYSYM, InputConstants.KEY_G, MAIN);
	static final KeyMapping focus = new KeyMapping("key.minigames.focus", InputConstants.Type.KEYSYM, InputConstants.KEY_LALT, MAIN);
	// unbound until the player picks a key
	static final KeyMapping chat = new KeyMapping("key.minigames.chat", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), MAIN);
	static final KeyMapping showItem = new KeyMapping("key.minigames.show_item", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), MAIN);
	static final KeyMapping james = new KeyMapping("key.minigames.james", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), JAMES);
	static final KeyMapping jamesWorse = new KeyMapping("key.minigames.james_worse", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), JAMES);

	private Keys() {
	}

	static void register(RegisterKeyMappingsEvent event) {
		for (KeyMapping k : new KeyMapping[] {open, focus, chat, showItem, james, jamesWorse}) event.register(k);
	}

	public static String openName() {
		return open.getTranslatedKeyMessage().getString();
	}

	/** "press K" for the chat key when it's bound, otherwise the menu key. */
	public static String chatHint() {
		if (!chat.isUnbound()) return "press " + chat.getTranslatedKeyMessage().getString();
		return "press " + openName();
	}

	public static String focusName() {
		return focus.getTranslatedKeyMessage().getString();
	}

	/** True if this key press is the "focus the pinned match" key. */
	public static boolean focusMatches(KeyEvent event) {
		return !focus.isUnbound() && focus.matches(event.key(), event.scancode());
	}

	static boolean showItemMatches(int key, int scancode) {
		return !showItem.isUnbound() && showItem.matches(key, scancode);
	}
}
