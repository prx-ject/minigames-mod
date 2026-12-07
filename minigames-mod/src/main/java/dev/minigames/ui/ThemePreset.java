package dev.minigames.ui;

import java.util.List;
import java.util.Locale;

/**
 * One full set of UI colours. {@link Theme} copies the active one into its fields, so every screen
 * picks a switch up on its next frame. Plain Java with no Minecraft classes, so the colour maths can
 * be checked headless (ThemeColorsTest).
 */
public record ThemePreset(String id, String name, boolean light,
		int backdropTop, int backdropBottom,
		int panel, int panelEdge, int surface, int surfaceHover, int surfaceEdge, int edgeHover,
		int track, int placeholder, int tooltip,
		int text, int textDim, int textFaint,
		int accent, int accentHover, int accentEdge, int onAccent,
		int xColor, int oColor, int green, int amber, int red) {

	/** The original look, value for value. */
	public static final ThemePreset MIDNIGHT = new ThemePreset("midnight", "Midnight", false,
			0xC0050608, 0xE0050608,
			0xFF14161B, 0xFF252933, 0xFF1B1E25, 0xFF242833, 0xFF2C313C, 0xFF3A4150,
			0xFF2A2F3A, 0xFF232733, 0xF0101318,
			0xFFE9EBF1, 0xFF9097A6, 0xFF5D6472,
			0xFF7C5CFF, 0xFF9479FF, 0xFF6A4BF0, 0xFFFFFFFF,
			0xFF4FC3F7, 0xFFFF6B9A, 0xFF3DDC97, 0xFFFFB547, 0xFFFF5C5C);

	public static final ThemePreset ABYSS = derive("abyss", "Abyss", 0xFF3D8BFF, 0xFF0B1424, 0xFFE3ECFA);
	public static final ThemePreset FOREST = derive("forest", "Forest", 0xFF3DBE7A, 0xFF0F1A13, 0xFFE4F0E7);
	public static final ThemePreset EMBER = derive("ember", "Ember", 0xFFFF6A33, 0xFF1C1210, 0xFFF6EAE4);
	public static final ThemePreset SAKURA = derive("sakura", "Sakura", 0xFFFF6FA8, 0xFF1F141A, 0xFFF9EAF1);
	public static final ThemePreset MONO = derive("mono", "Mono", 0xFFC4C7CC, 0xFF151515, 0xFFEBEBEB);
	public static final ThemePreset LIGHT = derive("light", "Light", 0xFF5B3FE0, 0xFFF4F5F8, 0xFF1A1D24);

	public static final ThemePreset HIGH_CONTRAST = new ThemePreset("contrast", "High contrast", false,
			0xE0000000, 0xF0000000,
			0xFF000000, 0xFFC8C8C8, 0xFF0A0A0A, 0xFF262626, 0xFFA0A0A0, 0xFFFFFFFF,
			0xFF5A5A5A, 0xFF1C1C1C, 0xF5000000,
			0xFFFFFFFF, 0xFFE2E2E2, 0xFFBDBDBD,
			0xFFFFD400, 0xFFFFE45C, 0xFFD9B400, 0xFF000000,
			0xFF4FD8FF, 0xFFFF7AB0, 0xFF3DFFA0, 0xFFFFC040, 0xFFFF5A5A);

	/** The presets in picker order. "custom" is not in here: it's built from the config. */
	public static final List<ThemePreset> PRESETS = List.of(MIDNIGHT, ABYSS, FOREST, EMBER, SAKURA, MONO, LIGHT, HIGH_CONTRAST);

	public static final String CUSTOM = "custom";

	public static ThemePreset byId(String id) {
		for (ThemePreset p : PRESETS) {
			if (p.id.equalsIgnoreCase(id)) return p;
		}
		return MIDNIGHT;
	}

	/**
	 * A whole theme from three colours: the accent, the panel background and the main text colour.
	 * Surfaces and edges are mixed from background toward text, so the same maths gives a dark theme
	 * from a dark background and a light one from a light background.
	 */
	public static ThemePreset derive(String id, String name, int accent, int bg, int text) {
		accent = opaque(accent);
		bg = opaque(bg);
		text = opaque(text);
		boolean light = luminance(bg) > 0.5;
		// keep text readable even when someone picks text close to the background
		if (contrast(text, bg) < 4.5) text = light ? 0xFF15171C : 0xFFF2F3F7;
		int shade = mix(bg, 0xFF000000, light ? 0.6f : 0.75f);
		int backTop = light ? withAlpha(shade, 0x90) : withAlpha(shade, 0xC0);
		int backBottom = light ? withAlpha(shade, 0xB0) : withAlpha(shade, 0xE0);
		int tooltip = withAlpha(mix(bg, light ? 0xFFFFFFFF : 0xFF000000, 0.2f), 0xF0);
		int accentHover = mix(accent, light ? 0xFF000000 : 0xFFFFFFFF, light ? 0.12f : 0.15f);
		int accentEdge = mix(accent, 0xFF000000, 0.12f);
		// white or near-black on the accent, whichever reads better
		int onAccent = contrast(0xFFFFFFFF, accent) >= contrast(0xFF101114, accent) ? 0xFFFFFFFF : 0xFF101114;
		int x = light ? 0xFF1C7FC0 : 0xFF4FC3F7;
		int o = light ? 0xFFD23A6E : 0xFFFF6B9A;
		int green = light ? 0xFF178A5A : 0xFF3DDC97;
		int amber = light ? 0xFFB86E00 : 0xFFFFB547;
		int red = light ? 0xFFD63B45 : 0xFFFF5C5C;
		return new ThemePreset(id, name, light, backTop, backBottom,
				bg, mix(bg, text, 0.08f), mix(bg, text, 0.035f), mix(bg, text, 0.075f), mix(bg, text, light ? 0.14f : 0.11f),
				mix(bg, text, light ? 0.24f : 0.18f),
				mix(bg, text, light ? 0.16f : 0.105f), mix(bg, text, 0.07f), tooltip,
				text, mix(text, bg, light ? 0.36f : 0.42f), mix(text, bg, light ? 0.52f : 0.64f),
				accent, accentHover, accentEdge, onAccent, x, o, green, amber, red);
	}

	// ----- colour maths -----

	public static int opaque(int c) {
		return c | 0xFF000000;
	}

	public static int withAlpha(int c, int a) {
		return (Math.max(0, Math.min(255, a)) << 24) | (c & 0xFFFFFF);
	}

	/** Linear mix of two ARGB colours, t from 0 (a) to 1 (b). */
	public static int mix(int a, int b, float t) {
		t = t < 0 ? 0 : (t > 1 ? 1 : t);
		int aa = a >>> 24, ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
		int ba = b >>> 24, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
		return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
				| (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
	}

	/** Relative luminance (WCAG), 0 for black to 1 for white. */
	public static double luminance(int c) {
		return 0.2126 * channel((c >> 16) & 255) + 0.7152 * channel((c >> 8) & 255) + 0.0722 * channel(c & 255);
	}

	private static double channel(int v) {
		double s = v / 255.0;
		return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
	}

	/** WCAG contrast ratio between two colours, 1 to 21. */
	public static double contrast(int a, int b) {
		double la = luminance(a), lb = luminance(b);
		return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
	}

	/** {hue 0..1, saturation 0..1, brightness 0..1} of an RGB colour (alpha ignored). */
	public static float[] toHsb(int c) {
		int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
		int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
		float bright = max / 255f;
		float sat = max == 0 ? 0 : (max - min) / (float) max;
		float hue = 0;
		if (max != min) {
			float d = max - min;
			if (max == r) hue = ((g - b) / d) / 6f;
			else if (max == g) hue = (2 + (b - r) / d) / 6f;
			else hue = (4 + (r - g) / d) / 6f;
			if (hue < 0) hue += 1;
		}
		return new float[] {hue, sat, bright};
	}

	/** Opaque ARGB colour from hue, saturation and brightness, each 0..1 (hue wraps). */
	public static int fromHsb(float hue, float sat, float bright) {
		sat = Math.max(0, Math.min(1, sat));
		bright = Math.max(0, Math.min(1, bright));
		float h = (hue - (float) Math.floor(hue)) * 6f;
		int sector = (int) Math.floor(h) % 6;
		float f = h - (float) Math.floor(h);
		float p = bright * (1 - sat), q = bright * (1 - sat * f), t = bright * (1 - sat * (1 - f));
		float r, g, b;
		switch (sector) {
			case 0 -> { r = bright; g = t; b = p; }
			case 1 -> { r = q; g = bright; b = p; }
			case 2 -> { r = p; g = bright; b = t; }
			case 3 -> { r = p; g = q; b = bright; }
			case 4 -> { r = t; g = p; b = bright; }
			default -> { r = bright; g = p; b = q; }
		}
		return 0xFF000000 | (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
	}

	/** "#RRGGBB" for an ARGB colour. */
	public static String toHex(int c) {
		return String.format(Locale.ROOT, "#%06X", c & 0xFFFFFF);
	}

	/** Parses "#RRGGBB", "RRGGBB", "#RGB" or "RGB" (any case) into an opaque colour, or null. */
	public static Integer parseHex(String s) {
		if (s == null) return null;
		String t = s.trim();
		if (t.startsWith("#")) t = t.substring(1);
		if (t.length() == 3) t = "" + t.charAt(0) + t.charAt(0) + t.charAt(1) + t.charAt(1) + t.charAt(2) + t.charAt(2);
		if (t.length() != 6) return null;
		for (int i = 0; i < 6; i++) {
			if (Character.digit(t.charAt(i), 16) < 0) return null;
		}
		return 0xFF000000 | Integer.parseInt(t, 16);
	}
}
