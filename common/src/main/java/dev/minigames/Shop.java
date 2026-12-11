package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * The chip shop, kept on the relay: cosmetics bought with chips (a name colour for chat, a title, card
 * backs). The relay keeps what each player owns and has on, and adds the colour and title to their chat
 * lines and profile. Game thread only.
 */
public final class Shop {
	public static final String[] KINDS = {"color", "title", "cardback"};

	/** value: an RGB colour (or -1 for the rainbow) for colours, the text for titles, the back's id for card backs. */
	public record Item(String id, String kind, String name, int price, int color, String text) {
	}

	private final List<Item> items = new ArrayList<>();
	private final Set<String> owned = new HashSet<>();
	private final Map<String, String> equipped = new HashMap<>();
	private boolean known, pending;
	private long pendingAt;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public boolean known() {
		return known;
	}

	public List<Item> items() {
		return Collections.unmodifiableList(items);
	}

	public boolean owns(String id) {
		return owned.contains(id);
	}

	/** The item id worn for a kind, or null. */
	public String equipped(String kind) {
		return equipped.get(kind);
	}

	public boolean busy() {
		return pending && online() && MinigamesClient.now() - pendingAt < 5000;
	}

	public void request() {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "shop_info");
		MinigamesClient.connection().send(m);
	}

	public void buy(String id) {
		if (!online() || busy()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "shop_buy");
		m.addProperty("id", id);
		MinigamesClient.connection().send(m);
		pending = true;
		pendingAt = MinigamesClient.now();
	}

	/** Puts an owned item on, or takes the kind off with a null id. */
	public void equip(String kind, String id) {
		if (!online() || busy()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "shop_equip");
		m.addProperty("kind", kind);
		if (id == null) m.add("id", com.google.gson.JsonNull.INSTANCE);
		else m.addProperty("id", id);
		MinigamesClient.connection().send(m);
		pending = true;
		pendingAt = MinigamesClient.now();
	}

	void onConnected() {
		pending = false;
		request();
	}

	void onError() {
		pending = false;
	}

	/** The shop from the relay (also used by the CI screenshot check). */
	public void onShop(JsonObject msg) {
		pending = false;
		known = true;
		try {
			if (msg.has("items") && msg.get("items").isJsonArray()) {
				items.clear();
				for (JsonElement e : msg.getAsJsonArray("items")) {
					JsonObject o = e.getAsJsonObject();
					String kind = o.get("kind").getAsString();
					int color = 0;
					String text = "";
					JsonElement v = o.get("value");
					if (v != null && v.isJsonPrimitive()) {
						if ("color".equals(kind)) color = v.getAsInt();
						else text = v.getAsString();
					}
					items.add(new Item(o.get("id").getAsString(), kind, o.get("name").getAsString(), o.get("price").getAsInt(), color, text));
				}
			}
			owned.clear();
			if (msg.has("owned") && msg.get("owned").isJsonArray()) {
				for (JsonElement e : msg.getAsJsonArray("owned")) owned.add(e.getAsString());
			}
			equipped.clear();
			if (msg.has("equipped") && msg.get("equipped").isJsonObject()) {
				JsonObject eq = msg.getAsJsonObject("equipped");
				for (String k : KINDS) {
					JsonElement e = eq.get(k);
					if (e != null && !e.isJsonNull()) equipped.put(k, e.getAsString());
				}
			}
		} catch (RuntimeException ignored) {
		}
		dev.minigames.ui.Cards.useBack(backId());
	}

	/** The card back I have on ("" for the standard red). */
	public String backId() {
		String id = equipped.get("cardback");
		if (id == null) return "";
		for (Item i : items) if (i.id().equals(id)) return i.text();
		return "";
	}
}
