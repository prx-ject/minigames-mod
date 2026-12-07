package dev.minigames.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dev.minigames.game.ColorburstRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Colorburst cards, drawn at real pixel size in the mod's dark rounded style: a dark card with an edge
 * and a soft disc in its colour, the number or symbol in the middle and again small in the top left
 * corner. Wilds show a four-colour burst; the back shows the same burst on dark.
 *
 * <p>Every body added between {@link #begin} and {@link #flush} goes into one GUI element (see
 * {@link Shapes}); the text goes on top when the batch is flushed. Cards that overlap each other with
 * their middles showing must each be flushed on their own, so a later card covers the earlier text.
 */
final class ColorCards {
	/** Coral, amber, mint, sky. */
	static final int[] COLORS = {0xFFFF7A6B, 0xFFFFC14D, 0xFF4BD9A4, 0xFF5AB8FF};
	static final int WILD_EDGE = 0xFF9AA3B5;
	private static final int BODY = 0xFF171A21, BACK = 0xFF191C25, BACK_EDGE = 0xFF3A4150, SHADE = 0xFF0B0C10;

	private record Label(String text, float x, float y, float scale, int color, boolean centred) {
	}

	private static final Shapes BODIES = new Shapes();
	private static final List<Label> LABELS = new ArrayList<>();
	private static int[][] insets = new int[0][];
	private static float s = 1;
	private static boolean dim;

	private ColorCards() {
	}

	static void begin() {
		BODIES.clear();
		LABELS.clear();
		s = (float) Minecraft.getInstance().getWindow().getGuiScale();
	}

	/** The colour for a colour index 0..3 (anything else: the wild grey). */
	static int color(int index) {
		return index >= 0 && index < COLORS.length ? COLORS[index] : WILD_EDGE;
	}

	/**
	 * Adds a card at (x, y) of size w by h (GUI units). highlight 0..1 lights up the edge (a card that
	 * can be played); dimmed darkens it (one that can't). mini: corner label only (small fanned cards).
	 */
	static void card(int card, boolean faceUp, float x, float y, float w, float h, float highlight, boolean dimmed, boolean mini) {
		dim = dimmed;
		int X = Math.round(x * s), Y = Math.round(y * s), W = Math.max(3, Math.round(w * s)), H = Math.max(3, Math.round(h * s));
		int r = Math.max(1, Math.round(Math.min(w, h) * 0.16f * s));
		int e = Math.max(1, Math.round(s * 0.6f));
		round(X + e, Y + Math.max(1, Math.round(s)), W, H, r, 0x55000000);
		if (!faceUp) {
			round(X, Y, W, H, r, shade(Theme.lerp(BACK_EDGE, 0xFFFFFFFF, highlight * 0.4f)));
			round(X + e, Y + e, W - 2 * e, H - 2 * e, Math.max(0, r - e), shade(BACK));
			int in = Math.max(e + 1, Math.round(W * 0.12f));
			round(X + in, Y + in, W - 2 * in, H - 2 * in, Math.max(1, r - in / 2), shade(0xFF1F2330));
			burst(X + W / 2f, Y + H / 2f, Math.min(W, H) * 0.30f, 0.85f);
			dim = false;
			return;
		}
		boolean wild = ColorburstRules.isWild(card);
		int accent = wild ? WILD_EDGE : COLORS[ColorburstRules.color(card)];
		int edge = Theme.lerp(Theme.lerp(accent, Theme.PANEL_EDGE, 0.3f), 0xFFFFFFFF, highlight * 0.55f);
		int fill = Theme.lerp(BODY, accent, wild ? 0.06f : 0.13f);
		round(X, Y, W, H, r, shade(edge));
		round(X + e, Y + e, W - 2 * e, H - 2 * e, Math.max(0, r - e), shade(fill));
		float cx = X + W / 2f, cy = Y + H * 0.54f;
		float big = Math.min(W, H) * 0.36f;
		int value = ColorburstRules.value(card);
		int bright = Theme.lerp(accent, 0xFFFFFFFF, 0.12f);
		if (!mini) disc(cx, cy, big * 1.02f, shade(Theme.lerp(fill, accent, wild ? 0.10f : 0.2f)));
		if (!mini) {
			switch (value) {
				case ColorburstRules.SKIP -> icon(0, cx, cy, big * 0.78f, shade(bright));
				case ColorburstRules.REVERSE -> icon(1, cx, cy, big * 0.8f, shade(bright));
				case ColorburstRules.WILD -> burst(cx, cy, big * 0.9f, 1f);
				case ColorburstRules.WILD4 -> {
					burst(cx, cy, big * 0.9f, 0.55f);
					LABELS.add(new Label("+4", (cx) / s, (cy) / s - 4 * 1.25f, 1.25f, shade(0xFFFFFFFF), true));
				}
				default -> {
					String t = ColorburstRules.label(card);
					float sc = Math.min(1.6f, (w * 0.62f) / Math.max(6, t.length() * 6f));
					LABELS.add(new Label(t, cx / s, cy / s - 4 * sc, sc, shade(bright), true));
				}
			}
		}
		// the corner: the same number or symbol, small
		float cs = Math.max(2f, Math.min(w * 0.3f, 6.5f)) * s;
		float kx = X + e + cs * 0.75f, ky = Y + e + cs * 0.75f;
		switch (value) {
			case ColorburstRules.SKIP -> icon(0, kx, ky, cs * 0.62f, shade(bright));
			case ColorburstRules.REVERSE -> icon(1, kx, ky, cs * 0.66f, shade(bright));
			case ColorburstRules.WILD -> burst(kx, ky, cs * 0.6f, 1f);
			default -> {
				String t = value == ColorburstRules.WILD4 ? "+4" : ColorburstRules.label(card);
				float sc = w < 20 ? 0.6f : 0.75f;
				LABELS.add(new Label(t, (X + e) / s + 1.2f, (Y + e) / s + 1.2f, sc, shade(value == ColorburstRules.WILD4 ? 0xFFFFFFFF : bright), false));
			}
		}
		dim = false;
	}

	/** Draws everything added since {@link #begin}. */
	static void flush(GuiGraphicsExtractor g, Font font) {
		if (!BODIES.isEmpty()) {
			g.pose().pushMatrix();
			g.pose().scale(1 / s, 1 / s);
			BODIES.flush(g);
			g.pose().popMatrix();
		}
		for (Label l : LABELS) {
			float x = l.centred ? l.x - font.width(l.text) * l.scale / 2f : l.x;
			if (l.scale == 1f) g.text(font, l.text, Math.round(x), Math.round(l.y), l.color, false);
			else Theme.textScaled(g, font, l.text, x, l.y, l.scale, l.color);
		}
		LABELS.clear();
	}

	/** The four-colour burst on its own (menu icon, colour picker), centred at (cx, cy) in GUI units. */
	static void burstGui(GuiGraphicsExtractor g, float cx, float cy, float radius) {
		begin();
		burst(cx * s, cy * s, radius * s, 1f);
		flush(g, null);
	}

	private static int shade(int c) {
		return dim ? Theme.lerp(c, SHADE, 0.5f) : c;
	}

	// ----- shapes in real pixels -----

	/** Four discs, one per colour, in a diamond around (cx, cy). */
	private static void burst(float cx, float cy, float radius, float bright) {
		float d = radius * 0.52f, rr = radius * 0.42f;
		float[][] at = {{0, -d}, {d, 0}, {0, d}, {-d, 0}};
		for (int i = 0; i < 4; i++) disc(cx + at[i][0], cy + at[i][1], rr, shade(Theme.lerp(SHADE, COLORS[i], bright)));
	}

	private static void disc(float cx, float cy, float r, int color) {
		shape(cx, cy, r, r, color, (u, v) -> u * u + v * v <= 1f);
	}

	/** 0: skip (a ring with a bar through it), 1: reverse (two arrows, one each way). */
	private static void icon(int kind, float cx, float cy, float r, int color) {
		if (kind == 0) {
			shape(cx, cy, r, r, color, (u, v) -> {
				float d = u * u + v * v;
				return d <= 1f && (d >= 0.42f || Math.abs(u + v) < 0.34f);
			});
		} else {
			shape(cx, cy, r, r, color, (u, v) -> {
				boolean top = v >= -0.62f && v <= -0.22f && u >= -0.85f && u <= 0.25f
						|| u >= 0.2f && u <= 0.9f && Math.abs(v + 0.42f) <= (0.9f - u) * 0.8f;
				boolean bottom = v >= 0.22f && v <= 0.62f && u >= -0.25f && u <= 0.85f
						|| u <= -0.2f && u >= -0.9f && Math.abs(v - 0.42f) <= (u + 0.9f) * 0.8f;
				return top || bottom;
			});
		}
	}

	private interface Inside {
		boolean test(float u, float v);
	}

	/** Fills the pixels of a shape given by a test on (u, v) in -1..1 across a box of half-size hw by hh. */
	private static void shape(float cx, float cy, float hw, float hh, int color, Inside inside) {
		if (hw < 0.5f || hh < 0.5f) return;
		int x0 = Math.round(cx - hw), x1 = Math.round(cx + hw);
		int y0 = Math.round(cy - hh), y1 = Math.round(cy + hh);
		for (int py = y0; py < y1; py++) {
			float v = (py + 0.5f - cy) / hh;
			int start = -1;
			for (int px = x0; px <= x1; px++) {
				boolean in = px < x1 && inside.test((px + 0.5f - cx) / hw, v);
				if (in && start < 0) {
					start = px;
				} else if (!in && start >= 0) {
					BODIES.quad(start, py, px, py + 1, color);
					start = -1;
				}
			}
		}
	}

	private static void round(int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
		if (r == 0) {
			BODIES.quad(x, y, x + w, y + h, color);
			return;
		}
		BODIES.quad(x + r, y, x + w - r, y + h, color);
		BODIES.quad(x, y + r, x + r, y + h - r, color);
		BODIES.quad(x + w - r, y + r, x + w, y + h - r, color);
		int[] in = insets(r);
		for (int i = 0; i < r; i++) {
			BODIES.quad(x + in[i], y + i, x + r, y + i + 1, color);
			BODIES.quad(x + w - r, y + i, x + w - in[i], y + i + 1, color);
			BODIES.quad(x + in[i], y + h - i - 1, x + r, y + h - i, color);
			BODIES.quad(x + w - r, y + h - i - 1, x + w - in[i], y + h - i, color);
		}
	}

	private static int[] insets(int r) {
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
}
