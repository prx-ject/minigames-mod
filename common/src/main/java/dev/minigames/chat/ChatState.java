package dev.minigames.chat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.MinigamesState;
import dev.minigames.net.RelayConnection;

/**
 * The relay chat: one shared room for everyone online plus direct messages, across Minecraft
 * servers. Keeps the messages, the unread count and the GIF picker's search results. Game thread only.
 */
public final class ChatState {
	/** Most characters (code points) in one message, as the relay enforces. */
	public static final int MAX_LEN = 256;
	private static final int KEEP = 300;

	public record Media(String url, int w, int h, int bytes) {
	}

	public record Gif(String id, String title, Media preview, Media full) {
	}

	/**
	 * One chat line. to is empty for the shared room; system lines are local notes such as errors;
	 * win lines are the relay's "Name has beaten Name in Game" announcements.
	 */
	public record Msg(String id, String from, long at, String text, Gif gif, ItemCard item, String to, boolean system, boolean win,
			int color, String title) {
		public boolean dm() {
			return !to.isEmpty();
		}

		/** The sender's name colour: a colour from the chip shop if they have one on, else their usual one. */
		public int fromColor() {
			return ChatState.shopColor(color, from);
		}
	}

	/** No shop colour; RAINBOW: the rainbow name. */
	public static final int NO_COLOR = -2, RAINBOW = -1;

	/** A name's colour given its chip-shop colour (an RGB, RAINBOW or NO_COLOR). */
	public static int shopColor(int color, String name) {
		if (color == RAINBOW) {
			float h = (System.currentTimeMillis() % 3000) / 3000f;
			// hue to RGB at 55% saturation, full brightness
			float r = Math.abs(h * 6 - 3) - 1, gg = 2 - Math.abs(h * 6 - 2), bb = 2 - Math.abs(h * 6 - 4);
			r = 0.45f + 0.55f * Math.max(0, Math.min(1, r));
			gg = 0.45f + 0.55f * Math.max(0, Math.min(1, gg));
			bb = 0.45f + 0.55f * Math.max(0, Math.min(1, bb));
			return 0xFF000000 | Math.round(r * 255) << 16 | Math.round(gg * 255) << 8 | Math.round(bb * 255);
		}
		if (color >= 0) return 0xFF000000 | (color & 0xFFFFFF);
		return nameColor(name);
	}

	/** What happened to a message typed into the box. */
	public enum Sent { SENT, EMPTY, TOO_LONG, OFFLINE, NEEDS_NAME, COMMAND }

	private final List<Msg> messages = new ArrayList<>();
	private final Set<String> ids = new HashSet<>();
	private int version;
	private int unread;
	private boolean gifsEnabled;
	private long lastSendAt = -100_000;
	private long viewedAt = -100_000;
	private int localIds;

	// GIF picker
	private final List<Gif> results = new ArrayList<>();
	private int req;
	private String resultsQuery = "";
	private int resultsPage;
	private boolean more, searching;
	private String searchError = "";

	// ----- read by the UI -----

	public List<Msg> messages() {
		return messages;
	}

	/** Changes whenever the message list changes, so the UI can keep its layout until then. */
	public int version() {
		return version;
	}

	public int unread() {
		return unread;
	}

	public boolean gifsEnabled() {
		return gifsEnabled;
	}

	/** Called every frame the Chat tab is on screen: clears the unread count. */
	public void markViewed() {
		viewedAt = MinigamesClient.now();
		unread = 0;
	}

	/** True while the Chat tab is open on screen. */
	public boolean visible() {
		return MinigamesClient.now() - viewedAt < 300;
	}

	public List<Gif> gifResults() {
		return results;
	}

	public boolean gifSearching() {
		return searching;
	}

	public boolean gifMore() {
		return more;
	}

	public String gifError() {
		return searchError;
	}

	public String gifQuery() {
		return resultsQuery;
	}

	/** True if this text mentions me as @name. */
	public static boolean mentionsMe(String text) {
		if (text == null || text.isEmpty()) return false;
		String me = MinigamesState.myName().toLowerCase(Locale.ROOT);
		String t = text.toLowerCase(Locale.ROOT);
		int i = t.indexOf("@" + me);
		while (i >= 0) {
			int end = i + 1 + me.length();
			boolean startOk = i == 0 || !isNameChar(t.charAt(i - 1));
			boolean endOk = end >= t.length() || !isNameChar(t.charAt(end));
			if (startOk && endOk) return true;
			i = t.indexOf("@" + me, i + 1);
		}
		return false;
	}

	public static boolean isNameChar(char c) {
		return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
	}

	public static int length(String text) {
		return text.codePointCount(0, text.length());
	}

	/** Splits "/msg Name text" and "/w Name text" into {name, text}; null if it isn't a DM command. */
	public static String[] dmCommand(String raw) {
		String t = raw.stripLeading();
		String lower = t.toLowerCase(Locale.ROOT);
		for (String cmd : new String[] {"/msg ", "/w ", "/tell ", "/dm "}) {
			if (lower.startsWith(cmd)) {
				String rest = t.substring(cmd.length()).stripLeading();
				int sp = rest.indexOf(' ');
				String name = sp < 0 ? rest : rest.substring(0, sp);
				String text = sp < 0 ? "" : rest.substring(sp + 1);
				return new String[] {name, text};
			}
		}
		return null;
	}

	/** The text part of what's typed (without a /msg Name prefix), for the length counter. */
	public static String body(String raw) {
		String[] dm = dmCommand(raw);
		return dm != null ? dm[1].trim() : raw.trim();
	}

	// ----- sending -----

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** Sends what was typed: shared room, or a DM for /msg Name text. */
	public Sent send(String raw) {
		String to = null, text = raw.trim();
		String[] dm = dmCommand(raw);
		if (dm != null) {
			if (dm[0].isEmpty()) return Sent.NEEDS_NAME;
			to = dm[0];
			text = dm[1].trim();
		}
		if (ItemShare.isMgCommand(text)) {
			String note = ItemShare.runMg(text, to);
			if (note != null) system(note);
			return Sent.COMMAND;
		}
		if (text.isEmpty()) return Sent.EMPTY;
		// a direct link to a picture on a big image site goes as an image, not as text
		String image = imageLink(text);
		if (image != null) text = withoutLink(text, image);
		if (length(text) > MAX_LEN) return Sent.TOO_LONG;
		if (!online()) return Sent.OFFLINE;
		JsonObject m = new JsonObject();
		m.addProperty("t", "chat");
		if (!text.isEmpty() || image == null) m.addProperty("text", text);
		if (image != null) m.addProperty("image", image);
		if (to != null) m.addProperty("to", to);
		MinigamesClient.connection().send(m);
		lastSendAt = MinigamesClient.now();
		return Sent.SENT;
	}

	/**
	 * Sends a line typed into Minecraft's chat in Minigames mode: like {@link #send}, but notes from
	 * /mg commands go to Minecraft's chat instead of the Chat tab.
	 */
	public Sent sendFromMinecraft(String raw) {
		String l = raw.trim().toLowerCase(Locale.ROOT);
		if (l.equals("/msg") || l.equals("/w")) return Sent.NEEDS_NAME;
		String[] dm = dmCommand(raw);
		String to = dm != null ? dm[0] : null;
		String text = dm != null ? dm[1].trim() : raw.trim();
		if (dm != null && to.isEmpty()) return Sent.NEEDS_NAME;
		if (ItemShare.isMgCommand(text)) {
			String note = ItemShare.runMg(text, to);
			if (note != null) MinigamesClient.chat(note);
			return Sent.COMMAND;
		}
		return send(raw);
	}

	/** Shows an item in chat, with an optional message, to everyone or (to set) one player. */
	public Sent sendItem(ItemCard item, String to, String text) {
		String t = text == null ? "" : text.trim();
		if (length(t) > MAX_LEN) return Sent.TOO_LONG;
		if (!online()) return Sent.OFFLINE;
		JsonObject m = new JsonObject();
		m.addProperty("t", "chat");
		if (!t.isEmpty()) m.addProperty("text", t);
		m.add("item", item.toJson());
		if (to != null && !to.isEmpty()) m.addProperty("to", to);
		MinigamesClient.connection().send(m);
		lastSendAt = MinigamesClient.now();
		return Sent.SENT;
	}

	public boolean sendGif(Gif gif, String to) {
		if (!online()) return false;
		JsonObject m = new JsonObject();
		m.addProperty("t", "chat");
		m.addProperty("gif", gif.id());
		if (to != null && !to.isEmpty()) m.addProperty("to", to);
		MinigamesClient.connection().send(m);
		lastSendAt = MinigamesClient.now();
		return true;
	}

	/** Asks the relay for GIFs: trending when q is blank. next = the following page of the same list. */
	public void searchGifs(String q, boolean next) {
		q = q == null ? "" : q.trim();
		if (next && (!more || searching || !q.equalsIgnoreCase(resultsQuery))) return;
		if (!online()) {
			searchError = "Offline";
			return;
		}
		int page = next ? resultsPage + 1 : 1;
		JsonObject m = new JsonObject();
		m.addProperty("t", q.isEmpty() ? "gif_trending" : "gif_search");
		if (!q.isEmpty()) m.addProperty("q", q);
		m.addProperty("page", page);
		m.addProperty("req", ++req);
		MinigamesClient.connection().send(m);
		searching = true;
		searchError = "";
		if (!next) {
			results.clear();
			more = false;
			resultsQuery = q;
			resultsPage = 0;
		}
	}

	// ----- from the relay -----

	public void onWelcome(JsonObject msg) {
		gifsEnabled = bool(msg, "gifs");
	}

	public void onDisconnected() {
		searching = false;
		gifsEnabled = false;
	}

	/** Sent after welcome: the shared room's last messages. Replaces the shared ones we have, keeps DMs. */
	public void onHistory(JsonObject msg) {
		List<Msg> keep = new ArrayList<>();
		for (Msg m : messages) {
			if (m.dm() || m.system()) keep.add(m);
		}
		messages.clear();
		ids.clear();
		if (msg.has("messages") && msg.get("messages").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("messages")) {
				if (!e.isJsonObject()) continue;
				Msg m = parse(e.getAsJsonObject());
				if (m != null && ids.add(m.id())) messages.add(m);
			}
		}
		for (Msg m : keep) {
			if (ids.add(m.id())) messages.add(m);
		}
		messages.sort(Comparator.comparingLong(Msg::at));
		trim();
		version++;
	}

	/** An admin deleted a message: it goes from the list (and the history). */
	public void onDelete(String id) {
		if (id == null || id.isEmpty()) return;
		if (messages.removeIf(m -> id.equals(m.id()))) version++;
	}

		public void onChat(JsonObject msg) {
		Msg m = parse(msg);
		if (m == null || !ids.add(m.id())) return;
		messages.add(m);
		trim();
		version++;

		boolean mine = m.from().equalsIgnoreCase(MinigamesState.myName());
		MinigamesConfig cfg = MinigamesClient.config();
		// mirrored into Minecraft's chat; my own lines come back from the relay once, so they show once
		if (cfg.mirrorChat || (mine && (m.win() || dev.minigames.ChatSwitch.sentRecently()))) dev.minigames.ChatSwitch.mirror(m, mine);
		boolean seen = visible();
		if (m.gif() != null && !seen) dev.minigames.ui.GifHud.push(m.from(), m.gif());
		if (mine) return;
		boolean mention = mentionsMe(m.text());
		if (!seen) unread++;
		if (mention) ding();
		if (!seen && cfg.chatNotifications) {
			String title = m.win() ? "Match result" : m.dm() ? m.from() + " messaged you" : mention ? m.from() + " mentioned you" : m.from() + " in Gamblin Time chat";
			String body = m.item() != null ? "showed " + m.item().label() + (m.text().isEmpty() ? "" : "  " + m.text())
					: m.gif() != null ? "sent a GIF" : m.text();
			MinigamesClient.state().notice(title, body + "  ·  " + MinigamesClient.chatKeyHint(), nameColor(m.from()));
			if (!mention) dev.minigames.Sounds.chatPing();
		}
	}

	public void onGifResults(JsonObject msg) {
		int r = msg.has("req") && msg.get("req").isJsonPrimitive() ? msg.get("req").getAsInt() : -1;
		if (r != req) return; // an older search
		searching = false;
		searchError = str(msg, "error");
		resultsPage = msg.has("page") ? msg.get("page").getAsInt() : resultsPage + 1;
		more = bool(msg, "more");
		if (msg.has("items") && msg.get("items").isJsonArray()) {
			Set<String> have = new HashSet<>();
			for (Gif g : results) have.add(g.id());
			for (JsonElement e : msg.getAsJsonArray("items")) {
				if (!e.isJsonObject()) continue;
				Gif g = parseGif(e.getAsJsonObject());
				if (g != null && have.add(g.id())) results.add(g);
			}
		}
	}

	/**
	 * Relay errors right after I sent a chat message (or about chat) are shown in the chat panel
	 * instead of the menu's error pop-up. Returns true if this one was taken.
	 */
	public boolean takeError(String text) {
		String t = text.toLowerCase(Locale.ROOT);
		boolean chatty = t.contains("sending messages too fast") || t.contains("gif expired");
		if (!chatty && MinigamesClient.now() - lastSendAt > 4000) return false;
		system(text);
		return true;
	}

	/** A local note in the message list, such as an error. */
	public void system(String text) {
		Msg m = new Msg("local-" + (++localIds), "", System.currentTimeMillis(), text, null, null, "", true, false, NO_COLOR, "");
		ids.add(m.id());
		messages.add(m);
		trim();
		version++;
	}

	private void trim() {
		while (messages.size() > KEEP) ids.remove(messages.remove(0).id());
	}

	private static void ding() {
		dev.minigames.Sounds.mention();
	}

	// ----- parsing -----

	private static Msg parse(JsonObject o) {
		String id = str(o, "id");
		String from = str(o, "from");
		if (id.isEmpty() || from.isEmpty()) return null;
		long at = 0;
		try {
			at = o.has("at") ? o.get("at").getAsLong() : System.currentTimeMillis();
		} catch (RuntimeException ignored) {
		}
		Gif gif = o.has("gif") && o.get("gif").isJsonObject() ? parseGif(o.getAsJsonObject("gif")) : null;
		ItemCard item = o.has("item") && o.get("item").isJsonObject() ? ItemCard.fromJson(o.getAsJsonObject("item")) : null;
		String text = str(o, "text");
		String image = str(o, "image");
		if (gif == null && !image.isEmpty() && GifCache.imageLinkAllowed(image)) {
			Media media = new Media(image, 0, 0, 0);
			gif = new Gif("link:" + image, "", media, media);
			text = withoutLink(text, image);
		}
		if (text.isEmpty() && gif == null && item == null) return null;
		boolean win = "win".equals(str(o, "kind")) && !text.isEmpty() && gif == null && item == null;
		int color = NO_COLOR;
		try {
			if (o.has("color") && o.get("color").isJsonPrimitive()) color = Math.max(RAINBOW, o.get("color").getAsInt());
		} catch (RuntimeException ignored) {
		}
		String title = str(o, "title");
		if (title.length() > 24) title = title.substring(0, 24);
		return new Msg(id, from, at, text, gif, item, win ? "" : str(o, "to"), false, win, color, title);
	}

	/** The first direct picture link (Imgur, Discord, Tenor, Giphy, Klipy) in a line, or null. */
	public static String imageLink(String text) {
		for (String word : text.split("\\s+")) {
			if (!word.startsWith("https://")) continue;
			String w = word;
			if (w.toLowerCase(Locale.ROOT).startsWith("https://i.imgur.com/") && w.toLowerCase(Locale.ROOT).endsWith(".gifv")) w = w.substring(0, w.length() - 1);
			if (GifCache.imageLinkAllowed(w)) return w;
		}
		return null;
	}

	private static String withoutLink(String text, String link) {
		StringBuilder out = new StringBuilder();
		boolean removed = false;
		for (String word : text.split("\\s+")) {
			if (word.isEmpty()) continue;
			String w = word.toLowerCase(Locale.ROOT).startsWith("https://i.imgur.com/") && word.toLowerCase(Locale.ROOT).endsWith(".gifv") ? word.substring(0, word.length() - 1) : word;
			if (!removed && w.equals(link)) {
				removed = true;
				continue;
			}
			if (out.length() > 0) out.append(' ');
			out.append(word);
		}
		return out.toString();
	}

	private static Gif parseGif(JsonObject o) {
		String id = str(o, "id");
		Media preview = media(o.get("preview")), full = media(o.get("full"));
		if (id.isEmpty() || (preview == null && full == null)) return null;
		if (preview == null) preview = full;
		if (full == null) full = preview;
		return new Gif(id, str(o, "title"), preview, full);
	}

	private static Media media(JsonElement e) {
		if (e == null || !e.isJsonObject()) return null;
		JsonObject o = e.getAsJsonObject();
		String url = str(o, "url");
		if (!GifCache.allowedUrl(url)) return null;
		return new Media(url, num(o, "w"), num(o, "h"), num(o, "bytes"));
	}

	private static int num(JsonObject o, String k) {
		try {
			return o.has(k) ? o.get(k).getAsInt() : 0;
		} catch (RuntimeException e) {
			return 0;
		}
	}

	private static boolean bool(JsonObject o, String k) {
		try {
			return o.has(k) && o.get(k).getAsBoolean();
		} catch (RuntimeException e) {
			return false;
		}
	}

	private static String str(JsonObject o, String k) {
		JsonElement e = o.get(k);
		if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return "";
		return e.getAsString();
	}

	// ----- colours -----

	private static final int[] NAME_COLORS = {0xFF9479FF, 0xFF4FC3F7, 0xFFFF6B9A, 0xFF3DDC97, 0xFFFFB547, 0xFFB388FF, 0xFF64FFDA,
			0xFFFF8A65, 0xFF81D4FA, 0xFFF48FB1, 0xFFAED581, 0xFFFFD54F};

	/** A stable colour per player name. */
	public static int nameColor(String name) {
		return NAME_COLORS[Math.floorMod(name.toLowerCase(Locale.ROOT).hashCode() * 31 + 7, NAME_COLORS.length)];
	}
}
