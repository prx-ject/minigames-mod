package dev.minigames.ui;

/**
 * Headless checks of the theme colour maths: hex parsing, HSB round trips, derived themes and that
 * every preset keeps its text readable on its panel. Run with {@code gradlew themeTest}.
 */
public final class ThemeColorsTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	private static boolean near(int a, int b, int tol) {
		return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) <= tol && Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) <= tol
				&& Math.abs((a & 255) - (b & 255)) <= tol;
	}

	public static void main(String[] args) {
		// hex
		check(Integer.valueOf(0xFF7C5CFF).equals(ThemePreset.parseHex("#7C5CFF")), "parses #RRGGBB");
		check(Integer.valueOf(0xFF7C5CFF).equals(ThemePreset.parseHex("7c5cff")), "parses lowercase without #");
		check(Integer.valueOf(0xFFAABBCC).equals(ThemePreset.parseHex("#abc")), "expands #RGB");
		check(ThemePreset.parseHex("#12345") == null && ThemePreset.parseHex("#GGGGGG") == null && ThemePreset.parseHex(null) == null,
				"rejects bad hex");
		check("#7C5CFF".equals(ThemePreset.toHex(0xFF7C5CFF)) && "#000000".equals(ThemePreset.toHex(0)), "formats hex");

		// HSB round trips
		boolean all = true;
		for (int c : new int[] {0xFF7C5CFF, 0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF3DDC97, 0xFF14161B, 0xFFFFB547}) {
			float[] hsb = ThemePreset.toHsb(c);
			int back = ThemePreset.fromHsb(hsb[0], hsb[1], hsb[2]);
			if (!near(back, c, 1)) {
				all = false;
				System.out.println("  " + ThemePreset.toHex(c) + " -> " + ThemePreset.toHex(back));
			}
		}
		check(all, "RGB -> HSB -> RGB keeps colours (within 1)");
		check(ThemePreset.fromHsb(0, 1, 1) == 0xFFFF0000 && ThemePreset.fromHsb(1f / 3, 1, 1) == 0xFF00FF00
				&& ThemePreset.fromHsb(2f / 3, 1, 1) == 0xFF0000FF, "primary hues");
		check(ThemePreset.fromHsb(1.25f, 1, 1) == ThemePreset.fromHsb(0.25f, 1, 1), "hue wraps around");
		check(ThemePreset.fromHsb(0.5f, 0, 0.5f) == 0xFF808080, "zero saturation is grey");

		// mixing and contrast
		check(ThemePreset.mix(0xFF000000, 0xFFFFFFFF, 0.5f) == 0xFF808080, "mix halfway");
		check(ThemePreset.mix(0xFF102030, 0xFFFFFFFF, 0f) == 0xFF102030 && ThemePreset.mix(0xFF102030, 0xFFFFFFFF, 2f) == 0xFFFFFFFF, "mix clamps t");
		check(Math.abs(ThemePreset.contrast(0xFF000000, 0xFFFFFFFF) - 21) < 0.01, "black on white is 21:1");

		// presets
		for (ThemePreset p : ThemePreset.PRESETS) {
			check(ThemePreset.contrast(p.text(), p.panel()) >= 7, p.name() + ": text readable on panel ("
					+ String.format("%.1f", ThemePreset.contrast(p.text(), p.panel())) + ":1)");
			check(ThemePreset.contrast(p.textDim(), p.panel()) >= 3.5, p.name() + ": dim text readable ("
					+ String.format("%.1f", ThemePreset.contrast(p.textDim(), p.panel())) + ":1)");
			check(ThemePreset.contrast(p.onAccent(), p.accent()) >= 3, p.name() + ": text on accent readable ("
					+ String.format("%.1f", ThemePreset.contrast(p.onAccent(), p.accent())) + ":1)");
			check((p.panel() >>> 24) == 0xFF && (p.surface() >>> 24) == 0xFF && (p.panelEdge() >>> 24) == 0xFF, p.name() + ": panels are opaque");
		}
		check(ThemePreset.LIGHT.light() && !ThemePreset.MIDNIGHT.light() && !ThemePreset.ABYSS.light(), "light flag follows the background");
		check(ThemePreset.MIDNIGHT.panel() == 0xFF14161B && ThemePreset.MIDNIGHT.accent() == 0xFF7C5CFF, "Midnight is the original look");
		check(ThemePreset.byId("FOREST") == ThemePreset.FOREST && ThemePreset.byId("nope") == ThemePreset.MIDNIGHT, "byId, with Midnight as fallback");

		// derived custom themes
		ThemePreset bad = ThemePreset.derive("custom", "Custom", 0xFF7C5CFF, 0xFF202020, 0xFF252525);
		check(ThemePreset.contrast(bad.text(), bad.panel()) >= 4.5, "unreadable custom text is replaced with a readable one");
		ThemePreset derived = ThemePreset.derive("x", "X", 0xFF7C5CFF, 0xFF14161B, 0xFFE9EBF1);
		check(near(derived.surface(), ThemePreset.MIDNIGHT.surface(), 4) && near(derived.panelEdge(), ThemePreset.MIDNIGHT.panelEdge(), 8)
				&& near(derived.textDim(), ThemePreset.MIDNIGHT.textDim(), 16),
				"deriving from Midnight's three colours lands near Midnight");
		ThemePreset yellow = ThemePreset.derive("y", "Y", 0xFFFFE000, 0xFF101010, 0xFFFFFFFF);
		check(yellow.onAccent() != 0xFFFFFFFF, "dark text on a bright accent");

		System.out.println(fails == 0 ? "All theme checks passed" : fails + " theme check(s) FAILED");
		if (fails > 0) System.exit(1);
	}
}
