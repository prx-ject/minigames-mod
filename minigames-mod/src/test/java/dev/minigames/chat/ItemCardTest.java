package dev.minigames.chat;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Headless checks of the item showcase's sanitising: what's sent to the relay is plain, bounded data
 * only, and what comes back is cleaned again. Run with {@code gradlew itemTest}.
 */
public final class ItemCardTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	public static void main(String[] args) {
		ItemCard c = ItemCard.of("minecraft:diamond_sword", "§bExcalibur§r", 1, List.of("Sharpness V", "", "  Unbreaking   III ", "‮evil"),
				120, 1561, "rare", true);
		check(c != null, "valid card");
		check("Excalibur".equals(c.name()), "formatting codes removed from the name");
		check(c.lines().equals(List.of("Sharpness V", "Unbreaking III", "evil")), "lines: blanks dropped, spaces collapsed, bidi controls removed");
		check(c.damage() == 120 && c.maxDamage() == 1561 && c.damaged(), "durability kept");
		check(Math.abs(c.durability() - (1441f / 1561f)) < 1e-6, "durability fraction");
		check("rare".equals(c.rarity()) && c.glint(), "rarity and glint kept");

		check(ItemCard.of("not an id", "x", 1, List.of(), 0, 0, "common", false) == null, "bad id rejected");
		check(ItemCard.of("Minecraft:Stone", "x", 1, List.of(), 0, 0, "common", false) != null, "id is lowercased");
		check(ItemCard.of("minecraft:../../etc", "x", 1, List.of(), 0, 0, "common", false) != null, "path-looking ids are just strings (relay regex allows . and /)");
		check(ItemCard.of("a:" + "b".repeat(65), "x", 1, List.of(), 0, 0, "common", false) == null, "over-long id rejected");

		ItemCard odd = ItemCard.of("minecraft:stone", "", 5000, null, 50, 10, "legendary", false);
		check("minecraft:stone".equals(odd.name()), "empty name falls back to the id");
		check(odd.count() == 999, "count capped at 999");
		check(odd.maxDamage() == 10 && odd.damage() == 0 && !odd.damaged(), "damage over max is dropped");
		check("common".equals(odd.rarity()), "unknown rarity becomes common");
		check(ItemCard.of("minecraft:stone", "x", 0, null, 0, 0, null, false).count() == 1, "count at least 1");

		List<String> many = new ArrayList<>();
		for (int i = 0; i < 40; i++) many.add("Line " + i + " " + "x".repeat(200));
		ItemCard big = ItemCard.of("minecraft:book", "N".repeat(300), 1, many, 0, 0, "epic", false);
		check(big.lines().size() == ItemCard.MAX_LINES, "at most 16 lines");
		check(big.lines().stream().allMatch(l -> l.codePointCount(0, l.length()) <= ItemCard.MAX_LINE), "lines cut to 80");
		check(big.name().length() == ItemCard.MAX_NAME, "name cut to 64");
		check(ItemCard.clean("🔥".repeat(100), 10).codePointCount(0, 20) == 10, "cutting keeps emoji (surrogate pairs) whole");
		check("ab".equals(ItemCard.clean("a\u0000\u0007b\n", 10)), "control characters removed");

		// to JSON: only the plain fields, no NBT or components
		JsonObject j = c.toJson();
		check(j.keySet().equals(java.util.Set.of("id", "name", "count", "lines", "damage", "maxDamage", "rarity", "glint")), "JSON has only plain fields");
		check(!odd.toJson().has("damage") || odd.toJson().get("maxDamage").getAsInt() == 10, "damage only with maxDamage");
		ItemCard back = ItemCard.fromJson(JsonParser.parseString(j.toString()).getAsJsonObject());
		check(c.equals(back), "JSON round trip");

		// from the relay: hostile or broken input
		JsonObject h = new JsonObject();
		h.addProperty("id", "minecraft:stick");
		h.addProperty("name", "§kmagic");
		h.addProperty("count", "lots");
		JsonArray arr = new JsonArray();
		arr.add(new JsonObject());
		arr.add("ok line");
		h.add("lines", arr);
		h.addProperty("glint", "true");
		ItemCard hc = ItemCard.fromJson(h);
		check(hc != null && "magic".equals(hc.name()), "relay name cleaned (§k and its letter)");
		check(hc.count() == 1 && hc.lines().equals(List.of("ok line")) && !hc.glint(), "bad count, non-string lines and string glint ignored");
		JsonObject noId = new JsonObject();
		noId.addProperty("name", "x");
		check(ItemCard.fromJson(noId) == null && ItemCard.fromJson(null) == null, "missing id gives no card");
		check("[Excalibur]".equals(c.label()) && "[minecraft:stone x999]".equals(odd.label()), "chat label");

		System.out.println(fails == 0 ? "All item checks passed" : fails + " item check(s) FAILED");
		if (fails > 0) System.exit(1);
	}
}
