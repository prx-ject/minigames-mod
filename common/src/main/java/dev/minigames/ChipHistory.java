package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Where a player's chips came from, kept by the relay: one line per bet, win, gift or top-up, newest first,
 * plus totals per game. Game thread only.
 */
public final class ChipHistory {
	/** One change: what it was for, chips taken and paid, the balance after, and who sent or got them. */
	public record Line(long at, String game, long bet, long win, long balance, String who) {
		public long net() {
			return win - bet;
		}
	}

	/** Everything one game has taken and paid this player. */
	public record Total(String game, long bet, long win, int plays) {
		public long net() {
			return win - bet;
		}
	}

	/** Something that stands out, like a big gain in a short time. */
	public record Flag(String kind, String text) {
	}

	private String name = "";
	private long chips = -1;
	private final List<Line> lines = new ArrayList<>();
	private final List<Total> totals = new ArrayList<>();
	private final List<Flag> flags = new ArrayList<>();
	private boolean known;
	private String asked = "";
	private long askedAt;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** Asks for a player's history (null for your own). */
	public void request(String who) {
		asked = who == null ? "" : who;
		askedAt = MinigamesClient.now();
		known = false;
		lines.clear();
		totals.clear();
		flags.clear();
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "chip_history");
		if (who != null) m.addProperty("name", who);
		MinigamesClient.connection().send(m);
	}

	/** True once the answer for the last request came in. */
	public boolean known() {
		return known;
	}

	/** True while waiting for an answer (an old relay never sends one). */
	public boolean waiting() {
		return !known && online() && MinigamesClient.now() - askedAt < 5000;
	}

	public String name() {
		return name;
	}

	/** The wallet now, or -1 if the player has none. */
	public long chips() {
		return chips;
	}

	public List<Line> lines() {
		return Collections.unmodifiableList(lines);
	}

	/** Per game, the biggest winner first. */
	public List<Total> totals() {
		return Collections.unmodifiableList(totals);
	}

	public List<Flag> flags() {
		return Collections.unmodifiableList(flags);
	}

	public void onHistory(JsonObject msg) {
		String n = str(msg, "name");
		if (!asked.isEmpty() && !asked.equalsIgnoreCase(n)) return; // an answer for an older request
		name = n;
		chips = msg.has("chips") && msg.get("chips").isJsonPrimitive() ? msg.get("chips").getAsLong() : -1;
		lines.clear();
		totals.clear();
		flags.clear();
		if (msg.has("lines") && msg.get("lines").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("lines")) {
				if (!e.isJsonObject()) continue;
				JsonObject o = e.getAsJsonObject();
				lines.add(new Line(num(o, "t"), str(o, "g"), num(o, "bet"), num(o, "win"), num(o, "bal"), str(o, "who")));
			}
		}
		if (msg.has("totals") && msg.get("totals").isJsonObject()) {
			for (Map.Entry<String, JsonElement> e : msg.getAsJsonObject("totals").entrySet()) {
				if (!e.getValue().isJsonObject()) continue;
				JsonObject o = e.getValue().getAsJsonObject();
				totals.add(new Total(e.getKey(), num(o, "bet"), num(o, "win"), (int) num(o, "n")));
			}
			totals.sort((a, b) -> Long.compare(b.net(), a.net()));
		}
		if (msg.has("flags") && msg.get("flags").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("flags")) {
				if (e.isJsonObject()) flags.add(new Flag(str(e.getAsJsonObject(), "kind"), str(e.getAsJsonObject(), "text")));
			}
		}
		known = true;
	}

	/** A game id from the relay as a name people know. */
	public static String label(String game) {
		return switch (game) {
			case "blackjack" -> "Blackjack";
			case "coinflip" -> "Coinflip";
			case "slots" -> "Slots";
			case "plinko" -> "Plinko";
			case "mines" -> "Mines";
			case "roulette" -> "Roulette";
			case "holdem" -> "Hold'em";
			case "hilo" -> "Hi-Lo";
			case "wheel" -> "Prize Wheel";
			case "trio" -> "Trio Poker";
			case "scratch" -> "Scratch-offs";
			case "gift" -> "Gift";
			case "wager" -> "Friend wager";
			case "refill" -> "Free top-up";
			case "prank" -> "Prank";
			case "shop" -> "Chip shop";
			case "staff" -> "Staff";
			case "bonus" -> "Bonus";
			default -> game.isEmpty() ? "Other" : Character.toUpperCase(game.charAt(0)) + game.substring(1);
		};
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
	}

	private static long num(JsonObject o, String k) {
		try {
			return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsLong() : 0;
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** For the screenshot check. */
	public void preview(boolean staff) {
		long now = System.currentTimeMillis();
		asked = "";
		JsonObject m = com.google.gson.JsonParser.parseString("{\"name\":\"Steve\",\"chips\":5230,\"lines\":["
				+ "{\"t\":" + (now - 60_000) + ",\"g\":\"coinflip\",\"bet\":500,\"win\":1020,\"bal\":5230},"
				+ "{\"t\":" + (now - 120_000) + ",\"g\":\"slots\",\"bet\":50,\"win\":0,\"bal\":4710},"
				+ "{\"t\":" + (now - 300_000) + ",\"g\":\"gift\",\"bet\":0,\"win\":2000,\"bal\":4760,\"who\":\"Alex\"},"
				+ "{\"t\":" + (now - 900_000) + ",\"g\":\"mines\",\"bet\":200,\"win\":0,\"bal\":2760}],"
				+ "\"totals\":{\"coinflip\":{\"bet\":500,\"win\":1020,\"n\":1},\"slots\":{\"bet\":50,\"win\":0,\"n\":1},"
				+ "\"gift\":{\"bet\":0,\"win\":2000,\"n\":1},\"mines\":{\"bet\":200,\"win\":0,\"n\":1}},"
				+ "\"flags\":" + (staff ? "[{\"kind\":\"gift\",\"text\":\"Got 2000 chips sent by other players\"}]" : "[]") + "}").getAsJsonObject();
		onHistory(m);
	}
}
