package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.game.RpsSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Rock Paper Scissors, best of 3. */
public final class RpsScreen extends GameScreenBase {
	public static final int[] CHOICE_COLORS = {0xFFFFB547, 0xFF4FC3F7, 0xFFFF6B9A};
	/** Slide in, flip, then hold the result this long (ms) before the next throw. */
	private static final int SLIDE_MS = 350, FLIP_AT = 400, FLIP_MS = 300, REVEAL_MS = 2200;
	private static final int MY_COLOR = Theme.X_COLOR, THEIR_COLOR = Theme.O_COLOR;
	private static final int CARD_BACK = 0xFF232838;

	private final RpsSession game;
	private int px, py, pw, ph;

	public RpsScreen(RpsSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(340, width - 24);
		ph = Math.min(300, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
	}

	@Override
	protected boolean holdOpen() {
		// don't minimize while both picks are in and waiting to be shown, or the cards are flipping
		RpsSession.Throw t = game.lastThrow();
		boolean flipping = t != null && MinigamesClient.now() - t.at() < REVEAL_MS;
		return flipping || (game.myChoice() >= 0 && game.theyAreReady());
	}

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.shadow(g, px, py, pw, ph, 14, 1f);
		Theme.card(g, px, py, pw, ph, 14, Theme.PANEL, Theme.PANEL_EDGE);
		header(g, "Rock Paper Scissors", px, py, pw);

		RpsSession.Throw t = game.lastThrow();
		boolean revealing = t != null && (game.isMatchOver() || now - t.at() < REVEAL_MS);
		drawPlayers(g, t, now);
		if (revealing) drawReveal(g, t, now);
		else drawPicker(g, now);
		drawFooter(g, t, revealing, now);
	}

	// ----- players and series score -----

	private void drawPlayers(GuiGraphicsExtractor g, RpsSession.Throw t, long now) {
		int y = py + 40;
		int chipW = (pw - 32 - 56) / 2;
		int leftX = px + 16, rightX = px + pw - 16 - chipW;

		// hide the point from the throw being revealed until its cards have flipped
		boolean hidden = t != null && now - t.at() < FLIP_AT + FLIP_MS;
		int mine = game.myScore() - (hidden && t.outcome() == RpsSession.Outcome.WIN ? 1 : 0);
		int theirs = game.theirScore() - (hidden && t.outcome() == RpsSession.Outcome.LOSS ? 1 : 0);

		drawChip(g, leftX, y, chipW, you(), MY_COLOR, mine, "me");
		drawChip(g, rightX, y, chipW, game.opponent(), THEIR_COLOR, theirs, "them");
		Theme.textCentered(g, font, "Best of 3", px + pw / 2, y + 3, Theme.TEXT_FAINT);
		String series = game.myMatchWins() + " - " + game.theirMatchWins();
		Theme.textCentered(g, font, series, px + pw / 2, y + 13, Theme.TEXT_DIM);
	}

	private void drawChip(GuiGraphicsExtractor g, int x, int y, int w, String name, int color, int score, String key) {
		Theme.card(g, x, y, w, 22, 11, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.dot(g, x + 12, y + 11, 4, color);
		int pipsW = RpsSession.WINS_NEEDED * 10;
		Theme.text(g, font, Theme.fit(font, name, w - 28 - pipsW), x + 22, y + 7, Theme.TEXT);
		for (int i = 0; i < RpsSession.WINS_NEEDED; i++) {
			int cx = x + w - 12 - (RpsSession.WINS_NEEDED - 1 - i) * 10;
			float fill = hoverAnim("pip:" + key + i, score > i);
			Theme.dot(g, cx, y + 11, 4, Theme.SURFACE_EDGE);
			if (fill > 0.02f) Theme.dot(g, cx, y + 11, Math.max(1, Math.round(4 * fill)), Theme.lerp(Theme.SURFACE_EDGE, color, fill));
		}
	}

	// ----- picking -----

	private void drawPicker(GuiGraphicsExtractor g, long now) {
		int gap = 10;
		int top = py + 80;
		int cw = (pw - 32 - gap * 2) / 3;
		int ch = Math.min(100, Math.max(56, ph - 80 - 84));
		boolean canPick = game.canPick();
		int picked = game.myChoice();

		for (int i = 0; i < 3; i++) {
			int x = px + 16 + i * (cw + gap);
			boolean hovered = canPick && isHovered(x, top, cw, ch);
			float hv = hoverAnim("card" + i, hovered);
			float sel = hoverAnim("picked" + i, picked == i);
			int accent = CHOICE_COLORS[i];
			int lift = Math.round(hv * 4 + sel * 4);
			int fill = Theme.lerp(Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE, accent, 0.18f), sel);
			int edge = Theme.lerp(Theme.lerp(Theme.SURFACE_EDGE, accent, hv * 0.8f), accent, sel);
			boolean dim = picked >= 0 && picked != i;
			int iconColor = dim ? Theme.lerp(accent, Theme.SURFACE, 0.65f) : accent;
			int textColor = dim ? Theme.TEXT_FAINT : Theme.TEXT;

			Theme.card(g, x, top - lift, cw, ch, 12, fill, edge);
			drawIcon(g, i, x + cw / 2f, top - lift + (ch - 12) / 2f, Math.min(cw, ch) * 0.28f, iconColor);
			Theme.textCentered(g, font, RpsSession.NAMES[i], x + cw / 2, top - lift + ch - 14, textColor);
			if (canPick) {
				final int c = i;
				clickable(x, top - lift, cw, ch, () -> game.pick(c));
			}
		}

		int y = top + ch + 12;
		int cx = px + pw / 2;
		String dots = ".".repeat((int) ((now / 400) % 4));
		if (session.isEnded()) return;
		if (spectating()) {
			int peek = game.theirPeek();
			Theme.textCentered(g, font, Theme.fit(font, you() + (picked >= 0 ? " picked " + RpsSession.NAMES[picked] : " is choosing" + dots), pw - 24), cx, y,
					picked >= 0 ? MY_COLOR : Theme.TEXT_FAINT);
			Theme.textCentered(g, font, Theme.fit(font, game.opponent() + (peek >= 0 ? " picked " + RpsSession.NAMES[peek] : " is choosing" + dots), pw - 24), cx, y + 12,
					peek >= 0 ? THEIR_COLOR : Theme.TEXT_FAINT);
			return;
		}
		if (picked < 0) {
			Theme.textCentered(g, font, "Pick your move", cx, y, Theme.TEXT);
			if (game.theyAreReady()) Theme.textCentered(g, font, game.opponent() + " is ready", cx, y + 12, Theme.GREEN);
			else Theme.textCentered(g, font, game.opponent() + " is choosing" + dots, cx, y + 12, Theme.TEXT_FAINT);
		} else {
			Theme.textCentered(g, font, Theme.fit(font, "Waiting for " + game.opponent() + dots, pw - 24), cx, y, Theme.TEXT_DIM);
			if (game.theyAreReady()) Theme.textCentered(g, font, "Revealing" + dots, cx, y + 12, Theme.TEXT_FAINT);
		}
	}

	// ----- reveal -----

	private void drawReveal(GuiGraphicsExtractor g, RpsSession.Throw t, long now) {
		long age = now - t.at();
		int cw = Math.min(96, (pw - 80) / 2);
		int ch = Math.min(110, Math.max(64, ph - 80 - 100));
		int top = py + 78;
		int cx = px + pw / 2;
		int leftTarget = cx - 10 - cw, rightTarget = cx + 10;

		float slide = Theme.easeOut(age / (float) SLIDE_MS);
		int leftX = Math.round(px - cw + (leftTarget - (px - cw)) * slide);
		int rightX = Math.round(px + pw + (rightTarget - (px + pw)) * slide);
		float flip = Theme.clamp((age - FLIP_AT) / (float) FLIP_MS);
		boolean faceUp = flip >= 0.5f;
		float scaleX = faceUp ? flip * 2 - 1 : 1 - flip * 2;
		boolean done = flip >= 1;

		int myEdge = CHOICE_COLORS[t.mine()], theirEdge = CHOICE_COLORS[t.theirs()];
		boolean myDim = false, theirDim = false;
		if (done) {
			switch (t.outcome()) {
				case WIN -> {
					myEdge = Theme.GREEN;
					theirDim = true;
				}
				case LOSS -> {
					theirEdge = Theme.GREEN;
					myDim = true;
				}
				case TIE -> {
					myEdge = Theme.AMBER;
					theirEdge = Theme.AMBER;
				}
			}
		}

		g.enableScissor(px + 1, py + 1, px + pw - 1, py + ph - 1);
		drawRevealCard(g, leftX, top, cw, ch, t.mine(), faceUp, scaleX, myEdge, myDim);
		drawRevealCard(g, rightX, top, cw, ch, t.theirs(), faceUp, scaleX, theirEdge, theirDim);
		g.disableScissor();

		if (slide > 0.6f) {
			Theme.textCentered(g, font, Theme.fit(font, you(), cw), leftTarget + cw / 2, top + ch + 6, Theme.TEXT_DIM);
			Theme.textCentered(g, font, Theme.fit(font, game.opponent(), cw), rightTarget + cw / 2, top + ch + 6, Theme.TEXT_DIM);
		}
		if (done && !game.isMatchOver()) {
			// small countdown bar to the next throw
			float left = 1 - Theme.clamp((age - FLIP_AT - FLIP_MS) / (float) (REVEAL_MS - FLIP_AT - FLIP_MS));
			int bw = Math.round(80 * left);
			Theme.roundRect(g, cx - 40, top + ch + 20, 80, 2, 1, Theme.SURFACE_EDGE);
			if (bw > 0) Theme.roundRect(g, cx - 40, top + ch + 20, bw, 2, 1, Theme.TEXT_FAINT);
		}
	}

	private void drawRevealCard(GuiGraphicsExtractor g, int x, int y, int w, int h, int choice, boolean faceUp, float scaleX, int edge,
			boolean dim) {
		float ccx = x + w / 2f, ccy = y + h / 2f;
		g.pose().pushMatrix();
		g.pose().translate(ccx, ccy);
		g.pose().scale(Math.max(0.02f, scaleX), 1f);
		g.pose().translate(-ccx, -ccy);
		if (faceUp) {
			int accent = CHOICE_COLORS[choice];
			int fill = Theme.lerp(Theme.SURFACE, accent, dim ? 0.05f : 0.16f);
			int iconColor = dim ? Theme.lerp(accent, Theme.SURFACE, 0.6f) : accent;
			Theme.card(g, x, y, w, h, 12, fill, dim ? Theme.SURFACE_EDGE : edge);
			drawIcon(g, choice, ccx, y + (h - 12) / 2f, Math.min(w, h) * 0.3f, iconColor);
			Theme.textCentered(g, font, RpsSession.NAMES[choice], Math.round(ccx), y + h - 15, dim ? Theme.TEXT_FAINT : Theme.TEXT);
		} else {
			Theme.card(g, x, y, w, h, 12, CARD_BACK, Theme.SURFACE_EDGE);
			Theme.roundRect(g, x + 6, y + 6, w - 12, h - 12, 8, 0xFF1C2130);
			float s = 2f;
			Theme.textScaled(g, font, "?", ccx - font.width("?") * s / 2f, ccy - 4 * s, s, Theme.TEXT_FAINT);
		}
		g.pose().popMatrix();
	}

	// ----- footer -----

	private void drawFooter(GuiGraphicsExtractor g, RpsSession.Throw t, boolean revealing, long now) {
		int cx = px + pw / 2;
		int by = py + ph - 32;
		if (session.isEnded()) {
			Theme.textCentered(g, font, Theme.fit(font, session.endReason(), pw - 24), cx, by - 16, Theme.RED);
			backToMenuButton(g, cx, by);
			return;
		}
		if (!revealing) return;
		long resultAt = t.at() + FLIP_AT + FLIP_MS;
		if (now < resultAt) return;

		int y = by - 18;
		if (game.isMatchOver() && now >= resultAt + 500) {
			String score = game.myScore() + "-" + game.theirScore();
			boolean won = game.iWonMatch();
			String text = won ? (spectating() ? you() + " wins the match " + score : "You win the match " + score + "!") : game.opponent() + " wins the match " + score;
			statusText(g, text, won ? Theme.GREEN : Theme.RED, true, resultAt + 500, cx, y - 14, pw - 24);
			rematchButton(g, cx, by, pw - 40, game.iWantRematch(), game.theyWantRematch(), game::requestRematch);
			return;
		}
		String text;
		int color;
		switch (t.outcome()) {
			case WIN -> {
				text = spectating() ? you() + " wins the round" : "You win the round";
				color = Theme.GREEN;
			}
			case LOSS -> {
				text = game.opponent() + " wins the round";
				color = Theme.RED;
			}
			default -> {
				text = "Tie, go again";
				color = Theme.AMBER;
			}
		}
		statusText(g, text, color, true, resultAt, cx, y, pw - 24);
	}

	// ----- icons, drawn from shapes -----

	/** Draws the icon for a choice centred at (cx,cy); s is roughly half its size. */
	public static void drawIcon(GuiGraphicsExtractor g, int choice, float cx, float cy, float s, int color) {
		switch (choice) {
			case RpsSession.ROCK -> drawRock(g, cx, cy, s, color);
			case RpsSession.PAPER -> drawPaper(g, cx, cy, s, color);
			default -> drawScissors(g, cx, cy, s, color);
		}
	}

	private static void drawRock(GuiGraphicsExtractor g, float cx, float cy, float s, int color) {
		int dark = Theme.lerp(color, 0xFF000000, 0.3f);
		int light = Theme.lerp(color, 0xFFFFFFFF, 0.25f);
		// a lumpy stone: a few overlapping circles
		Theme.dot(g, Math.round(cx), Math.round(cy + s * 0.1f), Math.max(2, Math.round(s * 0.78f)), dark);
		Theme.dot(g, Math.round(cx - s * 0.32f), Math.round(cy - s * 0.12f), Math.max(2, Math.round(s * 0.5f)), color);
		Theme.dot(g, Math.round(cx + s * 0.3f), Math.round(cy - s * 0.02f), Math.max(2, Math.round(s * 0.55f)), color);
		Theme.dot(g, Math.round(cx), Math.round(cy + s * 0.3f), Math.max(2, Math.round(s * 0.5f)), color);
		Theme.dot(g, Math.round(cx - s * 0.3f), Math.round(cy - s * 0.3f), Math.max(1, Math.round(s * 0.14f)), light);
	}

	private static void drawPaper(GuiGraphicsExtractor g, float cx, float cy, float s, int color) {
		int w = Math.max(6, Math.round(s * 1.3f)), h = Math.max(8, Math.round(s * 1.7f));
		int x = Math.round(cx - w / 2f), y = Math.round(cy - h / 2f);
		int fold = Math.max(2, Math.round(s * 0.35f));
		int line = Theme.lerp(color, 0xFF000000, 0.35f);
		Theme.roundRect(g, x, y, w, h, 2, color);
		// folded corner
		Theme.roundRect(g, x + w - fold, y, fold, fold, 0, Theme.lerp(color, 0xFF000000, 0.2f));
		Theme.roundRect(g, x + w - fold, y, fold, 1, 0, Theme.lerp(color, 0xFFFFFFFF, 0.3f));
		int lines = 4;
		for (int i = 0; i < lines; i++) {
			int ly = y + fold + 3 + i * Math.max(2, (h - fold - 6) / lines);
			int lw = i == lines - 1 ? (w - 6) * 2 / 3 : w - 6;
			if (ly < y + h - 2) Theme.roundRect(g, x + 3, ly, lw, 1, 0, line);
		}
	}

	private static void drawScissors(GuiGraphicsExtractor g, float cx, float cy, float s, int color) {
		float th = Math.max(1.5f, s * 0.16f);
		// blades cross in the middle
		Theme.line(g, cx - s * 0.22f, cy + s * 0.32f, cx + s * 0.55f, cy - s * 0.85f, 1, th, color);
		Theme.line(g, cx + s * 0.22f, cy + s * 0.32f, cx - s * 0.55f, cy - s * 0.85f, 1, th, color);
		// handles
		Theme.ring(g, cx - s * 0.38f, cy + s * 0.58f, s * 0.26f, 1, th, color);
		Theme.ring(g, cx + s * 0.38f, cy + s * 0.58f, s * 0.26f, 1, th, color);
		Theme.dot(g, Math.round(cx), Math.round(cy - s * 0.05f), Math.max(1, Math.round(th * 0.7f)), Theme.lerp(color, 0xFFFFFFFF, 0.4f));
	}
}
