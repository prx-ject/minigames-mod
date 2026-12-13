package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.game.GameSession;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;

/** Base for a screen that shows one match, with the pieces every game screen shares. */
public abstract class GameScreenBase extends UiScreen {
	protected final GameSession session;

	protected GameScreenBase(GameSession session) {
		super(session.game().name());
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, "Space", "rematch");
		this.session = session;
	}

	public GameSession session() {
		return session;
	}

	/** Watching someone else's match: nothing on the board can be clicked. */
	protected boolean spectating() {
		return session.spectating();
	}

	@Override
	protected boolean blocksInput() {
		return session.spectating();
	}

	/** "You" when playing; the followed player's name when spectating a 1-on-1 match. */
	protected String you() {
		return session.spectating() ? session.me() : "You";
	}

	/** "Spectating" badge and watcher list above the panel; "N watching" for players. */
	@Override
	protected void drawExtras(Gfx g) {
		int[] r = panelRect();
		if (r[2] <= 0) return;
		drawWagerBadge(g, r);
		java.util.List<String> w = session.watchers();
		String label;
		int accent;
		dev.minigames.ReplayPlayer rp = session.replay();
		if (rp != null) {
			rp.tick();
			dev.minigames.Replays.Replay rr = rp.replay();
			String res = switch (rr.result()) {
				case "win" -> "you won";
				case "loss" -> rr.opponent() + " won";
				default -> "a draw";
			};
			label = "Replay  ·  your last game vs " + rr.opponent() + "  ·  " + res;
			accent = Theme.ACCENT;
		} else if (session.spectating()) {
			String others = w.isEmpty() ? "" : "  ·  watching: " + String.join(", ", w);
			label = (session.isLive() ? "Spectating" : "Spectating  ·  catching up") + others;
			accent = Theme.AMBER;
		} else if (!w.isEmpty()) {
			label = w.size() + " watching";
			accent = Theme.TEXT_DIM;
		} else {
			return;
		}
		label = Theme.fit(font, label, Math.max(80, r[2] - 20));
		int bw = font.width(label) + 22, bh = 14;
		int bx = r[0] + (r[2] - bw) / 2;
		int by = r[1] - bh - 4;
		if (by < 2) by = r[1] + r[3] + 4; // no room above: below the panel
		if (by + bh > height) return;
		float pulse = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 400.0);
		Theme.beginBatch();
		Theme.card(g, bx, by, bw, bh, bh / 2, Theme.PANEL, Theme.lerp(Theme.PANEL_EDGE, accent, 0.5f));
		Theme.dot(g, bx + 9, by + bh / 2, 3, Theme.lerp(Theme.PANEL_EDGE, accent, session.spectating() && rp == null ? 0.5f + 0.5f * pulse : 0.8f));
		Theme.endBatch(g);
		Theme.text(g, font, label, bx + 16, by + 3, session.spectating() ? Theme.TEXT : Theme.TEXT_DIM);
		if (!session.spectating() && isHovered(bx, by, bw, bh)) {
			String names = Theme.fit(font, String.join(", ", w), width - 20);
			int nw = font.width(names) + 12;
			int nx = Math.min(mouseX + 8, width - nw - 4);
			Theme.card(g, nx, mouseY + 10, nw, 14, 6, Theme.TOOLTIP, Theme.SURFACE_EDGE);
			Theme.text(g, font, names, nx + 6, mouseY + 13, Theme.TEXT_DIM);
		}
	}

	/** The wager above the panel's left edge: the pot while a round is on, then how it went. */
	private void drawWagerBadge(Gfx g, int[] r) {
		String line = session.wagerLine();
		if (line.isEmpty()) return;
		int res = session.wagerResult();
		boolean live = "live".equals(session.wagerState());
		int accent = live ? 0xFFFFD770 : res > 0 ? Theme.GREEN : res < 0 ? Theme.RED : Theme.TEXT_DIM;
		int bw = font.width(line) + 24, bh = 14;
		int bx = r[0] + 6;
		int by = r[1] - bh - 4;
		if (by < 2) by = r[1] + r[3] + 4;
		if (by + bh > height) {
			// no room outside the panel (short windows): in the header row, just left of Leave
			int leaveW = session.wagerAtRisk() ? Math.max(50, font.width("Lose " + session.wager() + "?") + 14) : 50;
			bx = r[0] + r[2] - 16 - leaveW - 6 - bw;
			by = r[1] + 13;
		}
		Theme.beginBatch();
		Theme.card(g, bx, by, bw, bh, bh / 2, Theme.PANEL, Theme.lerp(Theme.PANEL_EDGE, accent, 0.6f));
		// a little chip
		Theme.dot(g, bx + 9, by + bh / 2, 4, 0xFFC9971F);
		Theme.dot(g, bx + 9, by + bh / 2, 2, 0xFFFFCF5C);
		Theme.endBatch(g);
		Theme.text(g, font, line, bx + 17, by + 3, live ? 0xFFFFD770 : accent);
	}

	/** Leave button: quits a running match, or just closes a finished one. */
	protected void leaveMatch() {
		if (session.replay() != null) {
			backToWatchTab();
			return;
		}
		if (session.isEnded()) MinigamesClient.state().forget(session);
		else MinigamesClient.state().leave(session);
		dev.minigames.mc.Mc.setScreen(new MenuScreen());
	}

	/** A replay closes back to the Watch tab, where it was opened. */
	private void backToWatchTab() {
		MenuScreen m = new MenuScreen();
		m.showTab(2);
		dev.minigames.mc.Mc.setScreen(m);
	}

	@Override
	public void onClose() {
		if (session.replay() != null) {
			backToWatchTab();
			return;
		}
		// Closing with Esc keeps the match running; it stays in the menu under "Your matches".
		if (session.isEnded()) MinigamesClient.state().forget(session);
		super.onClose();
	}

	/** True while something on screen shouldn't be cut off by minimizing after a move (an animation, say). */
	protected boolean holdOpen() {
		return false;
	}

	boolean canAutoMinimize() {
		return !holdOpen();
	}

	@Override
	public void removed() {
		super.removed();
		// "Pin the game over the world": a closed match stays on the HUD
		Overlay.onGameScreenRemoved(this);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		// the focus key puts the match back into its pinned view
		dev.minigames.ReplayPlayer rp = session.replay();
		if (rp != null && !isTyping()) {
			int k = event.key();
			if (k == com.mojang.blaze3d.platform.InputConstants.KEY_LEFT) rp.back();
			else if (k == com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT) rp.forward();
			else if (k == com.mojang.blaze3d.platform.InputConstants.KEY_SPACE) rp.togglePlay();
			else if (k == com.mojang.blaze3d.platform.InputConstants.KEY_HOME) rp.toStart();
			else if (k == com.mojang.blaze3d.platform.InputConstants.KEY_END) rp.toEnd();
			else return super.keyPressed(event);
			return true;
		}
		if (Overlay.enabled() && !isTyping() && dev.minigames.mc.Keys.focusMatches(event)) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	/** Title on the left and a Leave/Close button on the right. */
	protected void header(Gfx g, String title, int px, int py, int pw) {
		Theme.textScaled(g, font, title, px + 16, py + 14, 1.35f, Theme.TEXT);
		leaveButton(g, px + pw - 16, py + 12);
		if (session.replay() != null) replayControls(g, px + 16 + Math.round(font.width(title) * 1.35f) + 10, px + pw - 16 - 50 - 10, py + 12);
	}

	/** Start, back, play/pause, forward and end, with "move k/n", centred between left and right. */
	protected void replayControls(Gfx g, int left, int right, int y) {
		dev.minigames.ReplayPlayer rp = session.replay();
		if (rp == null) return;
		String count = rp.position() + "/" + rp.total();
		int countW = font.width(count) + 8;
		int[] ws = {22, 18, 38, 18, 22};
		int total = countW;
		for (int w : ws) total += w + 3;
		if (right - left < total) {
			// tight: drop the count and the end buttons
			ws = new int[] {0, 18, 38, 18, 0};
			total = 18 + 38 + 18 + 6;
			countW = 0;
		}
		int x = left + Math.max(0, (right - left - total) / 2);
		boolean atStart = rp.position() == 0, atEnd = rp.position() >= rp.total();
		if (ws[0] > 0) {
			button(g, "spec:replay-start", "<<", x, y, ws[0], 16, UiScreen.Style.SECONDARY, !atStart, rp::toStart);
			x += ws[0] + 3;
		}
		button(g, "spec:replay-back", "<", x, y, ws[1], 16, UiScreen.Style.SECONDARY, !atStart, rp::back);
		x += ws[1] + 3;
		button(g, "spec:replay-play", rp.playing() ? "Pause" : atEnd ? "Again" : "Play", x, y, ws[2], 16, UiScreen.Style.PRIMARY, true, rp::togglePlay);
		x += ws[2] + 3;
		button(g, "spec:replay-fwd", ">", x, y, ws[3], 16, UiScreen.Style.SECONDARY, !atEnd, rp::forward);
		x += ws[3] + 3;
		if (ws[4] > 0) {
			button(g, "spec:replay-end", ">>", x, y, ws[4], 16, UiScreen.Style.SECONDARY, !atEnd, rp::toEnd);
			x += ws[4] + 3;
		}
		if (countW > 0) Theme.text(g, font, count, x + 4, y + 4, Theme.TEXT_DIM);
	}

	/**
	 * Leave/Close, right-aligned at rightX. While my chips are on a wagered round, leaving loses them, so it
	 * takes a second click ("Lose 250?").
	 */
	protected void leaveButton(Gfx g, int rightX, int y) {
		if (session.wagerAtRisk()) {
			String label = armed("leave") ? "Lose " + session.wager() + "?" : "Leave";
			int bw = Math.max(50, font.width(label) + 14);
			button(g, "leave", label, rightX - bw, y, bw, 16, UiScreen.Style.DANGER, true, () -> confirmClick("leave", this::leaveMatch));
			return;
		}
		button(g, "leave", session.isEnded() || session.replay() != null ? "Close" : "Leave", rightX - 50, y, 50, 16, UiScreen.Style.DANGER, true, this::leaveMatch);
	}

	/** Rounded name chip. Leaves room on the left (centre x+12, y+11) for the caller's icon. */
	protected void chip(Gfx g, int x, int y, int w, String name) {
		Theme.card(g, x, y, w, 22, 11, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.text(g, font, Theme.fit(font, name, w - 28), x + 22, y + 7, Theme.TEXT);
	}

	/** Status line under the board; pops in larger when a round has just ended. */
	protected void statusText(Gfx g, String status, int color, boolean pop, long since, int cx, int y, int maxW) {
		if (pop) {
			float s = 1f + 0.25f * Theme.easeOutBack((MinigamesClient.now() - since) / 400f);
			String fitted = Theme.fit(font, status, Math.round(maxW / s));
			int w = Math.round(font.width(fitted) * s);
			Theme.textScaled(g, font, fitted, cx - w / 2f, y, s, color);
		} else {
			Theme.textCentered(g, font, Theme.fit(font, status, maxW), cx, y, color);
		}
	}

	/** Rematch / Accept rematch / Waiting button, with a hint when the opponent asked first. */
	protected void rematchButton(Gfx g, int cx, int by, int maxW, boolean iWant, boolean theyWant, Runnable request) {
		rematchButton(g, cx, by, maxW, iWant, theyWant, request, true);
	}

	/** As above; {@code hint} false leaves out the "wants a rematch" line above the button. */
	protected void rematchButton(Gfx g, int cx, int by, int maxW, boolean iWant, boolean theyWant, Runnable request, boolean hint) {
		if (session.replay() != null) return;
		if (session.spectating()) {
			String w = iWant && theyWant ? "Starting a rematch" : iWant || theyWant ? "A rematch was asked for" : "Waiting for a rematch";
			Theme.textCentered(g, font, w, cx, by + 6, Theme.TEXT_FAINT);
			return;
		}
		String label;
		UiScreen.Style style;
		if (iWant) {
			label = "Waiting for " + session.opponent();
			style = UiScreen.Style.SECONDARY;
		} else if (theyWant) {
			label = "Accept rematch";
			style = UiScreen.Style.SUCCESS;
		} else {
			label = "Rematch";
			style = UiScreen.Style.PRIMARY;
		}
		int w = Math.min(maxW, Math.max(100, font.width(label) + 24));
		button(g, "rematch", Theme.fit(font, label, w - 12), cx - w / 2, by, w, 20, style, !iWant, request);
		if (hint && theyWant && !iWant) Theme.textCentered(g, font, session.opponent() + " wants a rematch", cx, by - 12, Theme.TEXT_DIM);
	}

	/** Shown once the match has ended for good (someone left or disconnected). */
	protected void backToMenuButton(Gfx g, int cx, int by) {
		button(g, "menu", "Back to menu", cx - 50, by, 100, 20, UiScreen.Style.SECONDARY, true, () -> {
			MinigamesClient.state().forget(session);
			dev.minigames.mc.Mc.setScreen(new MenuScreen());
		});
	}

	/** Sliding underline that shows whose turn it is (0 = left chip, 1 = right chip). */
	protected float slideBar(Gfx g, float current, float target, int leftX, int rightX, int y, int chipW, int color) {
		if (current < 0) current = target;
		current = Theme.approach(current, target, dt, 14f);
		int barX = Math.round(leftX + (rightX - leftX) * current);
		Theme.roundRect(g, barX + 10, y, chipW - 20, 2, 1, color);
		return current;
	}
}
