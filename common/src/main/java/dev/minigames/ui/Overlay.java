package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.game.GameSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.screens.Screen;

/**
 * "Pin the game over the world": while it's on, closing a game screen leaves the match drawn as a
 * small live panel on the HUD. No screen is open, so the mouse stays grabbed and the camera,
 * vanilla controls and other mods (Tweakeroo's periodic attack/use, for example) work as normal.
 * The focus key opens the full screen to make a move; after the move it goes back to the pin.
 */
public final class Overlay {
	public static final String[] CORNERS = {"Top left", "Top right", "Bottom left", "Bottom right"};
	public static final String[] SIZES = {"Small", "Medium", "Large"};
	/** Pinned panel width as a share of the screen width, per size. */
	private static final float[] WIDTH_SHARE = {0.30f, 0.38f, 0.48f};
	private static final int MARGIN = 8;
	/** A finished match stays pinned this long, then goes away. */
	private static final long ENDED_LINGER_MS = 10_000;
	/** Pause after your move before going back to the pinned view, so the move can be seen landing. */
	private static final long RETURN_DELAY_MS = 700;

	private static GameScreenBase pinned;
	private static long endedSince = -1;
	private static int noticeTop = MARGIN;
	/** Left edge of a pinned panel in the top right corner, or -1. */
	private static int pinLeft = -1;

	// watching the open game screen for "you just moved"
	private static GameScreenBase watched;
	private static boolean wasMyTurn;
	private static long returnAt = -1;

	private Overlay() {
	}

	public static boolean enabled() {
		MinigamesConfig cfg = MinigamesClient.config();
		return cfg != null && cfg.pinnedOverlay;
	}

	public static GameScreenBase pinned() {
		return enabled() ? pinned : null;
	}

	private static boolean isLive(GameSession s) {
		return MinigamesClient.state().sessions().contains(s);
	}

	/** A game screen was closed or replaced by another screen. */
	static void onGameScreenRemoved(GameScreenBase screen) {
		if (!isLive(screen.session())) {
			if (pinned == screen) pinned = null;
			return;
		}
		if (!enabled()) return;
		pinned = screen;
		endedSince = -1;
	}

	/** Opens the pinned match full size. Returns false if nothing is pinned. */
	public static boolean focus() {
		GameScreenBase p = pinned();
		if (p == null) return false;
		dev.minigames.mc.Mc.setScreen(p);
		return true;
	}

	/** Called at the end of every client tick. */
	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (!enabled()) {
			pinned = null;
			watched = null;
			returnAt = -1;
			return;
		}
		long now = MinigamesClient.now();
		Screen current = dev.minigames.mc.Mc.screen();

		if (pinned != null) {
			GameSession s = pinned.session();
			if (!isLive(s)) {
				pinned = null;
			} else if (s.isEnded()) {
				if (endedSince < 0) endedSince = now;
				else if (now - endedSince > ENDED_LINGER_MS && current != pinned) {
					MinigamesClient.state().forget(s);
					pinned = null;
				}
			} else {
				endedSince = -1;
			}
		}

		// after a move in the full screen, go back to the pinned view
		if (current instanceof GameScreenBase gs) {
			GameSession s = gs.session();
			boolean mine = s.isMyTurn();
			if (gs != watched) {
				watched = gs;
				wasMyTurn = mine;
				returnAt = -1;
			} else {
				if (mine || s.isEnded()) returnAt = -1;
				else if (wasMyTurn && returnAt < 0) returnAt = now + RETURN_DELAY_MS;
				wasMyTurn = mine;
				if (!MinigamesClient.config().autoMinimize) returnAt = -1; // "Minimize after my move" off
				if (returnAt >= 0 && now >= returnAt && !gs.canAutoMinimize()) returnAt = now + 100;
				if (returnAt >= 0 && now >= returnAt) {
					returnAt = -1;
					gs.onClose();
				}
			}
		} else {
			watched = null;
			returnAt = -1;
		}
	}

	/** Where the notice pop-ups should start, so they sit below a top-right pin. */
	public static int noticeTop() {
		return pinned() == null ? MARGIN : noticeTop;
	}

	/** Where a pinned match in the top right corner starts on the left, or -1 when there isn't one. */
	public static int pinLeft() {
		return pinned() == null || noticeTop == MARGIN ? -1 : pinLeft;
	}

	/** HUD element: draws the pinned match. */
	public static void render(Gfx g) {
		noticeTop = MARGIN;
		pinLeft = -1;
		GameScreenBase p = pinned();
		if (p == null) return;
		Minecraft mc = Minecraft.getInstance();
		if (dev.minigames.mc.Mc.screen() instanceof UiScreen) return; // our own screens cover it anyway
		MinigamesConfig cfg = MinigamesClient.config();
		int gw = g.guiWidth(), gh = g.guiHeight();

		int[] size = p.panelSize();
		int pw = size[0] > 0 ? size[0] : gw, ph = size[0] > 0 ? size[1] : gh;
		float share = WIDTH_SHARE[Math.floorMod(cfg.pinSize, WIDTH_SHARE.length)];
		float scale = Math.min(1f, Math.min(share * gw / pw, 0.62f * gh / ph));
		int w = Math.round(pw * scale), h = Math.round(ph * scale);
		int corner = Math.floorMod(cfg.pinCorner, 4);
		boolean left = corner == 0 || corner == 2, top = corner < 2;
		int badgeH = 14;
		int x = left ? MARGIN : gw - MARGIN - w;
		int y = top ? MARGIN : gh - MARGIN - h - badgeH - 4;

		p.drawPinned(g, gw, gh, x, y, scale);

		// "your turn" pulse, or how to open it
		Font font = mc.font;
		GameSession s = p.session();
		String key = MinigamesClient.focusKeyName();
		String label;
		int accent;
		if (s.isEnded()) {
			label = "Match over, " + key + " to see it";
			accent = Theme.TEXT_FAINT;
		} else if (s.isMyTurn()) {
			label = "Your turn, press " + key;
			accent = Theme.GREEN;
		} else {
			label = (s.spectating() ? "Watching  ·  " : "") + key + " to open";
			accent = Theme.TEXT_FAINT;
		}
		label = Theme.fit(font, label, Math.max(60, w));
		int bw = font.width(label) + 16;
		int bx = left ? x : x + w - bw;
		int by = y + h + 4;
		boolean myTurn = !s.isEnded() && s.isMyTurn();
		float pulse = myTurn ? 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 260.0) : 0f;
		Theme.beginBatch();
		if (myTurn) Theme.roundRect(g, bx - 2, by - 2, bw + 4, badgeH + 4, (badgeH + 4) / 2, Theme.alpha(Theme.GREEN, 0.35f * pulse));
		Theme.card(g, bx, by, bw, badgeH, badgeH / 2, Theme.PANEL, myTurn ? Theme.lerp(Theme.PANEL_EDGE, Theme.GREEN, pulse) : Theme.PANEL_EDGE);
		Theme.endBatch(g);
		Theme.text(g, font, label, bx + 8, by + 3, myTurn ? Theme.lerp(Theme.TEXT, Theme.GREEN, 0.4f + 0.4f * pulse) : accent);

		if (top && !left) {
			noticeTop = by + badgeH + 6;
			pinLeft = Math.min(x, bx);
		}
	}
}
