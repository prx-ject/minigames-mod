package dev.minigames.ui;

import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;

/**
 * Colors and drawing helpers for the rounded look. All colors are ARGB. The color fields hold the
 * active theme ({@link #apply}); every screen reads them each frame, so a switch shows at once.
 */
public final class Theme {
	public static int BACKDROP_TOP, BACKDROP_BOTTOM;
	public static int PANEL, PANEL_EDGE;
	public static int SURFACE, SURFACE_HOVER, SURFACE_EDGE;
	/** Edge of a hovered surface (was 0xFF3A4150). */
	public static int EDGE_HOVER;
	/** Off switch tracks and empty progress bars. */
	public static int TRACK;
	/** Placeholder boxes such as a loading GIF. */
	public static int PLACEHOLDER;
	/** Hover tooltips and small floating tags. */
	public static int TOOLTIP;
	public static int TEXT, TEXT_DIM, TEXT_FAINT;
	public static int ACCENT, ACCENT_HOVER, ACCENT_EDGE;
	/** Text drawn on top of the accent color. */
	public static int ON_ACCENT;
	public static int X_COLOR, O_COLOR, GREEN, AMBER, RED;

	private static ThemePreset active = ThemePreset.MIDNIGHT;
	/** Main panels' opacity, 0.4..1. */
	private static float panelAlpha = 1f;
	/** Corner radius scale for cards and buttons, 0..1 (1 = as designed). */
	private static float roundness = 1f;

	static {
		apply(ThemePreset.MIDNIGHT, 100, 12);
	}

	private Theme() {
	}

	/** Makes a theme the active one. opacityPct 40..100, corners 0..12 (12 = the original roundness). */
	public static void apply(ThemePreset p, int opacityPct, int corners) {
		active = p;
		BACKDROP_TOP = p.backdropTop();
		BACKDROP_BOTTOM = p.backdropBottom();
		PANEL = p.panel();
		PANEL_EDGE = p.panelEdge();
		SURFACE = p.surface();
		SURFACE_HOVER = p.surfaceHover();
		SURFACE_EDGE = p.surfaceEdge();
		EDGE_HOVER = p.edgeHover();
		TRACK = p.track();
		PLACEHOLDER = p.placeholder();
		TOOLTIP = p.tooltip();
		TEXT = p.text();
		TEXT_DIM = p.textDim();
		TEXT_FAINT = p.textFaint();
		ACCENT = p.accent();
		ACCENT_HOVER = p.accentHover();
		ACCENT_EDGE = p.accentEdge();
		ON_ACCENT = p.onAccent();
		X_COLOR = p.xColor();
		O_COLOR = p.oColor();
		GREEN = p.green();
		AMBER = p.amber();
		RED = p.red();
		panelAlpha = Math.max(40, Math.min(100, opacityPct)) / 100f;
		roundness = Math.max(0, Math.min(12, corners)) / 12f;
	}

	/** Applies what the config asks for (preset or custom colors, opacity, corners). */
	public static void applyConfig(dev.minigames.MinigamesConfig cfg) {
		if (cfg == null) return;
		apply(cfg.themePreset(), cfg.panelOpacity, cfg.cornerRadius);
	}

	public static ThemePreset active() {
		return active;
	}

	/** True for a light theme (dark text on a bright panel). */
	public static boolean light() {
		return active.light();
	}

	/** Color of an item name by rarity ("common", "uncommon", "rare", "epic"), readable on the active theme. */
	public static int rarity(String r) {
		boolean l = light();
		return switch (r == null ? "" : r) {
			case "uncommon" -> l ? 0xFF9A7A00 : 0xFFFFFF55;
			case "rare" -> l ? 0xFF00899A : 0xFF55FFFF;
			case "epic" -> l ? 0xFFA020B0 : 0xFFFF55FF;
			default -> TEXT;
		};
	}

	/** Red-tinted fill, edge and text for error pills. */
	public static int errorFill() {
		return lerp(PANEL, RED, light() ? 0.14f : 0.16f);
	}

	public static int errorEdge() {
		return lerp(PANEL, RED, 0.42f);
	}

	public static int errorText() {
		return lerp(RED, TEXT, light() ? 0.1f : 0.45f);
	}

	private static int radius(int r) {
		return roundness >= 1f ? r : Math.round(r * roundness);
	}

	// ----- color math -----

	public static int lerp(int a, int b, float t) {
		t = clamp(t);
		int aa = a >>> 24, ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
		int ba = b >>> 24, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
		return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
				| (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
	}

	public static int alpha(int color, float a) {
		int base = color >>> 24;
		return (Math.round(base * clamp(a)) << 24) | (color & 0xFFFFFF);
	}

	public static float clamp(float v) {
		return v < 0 ? 0 : (v > 1 ? 1 : v);
	}

	public static float easeOut(float t) {
		t = clamp(t);
		float u = 1 - t;
		return 1 - u * u * u;
	}

	public static float easeOutBack(float t) {
		t = clamp(t);
		float c1 = 1.70158f, c3 = c1 + 1;
		return 1 + c3 * (float) Math.pow(t - 1, 3) + c1 * (float) Math.pow(t - 1, 2);
	}

	/** Moves value toward target at a rate that doesn't depend on frame rate. */
	public static float approach(float value, float target, float dtSeconds, float speed) {
		float k = 1 - (float) Math.exp(-speed * dtSeconds);
		return value + (target - value) * k;
	}

	// ----- shapes -----

	// Shapes are collected into one GUI element each (see Shapes for why). Between beginBatch and
	// endBatch, every roundRect/card/dot/shadow goes into a single element instead.
	private static final Shapes SHAPES = new Shapes();
	private static final Shapes STROKE = new Shapes();
	private static boolean batching;
	private static int[][] insets = new int[0][];

	/** Starts collecting shapes into one element. Don't draw text or lines in between: they'd end up underneath. */
	public static void beginBatch() {
		batching = true;
		SHAPES.clear();
	}

	public static void endBatch(Gfx g) {
		batching = false;
		SHAPES.flush(g);
	}

	private static void submit(Gfx g) {
		if (!batching) SHAPES.flush(g);
	}

	/** How far in each pixel row of a rounded corner starts, cached per radius. */
	private static int[] cornerInsets(int r) {
		if (r >= insets.length) insets = Arrays.copyOf(insets, Math.max(r + 1, insets.length * 2));
		int[] in = insets[r];
		if (in == null) {
			in = new int[r];
			for (int i = 0; i < r; i++) {
				double dy = r - i - 0.5;
				in[i] = (int) Math.round(r - Math.sqrt(r * r - dy * dy));
			}
			insets[r] = in;
		}
		return in;
	}

	private static void addRoundRect(Shapes s, int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
		if (r == 0) {
			s.quad(x, y, x + w, y + h, color);
			return;
		}
		s.quad(x + r, y, x + w - r, y + h, color);
		s.quad(x, y + r, x + r, y + h - r, color);
		s.quad(x + w - r, y + r, x + w, y + h - r, color);
		int[] in = cornerInsets(r);
		for (int i = 0; i < r; i++) {
			int inset = in[i];
			s.quad(x + inset, y + i, x + r, y + i + 1, color);
			s.quad(x + w - r, y + i, x + w - inset, y + i + 1, color);
			s.quad(x + inset, y + h - i - 1, x + r, y + h - i, color);
			s.quad(x + w - r, y + h - i - 1, x + w - inset, y + h - i, color);
		}
	}

	/** Filled rectangle with rounded corners. */
	public static void roundRect(Gfx g, int x, int y, int w, int h, int r, int color) {
		addRoundRect(SHAPES, x, y, w, h, r, color);
		submit(g);
	}

	/** A 1px rounded outline (fill-free), for see-through panels. */
	private static void addOutline(Shapes s, int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
		s.quad(x + r, y, x + w - r, y + 1, color);
		s.quad(x + r, y + h - 1, x + w - r, y + h, color);
		s.quad(x, y + r, x + 1, y + h - r, color);
		s.quad(x + w - 1, y + r, x + w, y + h - r, color);
		if (r == 0) return;
		int[] in = cornerInsets(r);
		for (int i = 0; i < r; i++) {
			int a = in[i];
			int b = i == 0 ? r : Math.max(a + 1, in[i - 1]);
			s.quad(x + a, y + i, x + b, y + i + 1, color);
			s.quad(x + w - b, y + i, x + w - a, y + i + 1, color);
			s.quad(x + a, y + h - i - 1, x + b, y + h - i, color);
			s.quad(x + w - b, y + h - i - 1, x + w - a, y + h - i, color);
		}
	}

	/** Rounded rectangle with a 1px border. Use opaque colors (see {@link #panel} for see-through ones). */
	public static void card(Gfx g, int x, int y, int w, int h, int r, int fill, int edge) {
		r = radius(r);
		addRoundRect(SHAPES, x, y, w, h, r, edge);
		addRoundRect(SHAPES, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
		submit(g);
	}

	/**
	 * A screen's main panel: drop shadow plus the panel card, see-through by the theme's panel
	 * opacity. One element.
	 */
	public static void panel(Gfx g, int x, int y, int w, int h, int r) {
		int rr = radius(r);
		for (int i = 6; i >= 1; i--) {
			addRoundRect(SHAPES, x - i, y - i + 3, w + i * 2, h + i * 2, rr + i, Math.round(10 * panelAlpha) << 24);
		}
		if (panelAlpha >= 1f) {
			addRoundRect(SHAPES, x, y, w, h, rr, PANEL_EDGE);
			addRoundRect(SHAPES, x + 1, y + 1, w - 2, h - 2, Math.max(0, rr - 1), PANEL);
		} else {
			addOutline(SHAPES, x, y, w, h, rr, PANEL_EDGE);
			addRoundRect(SHAPES, x + 1, y + 1, w - 2, h - 2, Math.max(0, rr - 1), alpha(PANEL, panelAlpha));
		}
		submit(g);
	}

	/** Soft drop shadow under a panel. */
	public static void shadow(Gfx g, int x, int y, int w, int h, int r, float strength) {
		r = radius(r);
		for (int i = 6; i >= 1; i--) {
			int a = Math.round(10 * strength);
			addRoundRect(SHAPES, x - i, y - i + 3, w + i * 2, h + i * 2, r + i, a << 24);
		}
		submit(g);
	}

	/** A small filled circle. */
	public static void dot(Gfx g, int cx, int cy, int radius, int color) {
		roundRect(g, cx - radius, cy - radius, radius * 2, radius * 2, radius, color);
	}

	// ----- smooth strokes drawn at real pixel size -----

	private static float guiScale() {
		return (float) Minecraft.getInstance().getWindow().getGuiScale();
	}

	/** Thick line from (x1,y1) to (x2,y2), drawn up to progress t (0..1). Coordinates are GUI units. */
	public static void line(Gfx g, float x1, float y1, float x2, float y2, float t, float thickness, int color) {
		t = clamp(t);
		if (t <= 0) return;
		float s = guiScale();
		g.pose().pushMatrix();
		g.pose().scale(1 / s, 1 / s);
		float ax = x1 * s, ay = y1 * s, bx = x2 * s, by = y2 * s;
		float len = (float) Math.hypot(bx - ax, by - ay);
		int steps = Math.max(1, Math.round(len * t));
		int th = Math.max(1, Math.round(thickness * s));
		int half = th / 2;
		for (int i = 0; i <= steps; i++) {
			float f = i / len;
			int px = Math.round(ax + (bx - ax) * f);
			int py = Math.round(ay + (by - ay) * f);
			STROKE.quad(px - half, py - half, px - half + th, py - half + th, color);
		}
		// round caps
		addRoundRect(STROKE, Math.round(ax) - half, Math.round(ay) - half, th, th, half, color);
		int ex = Math.round(ax + (bx - ax) * steps / len), ey = Math.round(ay + (by - ay) * steps / len);
		addRoundRect(STROKE, ex - half, ey - half, th, th, half, color);
		STROKE.flush(g);
		g.pose().popMatrix();
	}

	/** Ring centred at (cx,cy), swept clockwise from the top up to progress t (0..1). */
	public static void ring(Gfx g, float cx, float cy, float radius, float t, float thickness, int color) {
		t = clamp(t);
		if (t <= 0) return;
		float s = guiScale();
		g.pose().pushMatrix();
		g.pose().scale(1 / s, 1 / s);
		float rr = radius * s;
		int th = Math.max(1, Math.round(thickness * s));
		int half = th / 2;
		int steps = Math.max(8, Math.round((float) (2 * Math.PI * rr) * t));
		for (int i = 0; i <= steps; i++) {
			double a = -Math.PI / 2 + (2 * Math.PI * t) * i / steps;
			int px = Math.round(cx * s + (float) Math.cos(a) * rr);
			int py = Math.round(cy * s + (float) Math.sin(a) * rr);
			STROKE.quad(px - half, py - half, px - half + th, py - half + th, color);
		}
		STROKE.flush(g);
		g.pose().popMatrix();
	}

	// ----- text -----

	public static void text(Gfx g, Font font, String s, int x, int y, int color) {
		g.text(font, s, x, y, color, shadowed(color));
	}

	public static void textCentered(Gfx g, Font font, String s, int cx, int y, int color) {
		g.text(font, s, cx - font.width(s) / 2, y, color, shadowed(color));
	}

	/**
	 * Minecraft's text shadow, for the blocky look: on dark themes, for light text only (dark text sits on
	 * light things such as playing cards, where a shadow would smudge).
	 */
	private static boolean shadowed(int color) {
		if (light() || (color >>> 24) < 0x80) return false;
		int r = (color >> 16) & 0xFF, gr = (color >> 8) & 0xFF, b = color & 0xFF;
		return r * 299 + gr * 587 + b * 114 > 110_000;
	}

	/**
	 * A raised, block-like box: rounded edge, fill, a light line along the top and a dark one along the
	 * bottom (like Minecraft's stone buttons). One element.
	 */
	public static void bevel(Gfx g, int x, int y, int w, int h, int r, int fill, int edge) {
		r = Math.min(radius(r), 4);
		addRoundRect(SHAPES, x, y, w, h, r, edge);
		addRoundRect(SHAPES, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
		int in = Math.max(1, r - 1);
		if (w > 2 * in + 2 && h > 4) {
			SHAPES.quad(x + 1 + in, y + 1, x + w - 1 - in, y + 2, lerp(fill, 0xFFFFFFFF, light() ? 0.45f : 0.16f));
			SHAPES.quad(x + 1 + in, y + h - 2, x + w - 1 - in, y + h - 1, lerp(fill, 0xFF000000, light() ? 0.12f : 0.35f));
		}
		submit(g);
	}

	/**
	 * An inventory-slot style tile: sunk in (dark line on top, light along the bottom), tinted.
	 */
	public static void slot(Gfx g, int x, int y, int w, int h, int fill, int edge) {
		addRoundRect(SHAPES, x, y, w, h, Math.min(radius(3), 3), edge);
		addRoundRect(SHAPES, x + 1, y + 1, w - 2, h - 2, Math.min(radius(2), 2), fill);
		if (w > 6 && h > 6) {
			SHAPES.quad(x + 2, y + 1, x + w - 2, y + 2, lerp(fill, 0xFF000000, 0.35f));
			SHAPES.quad(x + 1, y + 2, x + 2, y + h - 2, lerp(fill, 0xFF000000, 0.25f));
			SHAPES.quad(x + 2, y + h - 2, x + w - 2, y + h - 1, lerp(fill, 0xFFFFFFFF, light() ? 0.5f : 0.12f));
		}
		submit(g);
	}

	/** The checkered "dirt" pattern behind the panels, faint over the backdrop. One element. */
	public static void checker(Gfx g, int w, int h, int cell, int color) {
		boolean was = batching;
		batching = true;
		for (int y = 0, row = 0; y < h; y += cell, row++) {
			for (int x = (row % 2) * cell; x < w; x += cell * 2) SHAPES.quad(x, y, Math.min(w, x + cell), Math.min(h, y + cell), color);
		}
		batching = was;
		submit(g);
	}

	/** Text drawn larger than normal, for titles. */
	public static void textScaled(Gfx g, Font font, String s, float x, float y, float scale, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.text(font, s, 0, 0, color, shadowed(color));
		g.pose().popMatrix();
	}

	/** Splits text into at most maxLines lines that fit the width (the last one shortened if needed). */
	public static java.util.List<String> wrap(Font font, String text, int width, int maxLines) {
		java.util.List<String> lines = new java.util.ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (String word : text.split(" ")) {
			String next = cur.isEmpty() ? word : cur + " " + word;
			if (font.width(next) <= width || cur.isEmpty()) {
				cur.setLength(0);
				cur.append(next);
			} else {
				lines.add(cur.toString());
				cur.setLength(0);
				cur.append(word);
			}
		}
		if (!cur.isEmpty()) lines.add(cur.toString());
		if (lines.size() > maxLines) {
			java.util.List<String> cut = new java.util.ArrayList<>(lines.subList(0, maxLines));
			cut.set(maxLines - 1, fit(font, cut.get(maxLines - 1) + " " + lines.get(maxLines), width));
			return cut;
		}
		for (int i = 0; i < lines.size(); i++) lines.set(i, fit(font, lines.get(i), width));
		return lines;
	}

	/** Shortens text with an ellipsis so it fits in maxWidth. */
	public static String fit(Font font, String s, int maxWidth) {
		if (font.width(s) <= maxWidth) return s;
		String dots = "...";
		while (!s.isEmpty() && font.width(s + dots) > maxWidth) s = s.substring(0, s.length() - 1);
		return s + dots;
	}
}
