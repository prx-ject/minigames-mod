package dev.minigames.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.MinigamesClient;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.MouseButtonEvent;

/**
 * Base for the mod's screens. Draws a dimmed backdrop, animates the panel in, and handles
 * buttons in an immediate-mode style: each frame, {@link #button} draws a button and remembers
 * where it is, and clicks are matched against those spots.
 */
public abstract class UiScreen extends dev.minigames.mc.McScreen {
	public enum Style { PRIMARY, SECONDARY, GHOST, DANGER, SUCCESS }

	private record Hit(int x, int y, int w, int h, Runnable action) {
	}

	private final List<Hit> hits = new ArrayList<>();
	private final Map<String, Float> hover = new HashMap<>();
	private long openedAt = MinigamesClient.now();
	private long lastFrame = MinigamesClient.now();
	protected float dt;
	protected int mouseX, mouseY;

	protected UiScreen(String title) {
		super(title);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	/** 0 to 1 over the first moments after opening. */
	protected float openProgress() {
		return Theme.easeOut((MinigamesClient.now() - openedAt) / 220f);
	}

	@Override
	public void extractBackground(Gfx g, int mouseX, int mouseY, float partialTick) {
		float a = Theme.clamp((MinigamesClient.now() - openedAt) / 180f);
		if (MinigamesClient.config().clearBackdrop && minecraft != null && minecraft.level != null) {
			// "See the world clearly": just a faint shade so the panel still stands out
			a *= 0.22f;
		}
		g.fillGradient(0, 0, width, height, Theme.alpha(Theme.BACKDROP_TOP, a), Theme.alpha(Theme.BACKDROP_BOTTOM, a));
		// a faint dirt-block checker, for the Minecraft feel (not over a world you asked to see clearly)
		boolean clear = MinigamesClient.config().clearBackdrop && minecraft != null && minecraft.level != null;
		if (!clear && !Theme.light()) Theme.checker(g, width, height, 12, Theme.alpha(0xFF7A5534, 0.07f * a));
	}

	// ----- the panel, for telling clicks on the game apart from clicks on the world -----

	private int panelX, panelY, panelW = -1, panelH;

	/** Records where this frame's main panel is (in screen coordinates before the open animation). */
	protected void panel(int x, int y, int w, int h) {
		panelX = x;
		panelY = y;
		panelW = w;
		panelH = h;
	}

	private boolean outsidePanel(double mx, double my) {
		return panelW > 0 && (mx < panelX || my < panelY || mx >= panelX + panelW || my >= panelY + panelH);
	}

	/** True while a text box has the keyboard, so movement keys typed into it don't move the player. */
	public boolean isTyping() {
		return editingAmount() || getFocused() instanceof net.minecraft.client.gui.components.EditBox box && box.isFocused() && box.visible;
	}

	/**
	 * Extra size for this screen's whole UI (1 = normal), scaled about the screen centre. Mouse
	 * positions are converted, so layout code works in the unscaled coordinates.
	 */
	protected float uiScale() {
		return 1f;
	}

	/** Screen coordinate to UI coordinate (undoing {@link #uiScale}). */
	protected double toUiX(double x) {
		float s = uiScale();
		return s == 1f ? x : (x - width / 2.0) / s + width / 2.0;
	}

	protected double toUiY(double y) {
		float s = uiScale();
		return s == 1f ? y : (y - height / 2.0) / s + height / 2.0;
	}

	/** Mouse position in real screen coordinates, for vanilla tooltips. */
	protected int rawMouseX, rawMouseY;

	@Override
	public void extractRenderState(Gfx g, int mouseX, int mouseY, float partialTick) {
		long now = MinigamesClient.now();
		dt = Math.min(0.1f, (now - lastFrame) / 1000f);
		lastFrame = now;
		rawMouseX = mouseX;
		rawMouseY = mouseY;
		float ui = uiScale();
		mouseX = (int) Math.floor(toUiX(mouseX));
		mouseY = (int) Math.floor(toUiY(mouseY));
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		hits.clear();
		sliders.clear();
		liveButtons.clear();

		if (ui != 1f) {
			g.pose().pushMatrix();
			g.pose().translate(width / 2f, height / 2f);
			g.pose().scale(ui, ui);
			g.pose().translate(-width / 2f, -height / 2f);
		}
		float p = openProgress();
		float scale = 0.94f + 0.06f * p;
		g.pose().pushMatrix();
		g.pose().translate(width / 2f, height / 2f + (1 - p) * 10);
		g.pose().scale(scale, scale);
		g.pose().translate(-width / 2f, -height / 2f);
		drawContents(g);
		drawExtras(g);
		g.pose().popMatrix();

		super.extractRenderState(g, mouseX, mouseY, partialTick); // vanilla widgets such as text boxes
		if (ui != 1f) g.pose().popMatrix();
	}

	// ----- sliders (immediate mode, like buttons) -----

	private record SliderHit(int x, int y, int w, int h, java.util.function.DoubleConsumer set, Runnable done) {
	}

	private final List<SliderHit> sliders = new ArrayList<>();
	private SliderHit dragging;

	/**
	 * A horizontal slider: a track with an optional gradient, the filled part and a knob. value is
	 * 0..1; set gets the new 0..1 value while dragging, done runs when the mouse is let go.
	 */
	protected void slider(Gfx g, String key, int x, int y, int w, float value, int[] gradient, boolean enabled,
			java.util.function.DoubleConsumer set, Runnable done) {
		value = Theme.clamp(value);
		boolean hov = enabled && isHovered(x - 4, y - 5, w + 8, 14);
		boolean active = dragging != null && dragging.x() == x - 4 && dragging.y() == y - 5;
		float hv = hoverAnim("slider:" + key, hov || active);
		int ty = y + 1, th = 4;
		Theme.beginBatch();
		if (gradient != null && gradient.length >= 2) {
			int segs = Math.max(1, Math.min(24, w / 4));
			for (int i = 0; i < segs; i++) {
				int sx = x + w * i / segs, ex = x + w * (i + 1) / segs;
				float f = (i + 0.5f) / segs * (gradient.length - 1);
				int a = Math.min(gradient.length - 2, (int) f);
				Theme.roundRect(g, sx, ty, ex - sx, th, 0, Theme.lerp(gradient[a], gradient[a + 1], f - a));
			}
		} else {
			Theme.roundRect(g, x, ty, w, th, 2, Theme.TRACK);
			Theme.roundRect(g, x, ty, Math.round(w * value), th, 2, enabled ? Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv) : Theme.TEXT_FAINT);
		}
		int kx = x + Math.round(w * value);
		int kr = 3 + Math.round(hv);
		Theme.dot(g, kx, ty + th / 2, kr + 1, Theme.light() ? Theme.TEXT_DIM : 0xFF000000);
		Theme.dot(g, kx, ty + th / 2, kr, enabled ? 0xFFFFFFFF : Theme.TEXT_FAINT);
		Theme.endBatch(g);
		if (enabled && !blocksInput()) sliders.add(new SliderHit(x - 4, y - 5, w + 8, 14, v -> set.accept(v), done));
	}

	private static double sliderValue(SliderHit s, double mx) {
		int inner = s.w() - 8;
		return Math.max(0, Math.min(1, (mx - (s.x() + 4)) / Math.max(1, inner)));
	}

	/** Only the part of a slider's area that's visible (for sliders inside a scrolling column). */
	protected void clipSliders(int top, int bottom) {
		sliders.removeIf(s -> s.y() + s.h() <= top || s.y() >= bottom);
	}

	private MouseButtonEvent toUi(MouseButtonEvent e) {
		if (uiScale() == 1f) return e;
		return e.at(toUiX(e.x()), toUiY(e.y()));
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		MouseButtonEvent e = toUi(event);
		if (dragging != null) {
			dragging.set().accept(sliderValue(dragging, e.x()));
			return true;
		}
		float s = uiScale();
		return super.mouseDragged(e, dx / s, dy / s);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging != null) {
			SliderHit d = dragging;
			dragging = null;
			if (d.done() != null) d.done().run();
			return true;
		}
		return super.mouseReleased(toUi(event));
	}

	@Override
	public void added() {
		super.added();
		// a pinned game screen is reused when it's brought back, so replay the open animation
		openedAt = MinigamesClient.now();
	}

	/**
	 * Draws just the panel, scaled by {@code scale} with its top left corner at (x, y), for the
	 * pinned view. No backdrop and no hover: the mouse belongs to the game while pinned.
	 */
	void drawPinned(Gfx g, int guiW, int guiH, float x, float y, float scale) {
		if (width != guiW || height != guiH) resize(guiW, guiH);
		long now = MinigamesClient.now();
		dt = Math.min(0.1f, (now - lastFrame) / 1000f);
		lastFrame = now;
		mouseX = mouseY = -10000;
		hits.clear();
		if (panelW <= 0) panel(0, 0, width, height);
		int bx = panelX, by = panelY, bw = panelW, bh = panelH;
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.pose().translate(-bx, -by);
		g.enableScissor(bx - 8, by - 8, bx + bw + 8, by + bh + 10);
		drawContents(g);
		g.disableScissor();
		g.pose().popMatrix();
		hits.clear();
	}

	/** The panel's size as last drawn, {w, h}; w is 0 before the first frame. */
	int[] panelSize() {
		return new int[] {Math.max(0, panelW), panelH};
	}

	/** Draw the screen. Use {@link #button} for anything clickable. */
	protected abstract void drawContents(Gfx g);

	/** Drawn after the contents in the full-size view only (not when pinned). */
	protected void drawExtras(Gfx g) {
	}

	/** Where this frame's panel is: {x, y, w, h}. */
	protected int[] panelRect() {
		return new int[] {panelX, panelY, panelW, panelH};
	}

	/**
	 * True when clicks must not change anything (watching someone else's match). Only buttons with
	 * the keys "leave", "menu" or starting with "spec:" still work then.
	 */
	protected boolean blocksInput() {
		return false;
	}

	private boolean allowHit;

	protected boolean isHovered(int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	/** Animated 0..1 hover amount for an element with the given key. */
	protected float hoverAnim(String key, boolean hovered) {
		float v = hover.getOrDefault(key, 0f);
		v = Theme.approach(v, hovered ? 1f : 0f, dt, 18f);
		hover.put(key, v);
		return v;
	}

	/** Registers a clickable area for this frame. */
	protected void clickable(int x, int y, int w, int h, Runnable action) {
		if (blocksInput() && !allowHit) return;
		hits.add(new Hit(x, y, w, h, action));
	}

	/** Draws a rounded pill button and makes it clickable. */
	// ----- typed amounts (custom bets): click a box, type a number, Enter -----

	private String amountKey;
	private final StringBuilder amountText = new StringBuilder();
	private java.util.function.IntConsumer amountSet;
	private int amountMax;
	private final int[] amountRect = new int[4];
	private long amountStartedAt;
	private long amountSeenAt;

	/** Starts typing an amount for the control with this key; the result goes to {@code set}, capped at max. */
	protected void startAmount(String key, int max, java.util.function.IntConsumer set) {
		amountKey = key;
		amountText.setLength(0);
		amountSet = set;
		amountMax = Math.max(0, max);
		amountStartedAt = dev.minigames.MinigamesClient.now();
		amountSeenAt = amountStartedAt;
		amountRect[2] = 0;
	}

	/** True while any amount is being typed (keys go to it, not to the game). */
	protected boolean editingAmount() {
		return amountKey != null;
	}

	protected boolean editingAmount(String key) {
		return key.equals(amountKey);
	}

	/** Sets the typed amount (empty: no change) and stops typing. */
	protected void commitAmount() {
		if (amountKey == null) return;
		String t = amountText.toString();
		java.util.function.IntConsumer set = amountSet;
		int max = amountMax;
		cancelAmount();
		if (t.isEmpty()) return;
		long v;
		try {
			v = Long.parseLong(t);
		} catch (NumberFormatException e) {
			return;
		}
		set.accept((int) Math.max(0, Math.min(max, v)));
	}

	protected void cancelAmount() {
		amountKey = null;
		amountSet = null;
		amountText.setLength(0);
	}

	/** The box being typed in: the digits so far and a caret (prompt shown while empty). */
	protected void drawAmountBox(Gfx g, int x, int y, int w, int h, String prompt) {
		amountRect[0] = x;
		amountRect[1] = y;
		amountRect[2] = w;
		amountRect[3] = h;
		amountSeenAt = dev.minigames.MinigamesClient.now();
		Theme.card(g, x, y, w, h, Math.min(h / 2, 4), Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, Theme.AMBER, 0.8f));
		boolean caret = ((dev.minigames.MinigamesClient.now() - amountStartedAt) / 450) % 2 == 0;
		int ty = y + (h - 8) / 2;
		if (amountText.length() == 0) {
			Theme.text(g, font, Theme.fit(font, prompt, w - 10), x + 5, ty, Theme.TEXT_FAINT);
			if (caret) g.fill(x + 4, ty - 1, x + 5, ty + 9, Theme.AMBER);
		} else {
			String t = Theme.fit(font, amountText.toString(), w - 10);
			Theme.text(g, font, t, x + 5, ty, 0xFFFFF2C4);
			int cx = x + 5 + font.width(t) + 1;
			if (caret) g.fill(cx, ty - 1, cx + 1, ty + 9, Theme.AMBER);
		}
	}

	/**
	 * A box that shows {@code value} and can be clicked to type any amount up to max. Enter or a click
	 * elsewhere sets it, Esc cancels, K adds three zeros.
	 */
	protected void amountField(Gfx g, String key, int x, int y, int w, int h, int value, int max, boolean enabled, java.util.function.IntConsumer set) {
		if (editingAmount(key)) {
			drawAmountBox(g, x, y, w, h, "Type");
			return;
		}
		float hv = hoverAnim("amount:" + key, enabled && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, Math.min(h / 2, 4), Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
				enabled ? Theme.lerp(Theme.SURFACE_EDGE, Theme.AMBER, 0.25f + 0.5f * hv) : Theme.SURFACE_EDGE);
		String v = Theme.fit(font, String.valueOf(value), w - 8);
		Theme.text(g, font, v, x + w - 4 - font.width(v), y + (h - 8) / 2, enabled ? Theme.TEXT : Theme.TEXT_FAINT);
		if (enabled) clickable(x, y, w, h, () -> startAmount(key, max, set));
	}

	/** Keys while typing an amount: digits, K (thousands), Backspace, Enter, Esc. Everything else is swallowed. */
	// Minecraft's own key constants: 26.3 reads keys through SDL, so its codes differ from GLFW's (1.20.1).
	private static final int[] DIGIT_KEYS = {InputConstants.KEY_0, InputConstants.KEY_1, InputConstants.KEY_2, InputConstants.KEY_3,
			InputConstants.KEY_4, InputConstants.KEY_5, InputConstants.KEY_6, InputConstants.KEY_7, InputConstants.KEY_8, InputConstants.KEY_9};
	private static final int[] NUMPAD_KEYS = {InputConstants.KEY_NUMPAD0, InputConstants.KEY_NUMPAD1, InputConstants.KEY_NUMPAD2,
			InputConstants.KEY_NUMPAD3, InputConstants.KEY_NUMPAD4, InputConstants.KEY_NUMPAD5, InputConstants.KEY_NUMPAD6,
			InputConstants.KEY_NUMPAD7, InputConstants.KEY_NUMPAD8, InputConstants.KEY_NUMPAD9};

	private boolean onAmountKey(int key) {
		for (int d = 0; d < 10; d++) {
			if (key == DIGIT_KEYS[d] || key == NUMPAD_KEYS[d]) {
				appendDigits(String.valueOf((char) ('0' + d)));
				return true;
			}
		}
		if (key == InputConstants.KEY_K) appendDigits(amountText.length() == 0 ? "1000" : "000");
		else if (key == InputConstants.KEY_BACKSPACE) {
			if (amountText.length() > 0) amountText.setLength(amountText.length() - 1);
		} else if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) commitAmount();
		else if (key == InputConstants.KEY_ESCAPE) cancelAmount();
		return true;
	}

	private void appendDigits(String d) {
		amountText.append(d);
		// no leading zeros, and nothing longer than the cap needs
		while (amountText.length() > 1 && amountText.charAt(0) == '0') amountText.deleteCharAt(0);
		int maxLen = String.valueOf(Math.max(1, amountMax)).length();
		if (amountText.length() > maxLen) amountText.setLength(maxLen);
		amountStartedAt = dev.minigames.MinigamesClient.now();
	}

	@Override
	public boolean keyPressed(dev.minigames.mc.KeyEvent event) {
		if (editingAmount()) {
			// the box went away (the round moved on, say): stop typing and let the key through
			if (dev.minigames.MinigamesClient.now() - amountSeenAt > 300) cancelAmount();
			else return onAmountKey(event.key());
		}
		if (runBinding(event.key())) return true;
		return super.keyPressed(event);
	}

	/** The chip tables cap a single bet here (the relay's limit). */
	public static final int MAX_TABLE_BET = 100_000;
	private static final int[] BET_CHIPS = {10, 50, 100, 500};
	private static final int[] BET_CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};

	/**
	 * The usual bet picker: "BET" with a typed-amount box and an All in pill, then 10/50/100/500 chips and
	 * Clear. max is the most the bet may be (what the player can cover). Returns the height it took.
	 */
	protected int betRow(Gfx g, String key, String label, int x, int y, int w, int bet, int max, boolean enabled, java.util.function.IntConsumer set) {
		max = Math.max(0, Math.min(max, MAX_TABLE_BET));
		Theme.text(g, font, label, x, y, Theme.TEXT_FAINT);
		int fw = Math.max(44, font.width(String.valueOf(bet)) + 12);
		amountField(g, key + ":bet", x + w - fw, y - 2, fw, 12, bet, max, enabled, set);
		final int all = max;
		allInPill(g, key, x + font.width(label) + 6, y, enabled && all >= 10, () -> set.accept(all));
		y += 11;
		int r = 9, gap = Math.max(3, (w - 44 - BET_CHIPS.length * r * 2) / BET_CHIPS.length);
		Theme.beginBatch();
		for (int i = 0; i < BET_CHIPS.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = enabled && bet + BET_CHIPS[i] <= max;
			float hv = hoverAnim(key + ":chip" + i, can && isHovered(ccx - r, ccy - r, r * 2, r * 2));
			int col = can ? BET_CHIP_COLORS[i] : Theme.lerp(BET_CHIP_COLORS[i], Theme.PANEL, 0.7f);
			int lift = Math.round(hv * 2);
			Theme.dot(g, ccx, ccy - lift, r, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
			Theme.dot(g, ccx, ccy - lift, r - 2, col);
		}
		Theme.endBatch(g);
		for (int i = 0; i < BET_CHIPS.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = enabled && bet + BET_CHIPS[i] <= max;
			Theme.textCentered(g, font, String.valueOf(BET_CHIPS[i]), ccx + 1, ccy - 4, can ? 0xFFFFFFFF : Theme.TEXT_FAINT);
			final int add = BET_CHIPS[i];
			if (can) clickable(ccx - r, ccy - r, r * 2, r * 2, () -> set.accept(bet + add));
		}
		button(g, key + ":clear", "Clear", x + w - 40, y + 1, 40, 16, Style.GHOST, enabled && bet > 0, () -> set.accept(0));
		return 11 + r * 2 + 10;
	}

	/**
	 * "YOUR CHIPS" and the amount, big. Returns the height it took. In the experimental layout the chips go in a
	 * pill beside this frame's Back button instead (the same spot on every casino game), and this takes no room.
	 */
	protected int chipsHeader(Gfx g, int x, int y, int shown) {
		if (dev.minigames.MinigamesClient.config().experimentalUi && backX >= 0) {
			chipsPill(g, backX - 6, backY, shown);
			return 0;
		}
		Theme.text(g, font, "YOUR CHIPS", x, y, Theme.TEXT_FAINT);
		Theme.textScaled(g, font, String.valueOf(shown), x, y + 11, 1.5f, Theme.AMBER);
		return 32;
	}

	/** A coin and the chip count in a small pill, 16 tall, ending at right. */
	protected void chipsPill(Gfx g, int right, int y, int shown) {
		String n = String.valueOf(shown);
		int w = font.width(n) + 24, x = right - w;
		Theme.card(g, x, y, w, 16, 8, Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, 0xFFC9971F, 0.6f));
		Theme.beginBatch();
		Theme.dot(g, x + 9, y + 8, 4, 0xFFC9971F);
		Theme.dot(g, x + 9, y + 8, 2, 0xFFFFCF5C);
		Theme.endBatch(g);
		Theme.text(g, font, n, x + 17, y + 4, Theme.AMBER);
	}

	/** The standard casino screen frame: panel, title, subtitle and Back. Returns {px, py, pw, ph}. */
	/** What casinoFrame's Back button does; null goes to the menu. */
	protected Runnable backAction;

	protected int[] casinoFrame(Gfx g, String title, String subtitle, int maxW, int maxH) {
		int pw = Math.min(maxW, width - 20), ph = Math.min(maxH, height - 20);
		int px = (width - pw) / 2, py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);
		Theme.textScaled(g, font, title, px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, subtitle, px + 16 + Math.round(font.width(title) * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, Style.SECONDARY, true,
				backAction != null ? backAction : () -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);
		return new int[] {px, py, pw, ph};
	}

	/** Draws the "offline / needs the new relay" note when the wallet isn't known yet. Returns true if it did. */
	protected boolean casinoOffline(Gfx g, String game, int px, int py, int pw, int ph) {
		if (dev.minigames.MinigamesClient.state().wallet().known()) return false;
		boolean offline = dev.minigames.MinigamesClient.connection().status() != dev.minigames.net.RelayConnection.Status.ONLINE;
		int cy = py + ph / 2;
		Theme.textCentered(g, font, offline ? "Offline" : game + " needs the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
		Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
				px + pw / 2, cy + 6, Theme.TEXT_DIM);
		return true;
	}
	private static final long ALL_IN_ARM_MS = 2500;
	private String armedKey;
	private long armedAt;

	/**
	 * A small "All in" pill for bet rows. The first click arms it ("Confirm all in"); a second click within a
	 * couple of seconds runs the action, so one stray click can't bet everything. Returns its width.
	 */
	protected int allInPill(Gfx g, String key, int x, int y, boolean enabled, Runnable action) {
		long now = dev.minigames.MinigamesClient.now();
		boolean armed = enabled && armed(key);
		String label = armed ? "Confirm all in" : "All in";
		int w = font.width(label) + 8, h = 11;
		float hv = hoverAnim("allin:" + key, enabled && isHovered(x, y - 2, w, h));
		int fill = armed ? Theme.lerp(Theme.RED, 0xFF000000, 0.25f - 0.15f * hv)
				: Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv);
		int edge = armed ? Theme.RED : enabled ? Theme.lerp(Theme.SURFACE_EDGE, Theme.AMBER, 0.35f + 0.4f * hv) : Theme.SURFACE_EDGE;
		Theme.card(g, x, y - 2, w, h, h / 2, fill, edge);
		Theme.textCentered(g, font, label, x + w / 2, y, armed ? 0xFFFFFFFF : enabled ? Theme.AMBER : Theme.TEXT_FAINT);
		if (enabled) {
			clickable(x, y - 2, w, h, () -> confirmClick(key, action));
		}
		return w;
	}

	/** True while the control with this key is waiting for its confirming second click. */
	protected boolean armed(String key) {
		return key.equals(armedKey) && dev.minigames.MinigamesClient.now() - armedAt < ALL_IN_ARM_MS;
	}

	/** First click arms the control; a second one within a couple of seconds runs the action. */
	protected void confirmClick(String key, Runnable action) {
		if (armed(key)) {
			armedKey = null;
			action.run();
		} else {
			armedKey = key;
			armedAt = dev.minigames.MinigamesClient.now();
		}
	}

	// ----- keyboard shortcuts -----

	/** A key that presses the first of these buttons that's on screen and enabled; name is the hint drawn on it. */
	private record Binding(int key, String name, String[] buttons) {
	}

	private final java.util.List<Binding> bindings = new java.util.ArrayList<>();
	/** Enabled buttons drawn this frame, by key. */
	private final java.util.Map<String, Runnable> liveButtons = new java.util.HashMap<>();

	/** Makes key press a button (the first of these that's on screen and enabled), and puts its name on the button. */
	protected void bind(int key, String name, String... buttons) {
		bindings.add(new Binding(key, name, buttons));
	}

	private String bindingName(String button) {
		for (Binding b : bindings) {
			for (String k : b.buttons()) if (k.equals(button)) return b.name();
		}
		return null;
	}

	/** Runs a bound button for this key. True if one ran. */
	private boolean runBinding(int key) {
		if (bindings.isEmpty() || blocksInput()) return false;
		if (getFocused() instanceof net.minecraft.client.gui.components.EditBox box && box.isFocused()) return false; // typing
		for (Binding b : bindings) {
			if (b.key() != key) continue;
			for (String k : b.buttons()) {
				Runnable r = liveButtons.get(k);
				if (r != null) {
					r.run();
					dev.minigames.Sounds.click();
					return true;
				}
			}
		}
		return false;
	}

	/** Where this screen's Back button was last drawn (-1: none yet), for {@link #chipsHeader}. */
	private int backX = -1, backY;

	protected void button(Gfx g, String key, String label, int x, int y, int w, int h, Style style, boolean enabled, Runnable action) {
		if (key.equals("back")) {
			backX = x;
			backY = y;
		}
		boolean hovered = enabled && isHovered(x, y, w, h);
		float hv = hoverAnim(key, hovered);
		int fill, edge, textColor;
		switch (style) {
			case PRIMARY -> {
				fill = Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv);
				edge = Theme.lerp(Theme.ACCENT_EDGE, Theme.lerp(Theme.ACCENT_HOVER, 0xFFFFFFFF, 0.2f), hv);
				textColor = Theme.ON_ACCENT;
			}
			case SUCCESS -> {
				float k = Theme.light() ? 0.9f : 0.4f;
				fill = Theme.lerp(Theme.lerp(Theme.SURFACE, Theme.GREEN, k), Theme.lerp(Theme.SURFACE, Theme.GREEN, k + 0.1f), hv);
				edge = Theme.lerp(Theme.lerp(Theme.SURFACE, Theme.GREEN, k + 0.15f), Theme.GREEN, hv);
				textColor = 0xFFFFFFFF;
			}
			case DANGER -> {
				fill = Theme.lerp(Theme.SURFACE, Theme.lerp(Theme.SURFACE, Theme.RED, 0.25f), hv);
				edge = Theme.lerp(Theme.SURFACE_EDGE, Theme.RED, hv);
				textColor = Theme.lerp(Theme.lerp(Theme.RED, Theme.TEXT, Theme.light() ? 0f : 0.3f), Theme.TEXT, hv);
			}
			case GHOST -> {
				fill = Theme.lerp(Theme.PANEL, Theme.SURFACE_HOVER, hv);
				edge = Theme.lerp(Theme.PANEL, Theme.SURFACE_EDGE, hv);				textColor = Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv);
			}
			default -> {
				fill = Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv);
				edge = Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv);
				textColor = Theme.TEXT;
			}
		}
		if (!enabled) {
			fill = Theme.SURFACE;
			edge = Theme.SURFACE_EDGE;
			textColor = Theme.TEXT_FAINT;
		}
		int lift = Math.round(hv);
		if (style == Style.GHOST && enabled) Theme.card(g, x, y - lift, w, h, Math.min(h / 2, 4), fill, edge);
		else Theme.bevel(g, x, y - lift, w, h, h / 2, fill, edge);
		Theme.textCentered(g, font, label, x + w / 2, y - lift + (h - 8) / 2, textColor);
		if (enabled) {
			allowHit = key.equals("leave") || key.equals("menu") || key.startsWith("spec:");
			clickable(x, y, w, h, action);
			allowHit = false;
			if (!bindings.isEmpty()) {
				liveButtons.put(key, action);
				// its shortcut, small at the right end when there's room
				String tag = bindingName(key);
				dev.minigames.MinigamesConfig cfg = MinigamesClient.config();
				if (tag != null && (cfg == null || cfg.keyHints)) {
					float s = 0.75f;
					int tw = Math.round(font.width(tag) * s);
					if (font.width(label) + 2 * (tw + 6) <= w) {
						Theme.textScaled(g, font, tag, x + w - 5 - tw, y - lift + (h - 6) / 2f, s, Theme.alpha(textColor, 0.6f));
					}
				}
			}
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		event = toUi(event);
		if (editingAmount()) {
			boolean onBox = amountRect[2] > 0 && event.x() >= amountRect[0] && event.x() < amountRect[0] + amountRect[2]
					&& event.y() >= amountRect[1] && event.y() < amountRect[1] + amountRect[3];
			if (onBox) return true;
			commitAmount(); // a click elsewhere sets what was typed, then does what it was for
		}
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			for (int i = sliders.size() - 1; i >= 0; i--) {
				SliderHit s = sliders.get(i);
				if (event.x() >= s.x() && event.x() < s.x() + s.w() && event.y() >= s.y() && event.y() < s.y() + s.h()) {
					dragging = s;
					setFocused(null);
					s.set().accept(sliderValue(s, event.x()));
					return true;
				}
			}
		}
		if (super.mouseClicked(event, doubleClick)) return true;
		double mx = event.x(), my = event.y();
		// "Attack and use outside the board": clicks on the world around the panel
		if (outsidePanel(mx, my) && dev.minigames.BackgroundInput.click(event.button())) return true;
		// 26.3 uses SDL button numbers: left is 1 (InputConstants.MOUSE_BUTTON_LEFT), not GLFW's 0.
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
		for (int i = hits.size() - 1; i >= 0; i--) {
			Hit h = hits.get(i);
			if (mx >= h.x && mx < h.x + h.w && my >= h.y && my < h.y + h.h) {
				dev.minigames.Sounds.click();
				h.action.run();
				return true;
			}
		}
		return false;
	}
}
