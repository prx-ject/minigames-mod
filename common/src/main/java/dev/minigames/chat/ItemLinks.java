package dev.minigames.chat;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Items mirrored into Minecraft's chat carry a short key in their text style's insertion
 * ("minigames:item:12"). Clicking one looks the card up here and opens the item pop-up.
 */
public final class ItemLinks {
	public static final String PREFIX = "minigames:item:";
	private static final int KEEP = 200;

	public record Link(ItemCard card, String from) {
	}

	private static final Map<String, Link> LINKS = new LinkedHashMap<>(16, 0.75f, false) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Link> eldest) {
			return size() > KEEP;
		}
	};
	private static int next;

	private ItemLinks() {
	}

	/** Remembers a card shown in Minecraft's chat; returns the insertion text for its label. */
	public static synchronized String register(ItemCard card, String from) {
		String key = PREFIX + (++next);
		LINKS.put(key, new Link(card, from == null ? "" : from));
		return key;
	}

	/** The newest key handed out (the CI screenshot check opens it). */
	public static synchronized String last() {
		return PREFIX + next;
	}

	/** The card for a clicked label's insertion text, or null. */
	public static synchronized Link find(String insertion) {
		return insertion == null || !insertion.startsWith(PREFIX) ? null : LINKS.get(insertion);
	}

	/** Opens the pop-up for a clicked label. Returns true if the click was one of ours. */
	public static boolean open(String insertion) {
		Link l = find(insertion);
		if (l == null) return false;
		dev.minigames.mc.Mc.setScreen(new dev.minigames.ui.ItemPopupScreen(dev.minigames.mc.Mc.screen(), l.card(), l.from()));
		return true;
	}
}
