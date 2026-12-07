package dev.minigames.ui;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.Leaderboards;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.game.UpdraftSim;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/**
 * Updraft: a solo arcade game. A paper glider rides an updraft through glowing crystal gates; Space,
 * W, Up or a click lifts it. Physics is in {@link UpdraftSim}; this screen draws it, handles input and
 * keeps the local best and the relay's high score table.
 */
public final class UpdraftScreen extends UiScreen {
	public static final String GAME_ID = "updraft";
	public static final int ACCENT = 0xFFC792EA;
	private static final int ACCENT_BRIGHT = 0xFFE9D2FF;
	private static final int FIELD_TOP = 0xFF0E1016, FIELD_EDGE = 0xFF262A36;
	private static final int CRYSTAL_FILL = 0xFF231C33, CRYSTAL_EDGE = 0xFF8D6BC0, CRYSTAL_FACET = 0xFF3A2D55;
	private static final int PAPER = 0xFFF6F3FF, FOLD = 0xFFC4BBE6, GLOW = 0xFFFFD58A;
	private static final int GOLD = 0xFFFFD166;
	/** The game-over card waits this long so the crash can be seen, and so a held key doesn't skip it. */
	private static final long CARD_DELAY_MS = 450;

	private UpdraftSim sim = new UpdraftSim(System.nanoTime());
	private boolean paused;
	private long lastNanos = System.nanoTime();
	private final Set<Integer> held = new HashSet<>();

	// run end
	private long deadAt = -1;
	private int finalScore;
	private boolean localNewBest;
	private boolean submitted;

	// effects
	private long scoredAt = -1;
	private static final int TRAIL = 14;
	private final double[] trailDist = new double[TRAIL], trailY = new double[TRAIL];
	private int trailLen;
	private long trailAt;
	private static final float[][] STARS = makeStars();

	// layout, computed each frame
	private int px, py, pw, ph;
	private int fx, fy, fw, fh;

	public UpdraftScreen() {
		super("Updraft");
	}

	@Override
	protected void init() {
		MinigamesClient.state().leaderboards().request(GAME_ID);
	}

	/** Movement keys must not walk the player while W and Space fly the glider. */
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
		float k = Math.max(0.1f, Math.min(availW / (float) UpdraftSim.WIDTH, availH / (float) UpdraftSim.HEIGHT));
		fw = Math.round((float) UpdraftSim.WIDTH * k);
		fh = Math.round((float) UpdraftSim.HEIGHT * k);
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

		Theme.textScaled(g, font, "Updraft", px + 16, py + 14, 1.35f, Theme.TEXT);
		String sub = paused ? "Paused" : sim.phase() == UpdraftSim.Phase.RUNNING ? "Esc to pause" : "Solo  ·  beat your best";
		Theme.text(g, font, sub, px + 16 + Math.round(font.width("Updraft") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "leave", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true, this::backToMenu);
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		drawField(g);
		drawSide(g);

		if (paused) drawPause(g);
		else if (sim.phase() == UpdraftSim.Phase.READY) drawReady(g);
		else if (sim.phase() == UpdraftSim.Phase.DEAD && MinigamesClient.now() - deadAt >= CARD_DELAY_MS) drawGameOver(g);
	}

	private void tickSim() {
		long nowNs = System.nanoTime();
		double frame = (nowNs - lastNanos) / 1e9;
		lastNanos = nowNs;
		if (sim.phase() == UpdraftSim.Phase.RUNNING && minecraft != null && !minecraft.isWindowActive()) paused = true;
		if (paused) return;
		int before = sim.score();
		UpdraftSim.Phase was = sim.phase();
		sim.advance(frame);
		if (sim.score() > before) {
			scoredAt = MinigamesClient.now();
			sound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.1f + Math.min(0.6f, sim.score() * 0.01f), 0.35f);
		}
		if (was == UpdraftSim.Phase.RUNNING && sim.phase() == UpdraftSim.Phase.DEAD) onRunOver();
		// trail: remember where the glider was, in "distance" so it streams away behind it
		long now = MinigamesClient.now();
		if (sim.phase() != UpdraftSim.Phase.DEAD && now - trailAt > 30) {
			trailAt = now;
			System.arraycopy(trailDist, 0, trailDist, 1, TRAIL - 1);
			System.arraycopy(trailY, 0, trailY, 1, TRAIL - 1);
			trailDist[0] = sim.drawDistance(1);
			trailY[0] = sim.y();
			trailLen = Math.min(TRAIL, trailLen + 1);
		}
	}

	private void drawField(GuiGraphicsExtractor g) {
		long now = MinigamesClient.now();
		double a = paused ? 0 : sim.alpha();
		// a short shake when the glider crashes
		int shake = 0;
		if (deadAt >= 0 && now - deadAt < 260) shake = (int) Math.round(Math.sin(now / 18.0) * 2 * (1 - (now - deadAt) / 260.0));

		Theme.card(g, fx - 1, fy - 1, fw + 2, fh + 2, 6, FIELD_TOP, FIELD_EDGE);
		g.enableScissor(fx, fy, fx + fw, fy + fh);
		float s = (float) minecraft.getWindow().getGuiScale();
		double u = fw / UpdraftSim.WIDTH * s; // field units to real pixels
		g.pose().pushMatrix();
		g.pose().translate(fx + shake, fy);
		g.pose().scale(1 / s, 1 / s);
		int W = (int) Math.round(UpdraftSim.WIDTH * u), H = (int) Math.round(UpdraftSim.HEIGHT * u);
		double dist = sim.drawDistance(a);

		Theme.beginBatch();
		// soft bands of light near the floor, and stars drifting at different depths
		Theme.roundRect(g, 0, H - (int) (40 * u), W, (int) (40 * u), 0, Theme.alpha(ACCENT, 0.04f));
		Theme.roundRect(g, 0, H - (int) (16 * u), W, (int) (16 * u), 0, Theme.alpha(ACCENT, 0.05f));
		for (float[] st : STARS) {
			double sx = st[0] - dist * st[3];
			sx = ((sx % UpdraftSim.WIDTH) + UpdraftSim.WIDTH) % UpdraftSim.WIDTH;
			int size = Math.max(1, Math.round(st[2] * (float) u * 0.7f));
			Theme.roundRect(g, (int) Math.round(sx * u), (int) Math.round(st[1] * u), size, size, 0, Theme.alpha(0xFFDCD6FF, st[4]));
		}
		// floor and ceiling glow lines
		int line = Math.max(1, Math.round((float) u * 0.8f));
		Theme.roundRect(g, 0, 0, W, line, 0, Theme.alpha(ACCENT, 0.35f));
		Theme.roundRect(g, 0, H - line, W, line, 0, Theme.alpha(ACCENT, 0.35f));

		// gates
		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 260.0);
		for (UpdraftSim.Gate gate : sim.gates()) drawGate(g, gate, a, u, W, H, pulse);

		// glider glow and trail
		double gy = sim.drawY(a);
		int cx = (int) Math.round(UpdraftSim.GLIDER_X * u), cy = (int) Math.round(gy * u);
		for (int i = trailLen - 1; i >= 1; i--) {
			double tx = UpdraftSim.GLIDER_X - 4 - (dist - trailDist[i]);
			if (tx < -10) continue;
			float f = 1 - i / (float) TRAIL;
			int r = Math.max(1, Math.round((float) u * (0.6f + 1.6f * f)));
			Theme.dot(g, (int) Math.round(tx * u), (int) Math.round(trailY[i] * u), r, Theme.alpha(GLOW, 0.32f * f));
		}
		boolean dead = sim.phase() == UpdraftSim.Phase.DEAD;
		Theme.dot(g, cx, cy, (int) Math.round(11 * u), Theme.alpha(dead ? Theme.RED : GLOW, 0.10f));
		Theme.dot(g, cx, cy, (int) Math.round(6.5 * u), Theme.alpha(dead ? Theme.RED : GLOW, 0.16f));
		Theme.endBatch(g);

		gliderPx(g, cx, cy, (float) (15 * u), (float) sim.tilt(), dead ? 0.75f : 1f);

		// white flash on a crash
		if (deadAt >= 0 && now - deadAt < 220) {
			float fl = 1 - (now - deadAt) / 220f;
			Theme.roundRect(g, 0, 0, W, H, 0, Theme.alpha(0xFFFFFFFF, 0.25f * fl));
		}
		g.pose().popMatrix();
		g.disableScissor();

		// score, big and centred at the top of the field
		if (sim.phase() != UpdraftSim.Phase.READY) {
			String sc = String.valueOf(sim.phase() == UpdraftSim.Phase.DEAD ? finalScore : sim.score());
			float pop = scoredAt < 0 ? 0 : 1 - Theme.clamp((now - scoredAt) / 250f);
			float big = 2.2f + 0.35f * pop;
			int w = Math.round(font.width(sc) * big);
			Theme.textScaled(g, font, sc, fx + fw / 2f - w / 2f + 1, fy + 9, big, 0x80000000);
			Theme.textScaled(g, font, sc, fx + fw / 2f - w / 2f, fy + 8, big, Theme.lerp(Theme.TEXT, ACCENT_BRIGHT, pop));
		}
	}

	private void drawGate(GuiGraphicsExtractor g, UpdraftSim.Gate gate, double a, double u, int W, int H, float pulse) {
		int gx = (int) Math.round(UpdraftSim.drawX(gate, a) * u);
		int gw = (int) Math.round(UpdraftSim.PILLAR_W * u);
		if (gx > W + 20 || gx + gw < -20) return;
		int top = (int) Math.round(gate.gapTop * u), bot = (int) Math.round(gate.gapBottom * u);
		int r = Math.max(2, (int) Math.round(5 * u));
		int halo = Math.max(2, (int) Math.round(3 * u));
		int glow = gate.passed ? Theme.lerp(ACCENT, Theme.GREEN, 0.6f) : ACCENT;

		// outer glow
		Theme.roundRect(g, gx - halo, -r * 2, gw + halo * 2, top + r * 2 + halo, r + halo, Theme.alpha(glow, 0.10f + 0.05f * pulse));
		Theme.roundRect(g, gx - halo, bot - halo, gw + halo * 2, H - bot + r * 2 + halo, r + halo, Theme.alpha(glow, 0.10f + 0.05f * pulse));
		// crystal bodies
		Theme.card(g, gx, -r * 2, gw, top + r * 2, r, CRYSTAL_FILL, CRYSTAL_EDGE);
		Theme.card(g, gx, bot, gw, H - bot + r * 2, r, CRYSTAL_FILL, CRYSTAL_EDGE);
		// a lighter facet down each pillar
		int facetW = Math.max(1, gw / 5);
		int fxo = gx + gw / 4;
		if (top - r * 2 > 0) Theme.roundRect(g, fxo, 0, facetW, top - r * 2, facetW / 2, CRYSTAL_FACET);
		if (H - bot - r * 2 > 0) Theme.roundRect(g, fxo, bot + r * 2, facetW, H - bot - r * 2, facetW / 2, CRYSTAL_FACET);
		// bright caps at the edges of the gap, and a faint beam of light across it
		int capH = Math.max(2, (int) Math.round(3 * u));
		int capOut = Math.max(1, (int) Math.round(2 * u));
		int cap = gate.passed ? Theme.lerp(ACCENT_BRIGHT, Theme.GREEN, 0.5f) : ACCENT_BRIGHT;
		Theme.roundRect(g, gx - capOut, top - capH, gw + capOut * 2, capH, capH / 2, cap);
		Theme.roundRect(g, gx - capOut, bot, gw + capOut * 2, capH, capH / 2, cap);
		int beamW = Math.max(1, (int) Math.round(2 * u));
		Theme.roundRect(g, gx + gw / 2 - beamW / 2, top, beamW, bot - top, 0, Theme.alpha(glow, gate.passed ? 0.06f : 0.10f + 0.10f * pulse));
	}

	private void drawSide(GuiGraphicsExtractor g) {
		int sw = sideWidth();
		int x = px + pw - 14 - sw, y = py + 44;
		int bottom = py + ph - 12;
		g.fill(x - 8, py + 44, x - 7, bottom, Theme.PANEL_EDGE);
		Theme.text(g, font, "LEADERBOARD", x, y, Theme.TEXT_FAINT);
		y += 13;

		// your best, pinned to the bottom of the column
		int bestH = 34;
		int by = bottom - bestH;
		int rowH = 11;
		int top = Math.max(1, Math.min(10, (by - 8 - y - rowH - 3) / rowH));
		LeaderboardPanel.draw(g, font, GAME_ID, x, y, sw, top, rowH, false, bestShown());

		Theme.card(g, x - 2, by, sw + 4, bestH, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.text(g, font, "YOUR BEST", x + 6, by + 6, Theme.TEXT_FAINT);
		String best = String.valueOf(bestShown());
		Theme.textScaled(g, font, best, x + 6, by + 17, 1.3f, GOLD);
		Leaderboards lb = MinigamesClient.state().leaderboards();
		Leaderboards.Board b = lb.board(GAME_ID);
		String rank = b != null && b.youRank() > 0 && lb.status(GAME_ID) == Leaderboards.Status.READY
				? "#" + b.youRank() + " of " + b.total()
				: cfg().updraftRuns + (cfg().updraftRuns == 1 ? " run" : " runs");
		int room = sw - 22 - Math.round(font.width(best) * 1.3f);
		rank = Theme.fit(font, rank, room);
		Theme.text(g, font, rank, x + sw - 4 - font.width(rank), by + 19, Theme.TEXT_DIM);
	}

	/** The best to show: this computer's, or the relay's if that's higher (played elsewhere). */
	private int bestShown() {
		int best = cfg().updraftBest;
		Leaderboards.Board b = MinigamesClient.state().leaderboards().board(GAME_ID);
		if (b != null && b.youRank() > 0) best = Math.max(best, b.youScore());
		return best;
	}

	private void dim(GuiGraphicsExtractor g) {
		Theme.roundRect(g, fx, fy, fw, fh, 5, 0x9A07080C);
	}

	private void drawReady(GuiGraphicsExtractor g) {
		float pulse = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 300.0);
		String msg = "Press Space or click to fly";
		int w = font.width(msg) + 24, h = 20;
		int x = fx + (fw - w) / 2, y = fy + fh - 44;
		Theme.card(g, x, y, w, h, h / 2, Theme.PANEL, Theme.lerp(Theme.PANEL_EDGE, ACCENT, 0.35f + 0.5f * pulse));
		Theme.textCentered(g, font, msg, fx + fw / 2, y + 6, Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, pulse));
		String best = bestShown() > 0 ? "Best " + bestShown() : "Fly through the gaps in the light gates";
		Theme.textCentered(g, font, best, fx + fw / 2, y + h + 5, Theme.TEXT_FAINT);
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
		Theme.textCentered(g, font, "RUN OVER", x + w / 2, cy, Theme.TEXT_FAINT);
		cy += 12;
		String sc = String.valueOf(finalScore);
		float big = 2.4f;
		Theme.textScaled(g, font, sc, x + w / 2f - font.width(sc) * big / 2f, cy, big, Theme.TEXT);
		cy += 24;

		// best, with a "New best!" badge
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

		// where it puts you on the leaderboard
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
			cy += LeaderboardPanel.rows(g, font, board, x + 14, cy, w - 28, rows, rowH, false) + 4;
		}

		cy += 4;
		int bw = (w - 30) / 2;
		button(g, "again", "Play again", x + 10, cy, bw, 18, UiScreen.Style.PRIMARY, true, this::playAgain);
		button(g, "back", "Back", x + w - 10 - bw, cy, bw, 18, UiScreen.Style.SECONDARY, true, this::backToMenu);
	}

	// ----- the paper glider -----

	/** The glider for menus: centred at (cx, cy) in GUI units, {@code length} long, tilted by angle radians. */
	public static void drawGlider(GuiGraphicsExtractor g, float cx, float cy, float length, float angle) {
		float s = (float) net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale();
		g.pose().pushMatrix();
		g.pose().scale(1 / s, 1 / s);
		gliderPx(g, cx * s, cy * s, length * s, angle, 1f);
		g.pose().popMatrix();
	}

	private static final Shapes GLIDER = new Shapes();

	/** Draws the glider in real pixels (the pose must already be scaled to pixels). */
	private static void gliderPx(GuiGraphicsExtractor g, float cx, float cy, float L, float angle, float bright) {
		float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
		float[] nose = rot(0.55f * L, 0, cos, sin), wing = rot(-0.45f * L, -0.36f * L, cos, sin);
		float[] notch = rot(-0.24f * L, 0.02f * L, cos, sin), keel = rot(-0.40f * L, 0.20f * L, cos, sin);
		int paper = Theme.lerp(0xFF000000, PAPER, bright), fold = Theme.lerp(0xFF000000, FOLD, bright);
		triangle(GLIDER, cx + keel[0], cy + keel[1], cx + nose[0], cy + nose[1], cx + notch[0], cy + notch[1], fold);
		triangle(GLIDER, cx + wing[0], cy + wing[1], cx + nose[0], cy + nose[1], cx + notch[0], cy + notch[1], paper);
		GLIDER.flush(g);
	}

	private static float[] rot(float x, float y, float cos, float sin) {
		return new float[] {x * cos - y * sin, x * sin + y * cos};
	}

	/** Fills a triangle one pixel row at a time. */
	private static void triangle(Shapes s, float ax, float ay, float bx, float by, float cx, float cy, int color) {
		int y0 = (int) Math.floor(Math.min(ay, Math.min(by, cy)));
		int y1 = (int) Math.ceil(Math.max(ay, Math.max(by, cy)));
		for (int yy = y0; yy < y1; yy++) {
			float sy = yy + 0.5f;
			float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
			float[] xs = {edge(ax, ay, bx, by, sy), edge(bx, by, cx, cy, sy), edge(cx, cy, ax, ay, sy)};
			for (float x : xs) {
				if (Float.isNaN(x)) continue;
				lo = Math.min(lo, x);
				hi = Math.max(hi, x);
			}
			if (hi > lo) s.quad(Math.round(lo), yy, Math.max(Math.round(lo) + 1, Math.round(hi)), yy + 1, color);
		}
	}

	private static float edge(float x1, float y1, float x2, float y2, float sy) {
		if ((sy < y1) == (sy < y2)) return Float.NaN;
		return x1 + (sy - y1) * (x2 - x1) / (y2 - y1);
	}

	private static float[][] makeStars() {
		Random r = new Random(1234);
		float[][] out = new float[30][];
		for (int i = 0; i < out.length; i++) {
			// x, y, size, parallax, brightness
			out[i] = new float[] {r.nextFloat() * 300, r.nextFloat() * 190 + 4, 1 + r.nextFloat() * 1.5f, 0.05f + r.nextFloat() * 0.3f,
					0.15f + r.nextFloat() * 0.4f};
		}
		return out;
	}

	// ----- game flow -----

	private void press() {
		if (paused) return;
		switch (sim.phase()) {
			case READY, RUNNING -> {
				sim.lift();
				sound(SoundEvents.UI_BUTTON_CLICK.value(), 1.9f, 0.12f);
			}
			case DEAD -> {
				if (MinigamesClient.now() - deadAt >= CARD_DELAY_MS) playAgain();
			}
		}
	}

	private void onRunOver() {
		deadAt = MinigamesClient.now();
		finalScore = sim.score();
		MinigamesConfig c = cfg();
		localNewBest = finalScore > c.updraftBest;
		if (localNewBest) c.updraftBest = finalScore;
		c.updraftRuns++;
		c.save();
		submitted = MinigamesClient.state().leaderboards().submit(GAME_ID, finalScore);
		sound(SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 0.5f);
	}

	private void playAgain() {
		sim = new UpdraftSim(System.nanoTime());
		deadAt = -1;
		scoredAt = -1;
		finalScore = 0;
		localNewBest = false;
		submitted = false;
		trailLen = 0;
		paused = false;
	}

	private void resume() {
		paused = false;
		held.clear(); // a key let go while paused or tabbed out never sent its release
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

	private static boolean isFlyKey(int key) {
		return key == InputConstants.KEY_SPACE || key == InputConstants.KEY_W || key == InputConstants.KEY_UP;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		if (key == InputConstants.KEY_ESCAPE) {
			if (paused) {
				resume();
				return true;
			}
			if (sim.phase() == UpdraftSim.Phase.RUNNING) {
				paused = true;
				return true;
			}
			return super.keyPressed(event); // closes the screen
		}
		if (isFlyKey(key)) {
			// held keys repeat; only a fresh press lifts
			if (held.add(key)) press();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		held.remove(event.key());
		return super.keyReleased(event);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) return true;
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
		double mx = event.x(), my = event.y();
		if (mx >= fx && mx < fx + fw && my >= fy && my < fy + fh) {
			press();
			return true;
		}
		return false;
	}
}
