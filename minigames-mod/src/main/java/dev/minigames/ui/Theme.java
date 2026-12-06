package dev.minigames.ui;

import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Colors and drawing helpers for the dark, rounded look. All colors are ARGB. */
public final class Theme {
	public static final int BACKDROP_TOP = 0xC0050608;
	public static final int BACKDROP_BOTTOM = 0xE0050608;
	public static final int PANEL = 0xFF14161B;
	public static final int PANEL_EDGE = 0xFF252933;
	public static final int SURFACE = 0xFF1B1E25;
	public static final int SURFACE_HOVER = 0xFF242833;
	public static final int SURFACE_EDGE = 0xFF2C313C;
	public static final int TEXT = 0xFFE9EBF1;
	public static final int TEXT_DIM = 0xFF9097A6;
	public static final int TEXT_FAINT = 0xFF5D6472;
	public static final int ACCENT = 0xFF7C5CFF;
	public static final int ACCENT_HOVER = 0xFF9479FF;
	public static final int X_COLOR = 0xFF4FC3F7;
	public static final int O_COLOR = 0xFFFF6B9A;
	public static final int GREEN = 0xFF3DDC97;
	public static final int AMBER = 0xFFFFB547;
	public static final int RED = 0xFFFF5C5C;

	private Theme() {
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

	public static void endBatch(GuiGraphicsExtractor g) {
		batching = false;
		SHAPES.flush(g);
	}

	private static void submit(GuiGraphicsExtractor g) {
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
	public static void roundRect(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
		addRoundRect(SHAPES, x, y, w, h, r, color);
		submit(g);
	}

	/** Rounded rectangle with a 1px border. Use opaque colors. */
	public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int fill, int edge) {
		addRoundRect(SHAPES, x, y, w, h, r, edge);
		addRoundRect(SHAPES, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
		submit(g);
	}

	/** Soft drop shadow under a panel. */
	public static void shadow(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, float strength) {
		for (int i = 6; i >= 1; i--) {
			int a = Math.round(10 * strength);
			addRoundRect(SHAPES, x - i, y - i + 3, w + i * 2, h + i * 2, r + i, a << 24);
		}
		submit(g);
	}

	/** A small filled circle. */
	public static void dot(GuiGraphicsExtractor g, int cx, int cy, int radius, int color) {
		roundRect(g, cx - radius, cy - radius, radius * 2, radius * 2, radius, color);
	}

	// ----- smooth strokes drawn at real pixel size -----

	private static float guiScale() {
		return (float) Minecraft.getInstance().getWindow().getGuiScale();
	}

	/** Thick line from (x1,y1) to (x2,y2), drawn up to progress t (0..1). Coordinates are GUI units. */
	public static void line(GuiGraphicsExtractor g, float x1, float y1, float x2, float y2, float t, float thickness, int color) {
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
	public static void ring(GuiGraphicsExtractor g, float cx, float cy, float radius, float t, float thickness, int color) {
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

	public static void text(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color) {
		g.text(font, s, x, y, color, false);
	}

	public static void textCentered(GuiGraphicsExtractor g, Font font, String s, int cx, int y, int color) {
		g.text(font, s, cx - font.width(s) / 2, y, color, false);
	}

	/** Text drawn larger than normal, for titles. */
	public static void textScaled(GuiGraphicsExtractor g, Font font, String s, float x, float y, float scale, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.text(font, s, 0, 0, color, false);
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
