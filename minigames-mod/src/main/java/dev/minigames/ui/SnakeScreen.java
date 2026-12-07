package dev.minigames.ui;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.Leaderboards;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.game.SnakeSim;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/**
 * Snake: a solo arcade game on a grid. Arrow keys or WASD steer; every glowing pellet makes the snake
 * one longer and a little faster. Rules are in {@link SnakeSim}; this screen draws it, handles input
 * and keeps the local best and the relay's high score table, like Updraft.
 */
public final class SnakeScreen extends UiScreen {
	public static final String GAME_ID = "snake";
	public static final int ACCENT = 0xFF7BE08A;
	private static final int ACCENT_BRIGHT = 0xFFC9F7CF;
	private static final int FIELD = 0xFF0E1214, FIELD_EDGE = 0xFF243029, CHECK = 0xFF121719;
	private static final int HEAD = 0xFF9BF0A6, TAIL = 0xFF2E8F52, EYE = 0xFF0B1410;
	private static final int FOOD = 0xFFFF7A6B, FOOD_CORE = 0xFFFFD2C8;
	private static final int GOLD = 0xFFFFD166;
	/** The game-over card waits this long so the crash can be seen, and so a held key doesn't skip it. */
	private static final long CARD_DELAY_MS = 450;

	private SnakeSim sim = new SnakeSim(System.nanoTime());
	private boolean paused;
	private long lastNanos = System.nanoTime();

	// run end
	private long deadAt = -1;
	private int finalScore;
	private boolean localNewBest;
	private boolean submitted;

	// effects
	private long scoredAt = -1;
	private long eatenAt = -1;
	private int eatenCell = -1;

	// layout, computed each frame
	private int px, py, pw, ph;
	private int fx, fy, fw, fh;

	public SnakeScreen() {
		super("Snake");
	}

	@Override
	protected void init() {
		MinigamesClient.state().leaderboards().request(GAME_ID);
	}

	/** Movement keys must not walk the player while WASD steers the snake. */
	@Override
	public boolean isTyping() {
		return true;
	}

	private static MinigamesConfig cfg() {
		return MinigamesClient.config();
	}

	// ----- layout -----

	private void layout() {
		pw = Math.min(480, width - 20);
		ph = Math.min(290, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		int side = sideWidth();
		int availW = pw - 28 - side - 14, availH = ph - 40 - 14;
		int cell = Math.max(2, Math.min(availW / SnakeSim.COLS, availH / SnakeSim.ROWS));
		fw = cell * SnakeSim.COLS;
		fh = cell * SnakeSim.ROWS;
		fx = px + 14 + (availW - fw) / 2;
		fy = py + 40 + (availH - fh) / 2;
	}

	private int sideWidth() {
		return Math.max(100, Math.min(150, Math.round(pw * 0.3f)));
	}

	// ----- drawing -----

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		tickSim();
		layout();
		panel(px, py, pw, ph);
		Theme.shadow(g, px, py, pw, ph, 12, 1f);
		Theme.card(g, px, py, pw, ph, 12, Theme.PANEL, Theme.PANEL_EDGE);

		Theme.textScaled(g, font, "Snake", px + 16, py + 14, 1.35f, Theme.TEXT);
		String sub = paused ? "Paused" : sim.phase() == SnakeSim.Phase.RUNNING ? "Esc to pause" : "Solo  ·  beat your best";
		Theme.text(g, font, sub, px + 16 + Math.round(font.width("Snake") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "leave", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true, this::backToMenu);
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		drawField(g);
		drawSide(g);

		if (paused) drawPause(g);
		else if (sim.phase() == SnakeSim.Phase.READY) drawReady(g);
		else if (sim.phase() == SnakeSim.Phase.DEAD && MinigamesClient.now() - deadAt >= CARD_DELAY_MS) drawGameOver(g);
	}

	private void tickSim() {
		long nowNs = System.nanoTime();
		double frame = (nowNs - lastNanos) / 1e9;
		lastNanos = nowNs;
		if (sim.phase() == SnakeSim.Phase.RUNNING && minecraft != null && !minecraft.isWindowActive()) paused = true;
		if (paused) return;
		int before = sim.score();
		int food = sim.food();
		SnakeSim.Phase was = sim.phase();
		sim.advance(frame);
		if (sim.score() > before) {
			scoredAt = MinigamesClient.now();
			eatenAt = scoredAt;
			eatenCell = food;
			sound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.9f + Math.min(0.8f, sim.score() * 0.02f), 0.35f);
		}
		if (was == SnakeSim.Phase.RUNNING && sim.phase() == SnakeSim.Phase.DEAD) onRunOver();
	}

	private void drawField(GuiGraphicsExtractor g) {
		long now = MinigamesClient.now();
		int shake = 0;
		if (deadAt >= 0 && now - deadAt < 260) shake = (int) Math.round(Math.sin(now / 18.0) * 2 * (1 - (now - deadAt) / 260.0));

		Theme.card(g, fx - 2, fy - 2, fw + 4, fh + 4, 6, FIELD, FIELD_EDGE);
		g.enableScissor(fx, fy, fx + fw, fy + fh);
		float s = (float) minecraft.getWindow().getGuiScale();
		double u = fw / (double) SnakeSim.COLS * s; // one cell in real pixels
		g.pose().pushMatrix();
		g.pose().translate(fx + shake, fy);
		g.pose().scale(1 / s, 1 / s);
		int W = (int) Math.round(SnakeSim.COLS * u), H = (int) Math.round(SnakeSim.ROWS * u);
		double a = sim.alpha();

		Theme.beginBatch();
		// a faint checkerboard so the grid can be read
		for (int y = 0; y < SnakeSim.ROWS; y++) {
			for (int x = (y & 1); x < SnakeSim.COLS; x += 2) {
				int x0 = (int) Math.round(x * u), y0 = (int) Math.round(y * u);
				Theme.roundRect(g, x0, y0, (int) Math.round((x + 1) * u) - x0, (int) Math.round((y + 1) * u) - y0, 0, CHECK);
			}
		}

		// the pellet: a soft pulsing glow with a bright core
		int food = sim.food();
		if (food >= 0) {
			float pulse = 0.5f + 0.5f * (float) Math.sin(now / 180.0);
			int cx = (int) Math.round((food % SnakeSim.COLS + 0.5) * u), cy = (int) Math.round((food / SnakeSim.COLS + 0.5) * u);
			Theme.dot(g, cx, cy, (int) Math.round(u * (1.05 + 0.15 * pulse)), Theme.alpha(FOOD, 0.08f));
			Theme.dot(g, cx, cy, (int) Math.round(u * (0.72 + 0.08 * pulse)), Theme.alpha(FOOD, 0.16f));
			Theme.dot(g, cx, cy, (int) Math.round(u * 0.36), FOOD);
			Theme.dot(g, cx - (int) Math.round(u * 0.1), cy - (int) Math.round(u * 0.1), Math.max(1, (int) Math.round(u * 0.13)), FOOD_CORE);
		}
		// a ring that spreads out where a pellet was just eaten
		if (eatenAt >= 0 && now - eatenAt < 320 && eatenCell >= 0) {
			float f = (now - eatenAt) / 320f;
			int cx = (int) Math.round((eatenCell % SnakeSim.COLS + 0.5) * u), cy = (int) Math.round((eatenCell / SnakeSim.COLS + 0.5) * u);
			Theme.dot(g, cx, cy, (int) Math.round(u * (0.5 + 1.2 * f)), Theme.alpha(ACCENT_BRIGHT, 0.22f * (1 - f)));
		}

		// the snake: a smooth tube through the cell centres, moving between ticks
		boolean dead = sim.phase() == SnakeSim.Phase.DEAD;
		List<double[]> pts = bodyPoints(a);
		int r = Math.max(1, (int) Math.round(u * 0.40));
		int n = pts.size();
		for (int i = n - 1; i >= 1; i--) {
			double[] p = pts.get(i), q = pts.get(i - 1);
			float t = n <= 2 ? 0 : (i - 1) / (float) (n - 2);
			int color = Theme.lerp(HEAD, TAIL, t);
			if (dead) color = Theme.lerp(color, 0xFF3A4048, 0.45f);
			int x0 = (int) Math.round(Math.min(p[0], q[0]) * u) - r, y0 = (int) Math.round(Math.min(p[1], q[1]) * u) - r;
			int x1 = (int) Math.round(Math.max(p[0], q[0]) * u) + r, y1 = (int) Math.round(Math.max(p[1], q[1]) * u) + r;
			Theme.roundRect(g, x0, y0, x1 - x0, y1 - y0, r, color);
		}
		// the head with two eyes looking where it's going
		double[] h = pts.get(0);
		int hx = (int) Math.round(h[0] * u), hy = (int) Math.round(h[1] * u);
		int headR = Math.max(1, (int) Math.round(u * 0.46));
		Theme.dot(g, hx, hy, (int) Math.round(u * 0.8), Theme.alpha(dead ? Theme.RED : ACCENT, 0.10f));
		Theme.dot(g, hx, hy, headR, dead ? Theme.lerp(HEAD, Theme.RED, 0.6f) : HEAD);
		SnakeSim.Dir d = sim.dir();
		double fwd = u * 0.16, side = u * 0.2;
		int eyeR = Math.max(1, (int) Math.round(u * 0.1));
		for (int k = -1; k <= 1; k += 2) {
			int ex = (int) Math.round(hx + d.dx * fwd + (-d.dy) * side * k);
			int ey = (int) Math.round(hy + d.dy * fwd + d.dx * side * k);
			Theme.dot(g, ex, ey, eyeR, EYE);
		}
		Theme.endBatch(g);

		// red flash on a crash
		if (deadAt >= 0 && now - deadAt < 220) {
			float fl = 1 - (now - deadAt) / 220f;
			Theme.roundRect(g, 0, 0, W, H, 0, Theme.alpha(0xFFFF6B6B, 0.22f * fl));
		}
		g.pose().popMatrix();
		g.disableScissor();

		// score, big and centred at the top of the field
		if (sim.phase() != SnakeSim.Phase.READY) {
			String sc = String.valueOf(sim.phase() == SnakeSim.Phase.DEAD ? finalScore : sim.score());
			float pop = scoredAt < 0 ? 0 : 1 - Theme.clamp((now - scoredAt) / 250f);
			float big = 2.2f + 0.35f * pop;
			int w = Math.round(font.width(sc) * big);
			Theme.textScaled(g, font, sc, fx + fw / 2f - w / 2f + 1, fy + 7, big, 0x80000000);
			Theme.textScaled(g, font, sc, fx + fw / 2f - w / 2f, fy + 6, big, Theme.alpha(Theme.lerp(Theme.TEXT, ACCENT_BRIGHT, pop), 0.85f));
		}
	}

	/**
	 * Points of the body's centre line in cells, head first: the head between its last two cells,
	 * then every corner cell, then the tail between its last two cells (or still, when it grew).
	 */
	private List<double[]> bodyPoints(double a) {
		List<Integer> now = sim.body(), prev = sim.prevBody();
		List<double[]> pts = new ArrayList<>();
		int m = prev.size();
		double[] h0 = centre(prev.get(0)), h1 = centre(now.get(0));
		pts.add(new double[] {h0[0] + (h1[0] - h0[0]) * a, h0[1] + (h1[1] - h0[1]) * a});
		if (sim.tailStayed() || m < 2) {
			for (int i = 0; i < m; i++) pts.add(centre(prev.get(i)));
		} else {
			for (int i = 0; i < m - 1; i++) pts.add(centre(prev.get(i)));
			double[] t0 = centre(prev.get(m - 1)), t1 = centre(prev.get(m - 2));
			pts.add(new double[] {t0[0] + (t1[0] - t0[0]) * a, t0[1] + (t1[1] - t0[1]) * a});
		}
		return pts;
	}

	private static double[] centre(int cell) {
		return new double[] {cell % SnakeSim.COLS + 0.5, cell / SnakeSim.COLS + 0.5};
	}

	private void drawSide(GuiGraphicsExtractor g) {
		int sw = sideWidth();
		int x = px + pw - 14 - sw, y = py + 44;
		int bottom = py + ph - 12;
		g.fill(x - 8, py + 44, x - 7, bottom, Theme.PANEL_EDGE);
		Theme.text(g, font, "LEADERBOARD", x, y, Theme.TEXT_FAINT);
		y += 13;

		int bestH = 34;
		int by = bottom - bestH;
		int rowH = 11;
		int top = Math.max(1, Math.min(10, (by - 8 - y - rowH - 3) / rowH));
		LeaderboardPanel.draw(g, font, GAME_ID, x, y, sw, top, rowH, false, bestShown(), ACCENT);

		Theme.card(g, x - 2, by, sw + 4, bestH, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.text(g, font, "YOUR BEST", x + 6, by + 6, Theme.TEXT_FAINT);
		String best = String.valueOf(bestShown());
		Theme.textScaled(g, font, best, x + 6, by + 17, 1.3f, GOLD);
		Leaderboards lb = MinigamesClient.state().leaderboards();
		Leaderboards.Board b = lb.board(GAME_ID);
		String rank = b != null && b.youRank() > 0 && lb.status(GAME_ID) == Leaderboards.Status.READY
				? "#" + b.youRank() + " of " + b.total()
				: cfg().snakeRuns + (cfg().snakeRuns == 1 ? " run" : " runs");
		int room = sw - 22 - Math.round(font.width(best) * 1.3f);
		rank = Theme.fit(font, rank, room);
		Theme.text(g, font, rank, x + sw - 4 - font.width(rank), by + 19, Theme.TEXT_DIM);
	}

	/** The best to show: this computer's, or the relay's if that's higher (played elsewhere). */
	public static int bestShown() {
		int best = cfg().snakeBest;
		Leaderboards.Board b = MinigamesClient.state().leaderboards().board(GAME_ID);
		if (b != null && b.youRank() > 0) best = Math.max(best, b.youScore());
		return best;
	}

	private void dim(GuiGraphicsExtractor g) {
		Theme.roundRect(g, fx, fy, fw, fh, 5, 0x9A07080C);
	}

	private void drawReady(GuiGraphicsExtractor g) {
		float pulse = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 300.0);
		String msg = "Press an arrow key or WASD to start";
		int w = font.width(msg) + 24, h = 20;
		int x = fx + (fw - w) / 2, y = fy + fh - 44;
		Theme.card(g, x, y, w, h, h / 2, Theme.PANEL, Theme.lerp(Theme.PANEL_EDGE, ACCENT, 0.35f + 0.5f * pulse));
		Theme.textCentered(g, font, msg, fx + fw / 2, y + 6, Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, pulse));
		String best = bestShown() > 0 ? "Best " + bestShown() : "Eat the glowing pellets, don't hit the walls or yourself";
		Theme.textCentered(g, font, Theme.fit(font, best, fw - 10), fx + fw / 2, y + h + 5, Theme.TEXT_FAINT);
	}

	private void drawPause(GuiGraphicsExtractor g) {
		dim(g);
		int w = Math.min(fw - 20, 150), h = 74;
		int x = fx + (fw - w) / 2, y = fy + (fh - h) / 2;
		Theme.shadow(g, x, y, w, h, 10, 0.8f);
		Theme.card(g, x, y, w, h, 10, Theme.PANEL, Theme.PANEL_EDGE);
		Theme.textCentered(g, font, "Paused", x + w / 2, y + 10, Theme.TEXT);
		Theme.textCentered(g, font, "Score " + sim.score(), x + w / 2, y + 22, Theme.TEXT_FAINT);
		int bw = w - 24;
		button(g, "resume", "Resume", x + 12, y + 34, bw, 16, UiScreen.Style.PRIMARY, true, this::resume);
		button(g, "quit", "Quit run", x + 12, y + 53, bw, 16, UiScreen.Style.DANGER, true, this::backToMenu);
	}

	private void drawGameOver(GuiGraphicsExtractor g) {
		dim(g);
		Leaderboards lb = MinigamesClient.state().leaderboards();
		Leaderboards.Status status = lb.status(GAME_ID);
		Leaderboards.Result result = lb.result(GAME_ID);
		boolean newBest = finalScore > 0 && (localNewBest || (result != null && result.newBest()));

		int w = Math.min(fw - 16, 200);
		int fixed = 10 + 12 + 24 + 12 + 12 + 6 + 18 + 10;
		int rowH = 10;
		Leaderboards.Board board = lb.board(GAME_ID);
		boolean showRows = status == Leaderboards.Status.READY && board != null && !board.entries().isEmpty() && !lb.waitingForResult(GAME_ID);
		int rows = showRows ? Math.max(0, Math.min(5, (fh - 12 - fixed - 6) / rowH)) : 0;
		int h = fixed + (rows > 0 ? rows * rowH + 6 + (board.youRank() > rows ? rowH + 3 : 0) : 0);
		int x = fx + (fw - w) / 2, y = fy + Math.max(4, (fh - h) / 2);
		Theme.shadow(g, x, y, w, h, 10, 0.8f);
		Theme.card(g, x, y, w, h, 10, Theme.PANEL, newBest ? Theme.lerp(Theme.PANEL_EDGE, GOLD, 0.55f) : Theme.PANEL_EDGE);

		int cy = y + 10;
		Theme.textCentered(g, font, sim.filled() ? "BOARD FILLED!" : "RUN OVER", x + w / 2, cy, Theme.TEXT_FAINT);
		cy += 12;
		String sc = String.valueOf(finalScore);
		float big = 2.4f;
		Theme.textScaled(g, font, sc, x + w / 2f - font.width(sc) * big / 2f, cy, big, Theme.TEXT);
		cy += 24;

		String best = "Best " + Math.max(bestShown(), finalScore);
		if (newBest) {
			String badge = "New best!";
			int bw = font.width(badge) + 12;
			int total = font.width(best) + 6 + bw;
			int bx = x + (w - total) / 2;
			Theme.text(g, font, best, bx, cy + 2, Theme.TEXT_DIM);
			float pulse = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 200.0);
			int bbx = bx + font.width(best) + 6;
			Theme.card(g, bbx, cy - 1, bw, 13, 6, Theme.lerp(0xFF3A2E12, 0xFF54421A, pulse), GOLD);
			Theme.text(g, font, badge, bbx + 6, cy + 2, GOLD);
		} else {
			Theme.textCentered(g, font, best, x + w / 2, cy + 2, Theme.TEXT_DIM);
		}
		cy += 14;

		String place;
		int placeColor = Theme.TEXT_FAINT;
		if (!submitted || status == Leaderboards.Status.OFFLINE) place = "Offline  ·  saved on this computer";
		else if (lb.waitingForResult(GAME_ID)) place = "Saving score" + ".".repeat((int) ((MinigamesClient.now() / 350) % 4));
		else if (result == null || status == Leaderboards.Status.NEEDS_RELAY) place = "Leaderboard needs the updated relay";
		else if (board != null && board.youRank() > 0) {
			place = "#" + board.youRank() + " of " + board.total() + " on the leaderboard";
			placeColor = board.youRank() <= 3 ? GOLD : Theme.TEXT_DIM;
		} else place = "Saved";
		Theme.textCentered(g, font, Theme.fit(font, place, w - 16), x + w / 2, cy, placeColor);
		cy += 12;

		if (rows > 0) {
			cy += 2;
			cy += LeaderboardPanel.rows(g, font, board, x + 14, cy, w - 28, rows, rowH, false, String::valueOf, ACCENT) + 4;
		}

		cy += 4;
		int bw = (w - 30) / 2;
		button(g, "again", "Play again", x + 10, cy, bw, 18, UiScreen.Style.PRIMARY, true, this::playAgain);
		button(g, "back", "Back", x + w - 10 - bw, cy, bw, 18, UiScreen.Style.SECONDARY, true, this::backToMenu);
	}

	// ----- a small snake for the menu tile -----

	/** A little coiled snake centred at (cx, cy) in GUI units, about {@code size} wide. */
	public static void drawIcon(GuiGraphicsExtractor g, int cx, int cy, int size) {
		int seg = Math.max(2, size / 4);
		int r = Math.max(1, seg / 2);
		int x0 = cx - seg * 3 / 2, y0 = cy - seg / 2;
		Theme.beginBatch();
		// an S: across the bottom, up, and back across the top
		Theme.roundRect(g, x0 - r, y0 + seg - r, seg * 2 + r * 2, r * 2, r, TAIL);
		Theme.roundRect(g, x0 + seg * 2 - r, y0 - r, r * 2, seg + r * 2, r, Theme.lerp(TAIL, HEAD, 0.5f));
		Theme.roundRect(g, x0 + seg * 2 - r, y0 - r, seg + r * 2, r * 2, r, HEAD);
		Theme.dot(g, x0 + seg * 3, y0, Math.max(1, r), HEAD);
		Theme.dot(g, x0 - seg / 2 - 1, y0 - 1, Math.max(1, r - 1), FOOD);
		Theme.endBatch(g);
	}

	// ----- game flow -----

	private static SnakeSim.Dir dirOf(int key) {
		if (key == InputConstants.KEY_UP || key == InputConstants.KEY_W) return SnakeSim.Dir.UP;
		if (key == InputConstants.KEY_DOWN || key == InputConstants.KEY_S) return SnakeSim.Dir.DOWN;
		if (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_A) return SnakeSim.Dir.LEFT;
		if (key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_D) return SnakeSim.Dir.RIGHT;
		return null;
	}

	private void onRunOver() {
		deadAt = MinigamesClient.now();
		finalScore = sim.score();
		MinigamesConfig c = cfg();
		localNewBest = finalScore > c.snakeBest;
		if (localNewBest) c.snakeBest = finalScore;
		c.snakeRuns++;
		c.save();
		submitted = MinigamesClient.state().leaderboards().submit(GAME_ID, finalScore);
		sound(SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 0.5f);
	}

	private void playAgain() {
		sim = new SnakeSim(System.nanoTime());
		deadAt = -1;
		scoredAt = -1;
		eatenAt = -1;
		finalScore = 0;
		localNewBest = false;
		submitted = false;
		paused = false;
		lastNanos = System.nanoTime();
	}

	private void resume() {
		paused = false;
		lastNanos = System.nanoTime();
	}

	/** Leaves for the menu. A run in progress is dropped without sending a score. */
	private void backToMenu() {
		minecraft.gui.setScreen(new MenuScreen());
	}

	private static void sound(net.minecraft.sounds.SoundEvent event, float pitch, float volume) {
		net.minecraft.client.Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
	}

	// ----- input -----

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		if (key == InputConstants.KEY_ESCAPE) {
			if (paused) {
				resume();
				return true;
			}
			if (sim.phase() == SnakeSim.Phase.RUNNING) {
				paused = true;
				return true;
			}
			return super.keyPressed(event); // closes the screen
		}
		SnakeSim.Dir d = dirOf(key);
		if (d != null) {
			if (paused) return true;
			if (sim.phase() == SnakeSim.Phase.DEAD) {
				return true; // steering keys never restart by accident; Space, Enter or the button does
			}
			if (sim.phase() == SnakeSim.Phase.READY) lastNanos = System.nanoTime();
			sim.turn(d);
			return true;
		}
		if ((key == InputConstants.KEY_SPACE || key == InputConstants.KEY_RETURN) && !paused && sim.phase() == SnakeSim.Phase.DEAD
				&& MinigamesClient.now() - deadAt >= CARD_DELAY_MS) {
			playAgain();
			return true;
		}
		return super.keyPressed(event);
	}
}
