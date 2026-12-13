package dev.minigames;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Admin tools. A player signs in with the key the relay's config.json gives them ("/mgadmin login KEY");
 * the key is kept on this computer and sent again on every connect. Only after the relay says yes does
 * the Admin panel show up. Also handles what admins send to everyone: announcements, pranks, deleted
 * chat messages. Game thread only.
 */
public final class Admin {
	public record Player(String name, int chips, Long mutedUntil, List<String> playing, String role) {
	}

	public record Match(String id, String game, List<String> players, int pot, int ageSeconds, boolean vsAi) {
	}

	public record Mark(String name, long until, String reason) {
	}

	public record LogEntry(long at, String by, String act, String target, String detail) {
	}

	/** Someone added in the Staff tab. perms only matter for mods. */
	public record Staff(String id, String name, String uuid, String role, List<String> perms, String by, boolean delivered, boolean online) {
		public String label() {
			return name.isEmpty() ? uuid.substring(0, 8) + "..." : name;
		}
	}

	/** An admin from the relay's config.json (can't be changed in game). */
	public record Owner(String name, String role) {
	}

	/** A key the relay just made for new staff: shown once to the admin who added them. */
	public record NewKey(String id, String who, String key, boolean delivered) {
	}

	/** What a mod can be allowed to do: relay permission id and its label. */
	public static final String[][] PERMS = {{"chat", "Mute, delete chat, announce"}, {"kick", "Kick"}, {"ban", "Ban"}, {"chips", "Chips and jackpot"},
			{"pranks", "Pranks"}, {"matches", "End matches"}, {"games", "Switch games off"}, {"scores", "Wipe scores"}};

	/** "admin", "mod", or "" (not signed in). */
	private String role = "";
	private java.util.Set<String> perms = java.util.Set.of();
	private List<Staff> staff = List.of();
	private List<Owner> owners = List.of();
	private NewKey newKey;
	private List<Player> players = List.of();
	private List<Match> matches = List.of();
	private List<Mark> bans = List.of();
	private List<Mark> mutes = List.of();
	private List<String> disabled = List.of();
	private List<String> boards = List.of();
	private int jackpot;
	private final List<LogEntry> log = new ArrayList<>();
	private long stateAt;
	private long askedAt = -100_000;
	private String lastResult = "";
	private boolean lastOk;
	private long lastResultAt = -100_000;

	public String role() {
		return role;
	}

	public boolean isAdmin() {
		return !role.isEmpty();
	}

	/** Full admin: everything, including the Staff tab. A "mod" only has the permissions an admin gave them. */
	public boolean isFullAdmin() {
		return role.equals("admin");
	}

	public boolean can(String perm) {
		return isFullAdmin() || (role.equals("mod") && perms.contains(perm));
	}

	public List<Staff> staff() {
		return staff;
	}

	public List<Owner> owners() {
		return owners;
	}

	public NewKey newKey() {
		return newKey;
	}

	public void forgetNewKey() {
		newKey = null;
	}

	public List<Player> players() {
		return players;
	}

	public List<Match> matches() {
		return matches;
	}

	public List<Mark> bans() {
		return bans;
	}

	public List<Mark> mutes() {
		return mutes;
	}

	public List<String> disabled() {
		return disabled;
	}

	public List<String> boards() {
		return boards;
	}

	public int jackpot() {
		return jackpot;
	}

	public List<LogEntry> log() {
		return log;
	}

	public long stateAt() {
		return stateAt;
	}

	/** The relay's answer to the last action ("" when none lately). */
	public String lastResult() {
		return MinigamesClient.now() - lastResultAt < 4000 ? lastResult : "";
	}

	public boolean lastOk() {
		return lastOk;
	}

	// ----- talking to the relay -----

	public void onConnected() {
		role = "";
		String key = MinigamesClient.config().adminKey;
		if (key != null && !key.isBlank()) sendLogin(key);
	}

	private static void sendLogin(String key) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "admin_login");
		m.addProperty("key", key);
		MinigamesClient.connection().send(m);
	}

	/** Asks for the player list, matches and bans (at most every 2 seconds unless forced). */
	public void refresh(boolean force) {
		if (!isAdmin() || MinigamesClient.connection().status() != RelayConnection.Status.ONLINE) return;
		long now = MinigamesClient.now();
		if (!force && now - askedAt < 2000) return;
		askedAt = now;
		JsonObject m = new JsonObject();
		m.addProperty("t", "admin_state");
		MinigamesClient.connection().send(m);
		if (log.isEmpty()) {
			JsonObject l = new JsonObject();
			l.addProperty("t", "admin_log");
			MinigamesClient.connection().send(l);
		}
	}

	/** Sends one admin action, e.g. act("mute", "name", "Steve", "minutes", 10). */
	public void act(String act, Object... kv) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "admin_act");
		m.addProperty("act", act);
		for (int i = 0; i + 1 < kv.length; i += 2) {
			String k = String.valueOf(kv[i]);
			Object v = kv[i + 1];
			if (v instanceof Number n) m.addProperty(k, n);
			else if (v instanceof Boolean b) m.addProperty(k, b);
			else if (v != null) m.addProperty(k, String.valueOf(v));
		}
		MinigamesClient.connection().send(m);
	}

	/** Like act, but values may be JSON (for lists). */
	public void actJson(String act, Object... kv) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "admin_act");
		m.addProperty("act", act);
		for (int i = 0; i + 1 < kv.length; i += 2) {
			String k = String.valueOf(kv[i]);
			Object v = kv[i + 1];
			if (v instanceof JsonElement j) m.add(k, j);
			else if (v instanceof Number n) m.addProperty(k, n);
			else if (v instanceof Boolean b) m.addProperty(k, b);
			else if (v != null) m.addProperty(k, String.valueOf(v));
		}
		MinigamesClient.connection().send(m);
	}

	public void onMessage(String type, JsonObject msg) {
		switch (type) {
			case "admin" -> {
				boolean ok = msg.has("ok") && msg.get("ok").getAsBoolean();
				if (ok) {
					boolean was = isAdmin();
					String before = role;
					role = str(msg, "role");
					perms = new java.util.HashSet<>(strings(msg, "perms"));
					if (!was) MinigamesClient.chat("Signed in as " + role + ". Open the panel with the Admin button in the menu.");
					else if (!before.equals(role)) MinigamesClient.chat("You're now " + (role.equals("mod") ? "a mod" : "an admin") + " in Gamblin Time.");
					refresh(true);
				} else if (msg.has("removed") && msg.get("removed").getAsBoolean()) {
					role = "";
					perms = java.util.Set.of();
					MinigamesConfig cfg = MinigamesClient.config();
					cfg.adminKey = "";
					cfg.save();
					MinigamesClient.chat("Your Gamblin Time staff access was removed.");
				} else {
					role = "";
					MinigamesClient.chat("That admin key wasn't accepted.");
				}
			}
			case "admin_key" -> {
				// an admin added me in the Staff tab: keep the key and sign in with it
				String key = str(msg, "key");
				if (key.isEmpty()) return;
				MinigamesConfig cfg = MinigamesClient.config();
				cfg.adminKey = key;
				cfg.save();
				String by = str(msg, "by");
				MinigamesClient.chat((by.isEmpty() ? "An admin" : by) + " made you " + ("mod".equals(str(msg, "role")) ? "a mod" : "an admin") + " in Gamblin Time.");
				sendLogin(key);
			}
			case "staff_key" -> {
				newKey = new NewKey(str(msg, "id"), str(msg, "who"), str(msg, "key"), msg.has("delivered") && msg.get("delivered").getAsBoolean());
			}
			case "admin_state" -> onState(msg);
			case "admin_log" -> {
				log.clear();
				if (msg.has("entries") && msg.get("entries").isJsonArray()) {
					for (JsonElement e : msg.getAsJsonArray("entries")) log.add(entry(e.getAsJsonObject()));
				}
			}
			case "admin_log_add" -> {
				if (msg.has("entry") && msg.get("entry").isJsonObject()) {
					log.add(entry(msg.getAsJsonObject("entry")));
					while (log.size() > 300) log.remove(0);
				}
			}
			case "admin_done" -> {
				lastOk = msg.has("ok") && msg.get("ok").getAsBoolean();
				lastResult = lastOk ? "Done" : str(msg, "msg");
				lastResultAt = MinigamesClient.now();
			}
			default -> {
			}
		}
	}

	private void onState(JsonObject msg) {
		try {
			List<Player> ps = new ArrayList<>();
			for (JsonElement e : arr(msg, "players")) {
				JsonObject o = e.getAsJsonObject();
				Long muted = o.has("muted") && !o.get("muted").isJsonNull() ? o.get("muted").getAsLong() : null;
				ps.add(new Player(str(o, "name"), o.has("chips") ? o.get("chips").getAsInt() : 0, muted, strings(o, "playing"), str(o, "role")));
			}
			ps.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
			List<Match> ms = new ArrayList<>();
			for (JsonElement e : arr(msg, "matches")) {
				JsonObject o = e.getAsJsonObject();
				ms.add(new Match(str(o, "id"), str(o, "game"), strings(o, "players"), num(o, "pot"), num(o, "age"),
						o.has("vsAi") && o.get("vsAi").getAsBoolean()));
			}
			players = ps;
			matches = ms;
			bans = marks(msg, "bans");
			mutes = marks(msg, "mutes");
			disabled = strings(msg, "disabled");
			boards = strings(msg, "boards");
			jackpot = num(msg, "jackpot");
			if (msg.has("staff")) {
				List<Staff> st = new ArrayList<>();
				for (JsonElement e : arr(msg, "staff")) {
					JsonObject o = e.getAsJsonObject();
					st.add(new Staff(str(o, "id"), str(o, "name"), str(o, "uuid"), str(o, "role"), strings(o, "perms"), str(o, "by"),
							o.has("delivered") && o.get("delivered").getAsBoolean(), o.has("online") && o.get("online").getAsBoolean()));
				}
				staff = st;
				List<Owner> ow = new ArrayList<>();
				for (JsonElement e : arr(msg, "owners")) ow.add(new Owner(str(e.getAsJsonObject(), "name"), str(e.getAsJsonObject(), "role")));
				owners = ow;
			}
			stateAt = MinigamesClient.now();
		} catch (RuntimeException ignored) {
		}
	}

	// ----- /mgadmin -----

	/** "/mgadmin" opens the panel; "/mgadmin login KEY" signs in; "/mgadmin logout" forgets the key. */
	public void command(String args) {
		String a = args == null ? "" : args.trim();
		MinigamesConfig cfg = MinigamesClient.config();
		if (a.toLowerCase().startsWith("login")) {
			String key = a.substring(5).trim();
			if (key.isEmpty()) {
				MinigamesClient.chat("Usage: /mgadmin login <key>");
				return;
			}
			cfg.adminKey = key;
			cfg.save();
			if (MinigamesClient.connection().status() == RelayConnection.Status.ONLINE) sendLogin(key);
			else MinigamesClient.chat("Key saved. You'll be signed in when the relay connects.");
			return;
		}
		if (a.equalsIgnoreCase("logout")) {
			cfg.adminKey = "";
			cfg.save();
			role = "";
			MinigamesClient.chat("Signed out of admin. The key is forgotten on this computer.");
			return;
		}
		if (!isAdmin()) {
			MinigamesClient.chat("Not signed in as an admin. Use /mgadmin login <key>.");
			return;
		}
		// after the chat screen closes
		MinigamesClient.runLater(50, () -> dev.minigames.mc.Mc.setScreen(new dev.minigames.ui.AdminScreen()));
	}

	// ----- from admins to everyone -----

	/** An admin's announcement: a big notice and a chat line. */
	public static void onAnnounce(JsonObject msg) {
		String text = str(msg, "text");
		if (text.isEmpty()) return;
		MinigamesClient.state().noticeAlways("Announcement", text, 0xFFFFD770);
		MinigamesClient.chat("Announcement from " + str(msg, "from") + ": " + text);
		Sounds.gameAlert();
	}

	/** A prank from an admin (when this player allows them). */
	public static void onPrank(JsonObject msg) {
		String effect = str(msg, "effect");
		if (effect.equals("stop")) {
			Pranks.stopAll();
			return;
		}
		if (!MinigamesClient.config().allowPranks) return;
		String from = str(msg, "from");
		if (!from.isEmpty() && !effect.equals("timeout")) {
			// a prank someone paid for: say who, once it's over
			MinigamesClient.runLater(effect.equals("sound") ? 1500 : 5500,
					() -> MinigamesClient.state().noticeAlways("Pranked!", from + " paid chips to prank you", 0xFFB388FF));
		} else if (!from.isEmpty()) {
			MinigamesClient.chat(from + " paid chips to time you out");
		}
		boolean forever = msg.has("forever") && msg.get("forever").getAsBoolean();
		long ms = forever ? Pranks.FOREVER_MS : Math.max(3, Math.min(600, num(msg, "seconds"))) * 1000L;
		switch (effect) {
			case "james" -> MinigamesConfig.startPrank(false, ms);
			case "james_worse" -> MinigamesConfig.startPrank(true, ms);
			case "notice" -> {
				String title = str(msg, "title");
				MinigamesClient.state().noticeAlways(title.isEmpty() ? "Gamblin Time" : title, str(msg, "text"), 0xFFFFD770);
				Sounds.alert();
			}
			case "sound" -> {
				String id = str(msg, "sound");
				if (id.isEmpty()) Pranks.sound();
				else Pranks.sound(id, msg.has("behind") && msg.get("behind").getAsBoolean(), msg.has("pitch") ? msg.get("pitch").getAsFloat() : 1f);
			}
			case "dinnerbone", "hotbar", "potato", "herobrine" -> Pranks.start(effect, ms);
			case "jumpscare" -> Pranks.jumpscare();
			case "all" -> {
				// everything that runs on a timer at once (not Time out, which would end the fun)
				MinigamesConfig.startPrank(true, ms);
				for (String e : new String[] {"dinnerbone", "hotbar", "potato", "herobrine"}) Pranks.start(e, ms);
				Pranks.sound();
			}
			case "timeout" -> net.minecraft.client.Minecraft.getInstance().execute(dev.minigames.mc.Mc::fakeTimeout);
			default -> {
			}
		}
	}

	/** The relay's word on a mute (shown as a notice). */
	public static void onModeration(JsonObject msg) {
		String text = str(msg, "text");
		if (!text.isEmpty()) MinigamesClient.state().noticeAlways("Gamblin Time", text, 0xFFFF5C5C);
	}

	// ----- json helpers -----

	private static LogEntry entry(JsonObject o) {
		return new LogEntry(o.has("at") ? o.get("at").getAsLong() : 0, str(o, "by"), str(o, "act"), str(o, "target"), str(o, "detail"));
	}

	private static List<Mark> marks(JsonObject msg, String key) {
		List<Mark> out = new ArrayList<>();
		for (JsonElement e : arr(msg, key)) {
			JsonObject o = e.getAsJsonObject();
			out.add(new Mark(str(o, "name"), o.has("until") ? o.get("until").getAsLong() : 0, str(o, "reason")));
		}
		return out;
	}

	private static JsonArray arr(JsonObject o, String key) {
		return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
	}

	private static List<String> strings(JsonObject o, String key) {
		List<String> out = new ArrayList<>();
		for (JsonElement e : arr(o, key)) out.add(e.getAsString());
		return out;
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private static int num(JsonObject o, String key) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0;
		} catch (RuntimeException e) {
			return 0;
		}
	}
}
