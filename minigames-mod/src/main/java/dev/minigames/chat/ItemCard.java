package dev.minigames.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * An item shown off in the Minigames chat, as plain data only: registry id, display name, count,
 * tooltip lines as plain text, durability, rarity and glint. Never NBT or data components. The relay
 * cleans it again and echoes it back inside the chat message. Plain Java (Gson only), so the
 * sanitising is checked headless by ItemCardTest.
 */
public record ItemCard(String id, String name, int count, List<String> lines, int damage, int maxDamage, String rarity, boolean glint) {
	public static final int MAX_LINES = 16, MAX_LINE = 80, MAX_NAME = 64, MAX_COUNT = 999, MAX_DAMAGE = 100_000;
	private static final Pattern ID = Pattern.compile("^[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,64}$");
	private static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic");

	public ItemCard {
		lines = List.copyOf(lines);
	}

	/** True for a registry id the relay accepts, such as minecraft:diamond_sword. */
	public static boolean validId(String id) {
		return id != null && ID.matcher(id).matches();
	}

	/**
	 * Plain, single-line text: § formatting codes (with their code letter), control and bidi
	 * characters removed, whitespace collapsed, cut to max code points.
	 */
	public static String clean(String s, int max) {
		if (s == null) return "";
		StringBuilder b = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); ) {
			int cp = s.codePointAt(i);
			i += Character.charCount(cp);
			if (cp == 0xA7) { // § and the formatting letter after it
				if (i < s.length()) i += Character.charCount(s.codePointAt(i));
				continue;
			}
			if (Character.isWhitespace(cp)) {
				b.append(' ');
				continue;
			}
			if (cp < 0x20 || (cp >= 0x7F && cp <= 0x9F) || cp == 0x2028 || cp == 0x2029 || (cp >= 0x202A && cp <= 0x202E)
					|| (cp >= 0x2066 && cp <= 0x2069) || cp == 0xFEFF) continue;
			b.appendCodePoint(cp);
		}
		String t = b.toString().replaceAll(" {2,}", " ").trim();
		if (t.codePointCount(0, t.length()) > max) t = t.substring(0, t.offsetByCodePoints(0, max)).trim();
		return t;
	}

	/** A cleaned card, or null if the id isn't a valid registry id. */
	public static ItemCard of(String id, String name, int count, List<String> lines, int damage, int maxDamage, String rarity, boolean glint) {
		if (id != null) id = id.toLowerCase(Locale.ROOT).trim();
		if (!validId(id)) return null;
		String n = clean(name, MAX_NAME);
		if (n.isEmpty()) n = id;
		List<String> ls = new ArrayList<>();
		if (lines != null) {
			for (String l : lines) {
				if (ls.size() >= MAX_LINES) break;
				String c = clean(l, MAX_LINE);
				if (!c.isEmpty()) ls.add(c);
			}
		}
		int cnt = Math.max(1, Math.min(MAX_COUNT, count));
		int md = maxDamage >= 1 && maxDamage <= MAX_DAMAGE ? maxDamage : 0;
		int dmg = md > 0 && damage >= 0 && damage <= md ? damage : 0;
		String r = rarity == null ? "common" : rarity.toLowerCase(Locale.ROOT);
		if (!RARITIES.contains(r)) r = "common";
		return new ItemCard(id, n, cnt, ls, dmg, md, r, glint);
	}

	/** What goes in the chat message's "item" field. */
	public JsonObject toJson() {
		JsonObject o = new JsonObject();
		o.addProperty("id", id);
		o.addProperty("name", name);
		o.addProperty("count", count);
		JsonArray arr = new JsonArray();
		for (String l : lines) arr.add(l);
		o.add("lines", arr);
		if (maxDamage > 0) {
			o.addProperty("damage", damage);
			o.addProperty("maxDamage", maxDamage);
		}
		o.addProperty("rarity", rarity);
		o.addProperty("glint", glint);
		return o;
	}

	/** Reads (and cleans again) an item from a relay chat message; null if it isn't usable. */
	public static ItemCard fromJson(JsonObject o) {
		if (o == null) return null;
		List<String> ls = new ArrayList<>();
		JsonElement le = o.get("lines");
		if (le != null && le.isJsonArray()) {
			for (JsonElement e : le.getAsJsonArray()) {
				if (e != null && e.isJsonPrimitive()) ls.add(e.getAsString());
			}
		}
		return of(str(o, "id"), str(o, "name"), num(o, "count", 1), ls, num(o, "damage", 0), num(o, "maxDamage", 0), str(o, "rarity"),
				o.has("glint") && o.get("glint").isJsonPrimitive() && o.get("glint").getAsJsonPrimitive().isBoolean() && o.get("glint").getAsBoolean());
	}

	/** True when the item has a durability bar to show. */
	public boolean damaged() {
		return maxDamage > 0 && damage > 0;
	}

	/** Durability left, 0..1 (1 when undamaged or not damageable). */
	public float durability() {
		return maxDamage <= 0 ? 1f : (maxDamage - damage) / (float) maxDamage;
	}

	/** "[Name]" or "[Name x3]", as the item shows in Minecraft's chat. */
	public String label() {
		return "[" + name + (count > 1 ? " x" + count : "") + "]";
	}

	private static String str(JsonObject o, String k) {
		JsonElement e = o.get(k);
		return e == null || !e.isJsonPrimitive() ? "" : e.getAsString();
	}

	private static int num(JsonObject o, String k, int def) {
		try {
			JsonElement e = o.get(k);
			return e == null || !e.isJsonPrimitive() ? def : e.getAsInt();
		} catch (RuntimeException ex) {
			return def;
		}
	}
}
