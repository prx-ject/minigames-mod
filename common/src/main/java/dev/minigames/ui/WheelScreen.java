package dev.minigames.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;

import dev.minigames.ChipWallet;
import dev.minigames.MinigamesClient;
import dev.minigames.Sounds;
import dev.minigames.Wheel;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.mc.Tex;
import net.minecraft.sounds.SoundEvents;

/**
 * The Prize Wheel: a free spin once a day and paid spins. The relay picks the wedge (see {@link Wheel});
 * the wheel is one texture, built once and turned with the pose, so it costs a single GUI element. The
 * prize labels are drawn on top, turned with it. Space spins (free if it's ready).
 */
public final class WheelScreen extends UiScreen {
	public static final int ACCENT = 0xFFFF6FB5;
	private static final int TEX = 256;
	private static final int RIM = 0xFFE9B949, RIM_DARK = 0xFF9C7420, HUB = 0xFF2A2440;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static Tex wheelTex;
	private static int[] texWedges;

	private int heardSeq = -1;
	private int lastTick = -1;

	public WheelScreen() {
		super("Prize Wheel");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, "Space", "free", "paid");
		wheel().requestInfo();
		Wheel.Spin s = wheel().current();
		if (s != null) heardSeq = s.seq();
	}

	private static Wheel wheel() {
		return MinigamesClient.state().wheel();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	@Override
	protected void drawContents(Gfx g) {
		int[] f = casinoFrame(g, "Prize Wheel", "Casino  ·  one free spin a day", 460, 270);
		int px = f[0], py = f[1], pw = f[2], ph = f[3];
		if (!preview && casinoOffline(g, "The Prize Wheel", px, py, pw, ph)) return;
		int side = Math.max(140, Math.min(160, Math.round(pw * 0.36f)));
		drawWheel(g, px + 14, py + 40, pw - 28 - side - 14, ph - 40 - 8);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	/** A wedge's colour: brighter and warmer for bigger prizes. */
	static int wedgeColor(int prize, int i) {
		if (prize == Wheel.POT) return 0xFF8E3BD9;
		if (prize >= 2500) return 0xFFFFC83D;
		if (prize >= 1000) return 0xFFE5484D;
		if (prize >= 500) return 0xFFFF8A3D;
		if (prize >= 250) return 0xFF9B5CF6;
		if (prize >= 150) return 0xFF2BB673;
		if (prize >= 100) return 0xFF3C8DDE;
		return i % 2 == 0 ? 0xFF2E3A59 : 0xFF3A4A70;
	}

	private void drawWheel(Gfx g, int x, int y, int w, int h) {
		Wheel wh = wheel();
		long now = MinigamesClient.now();
		int[] wedges = wh.wedges();
		int n = wedges.length;
		int r = Math.max(30, Math.min(w, h - 20) / 2 - 4);
		float cx = x + w / 2f, cy = y + 10 + r;
		double turns = wh.angle(now);
		float rad = (float) ((turns - Math.floor(turns)) * Math.PI * 2);

		// ticks as wedge edges pass the pointer
		int tick = (int) Math.floor(turns * n);
		if (wh.spinning() && tick != lastTick && lastTick >= 0) Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 1.9f, 0.12f);
		lastTick = tick;
		Wheel.Spin s = wh.current();
		if (s != null && s.landed(now) && heardSeq != s.seq()) {
			heardSeq = s.seq();
			if (s.prize() >= 1000 || s.grand()) Sounds.sting(1);
			else Sounds.game(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.1f, 0.5f);
		}

		Tex tex = texture(wedges);
		g.pose().pushMatrix();
		g.pose().translate(cx, cy);
		g.pose().rotate(rad);
		if (tex != null) g.blit(tex, -r, -r, r, r, 0f, 1f, 0f, 1f);
		g.nextStratum();
		// the prize on each wedge, reading outwards
		float labelScale = r >= 70 ? 0.8f : 0.65f;
		for (int i = 0; i < n; i++) {
			g.pose().pushMatrix();
			g.pose().rotate((float) ((i + 0.5) / n * Math.PI * 2));
			String label = prizeLabel(wedges[i]);
			g.pose().translate(0, -r * 0.62f);
			g.pose().rotate((float) (-Math.PI / 2));
			g.pose().scale(labelScale, labelScale);
			int col = wedges[i] >= 2500 ? 0xFF3A2A00 : wedges[i] == Wheel.POT ? 0xFFFFD770 : 0xFFFFFFFF;
			g.text(font, label, -font.width(label) / 2, -4, col, wedges[i] < 2500);
			g.pose().popMatrix();
		}
		g.pose().popMatrix();

		// the pointer at the top
		Theme.beginBatch();
		int tx = Math.round(cx), ty = Math.round(cy - r) - 6;
		for (int i = 0; i < 10; i++) g.fill(tx - (9 - i) / 2 - 1, ty + i, tx + (9 - i) / 2 + 2, ty + i + 1, i < 2 ? RIM_DARK : 0xFFF5F2EA);
		Theme.endBatch(g);

		String line;
		int color = Theme.TEXT_DIM;
		if (s == null) {
			line = wh.waiting() ? "Spinning..." : "Spin the wheel!";
		} else if (!s.landed(now)) {
			line = "Spinning...";
		} else if (s.grand()) {
			line = "JACKPOT! You won the lottery pot: " + s.prize() + " chips!";
			color = 0xFFFFD770;
		} else {
			line = "You won " + s.prize() + " chips!" + (s.free() ? "" : "  (" + (s.prize() - wh.cost() >= 0 ? "+" : "") + (s.prize() - wh.cost()) + ")");
			color = s.prize() >= 500 ? 0xFFFFD770 : Theme.TEXT;
		}
		Theme.textCentered(g, font, Theme.fit(font, line, w - 4), Math.round(cx), Math.round(cy + r + 6), color);
	}

	static String prizeLabel(int prize) {
		if (prize == Wheel.POT) return "POT";
		return prize >= 1000 && prize % 1000 == 0 ? prize / 1000 + "K" : prize >= 1000 ? String.format("%.1fK", prize / 1000f) : String.valueOf(prize);
	}

	/** The wheel's face (wedges, edges, rim and hub) as one texture, rebuilt only if the wedges change. */
	private static Tex texture(int[] wedges) {
		try {
			if (wheelTex == null) {
				wheelTex = Tex.of("minigames prize wheel", new NativeImage(TEX, TEX, true));
				texWedges = null;
			}
			if (texWedges != wedges) {
				int n = wedges.length;
				float c = TEX / 2f, R = TEX / 2f - 1;
				for (int py = 0; py < TEX; py++) {
					for (int px = 0; px < TEX; px++) {
						float dx = px + 0.5f - c, dy = py + 0.5f - c;
						float d = (float) Math.sqrt(dx * dx + dy * dy);
						int col;
						if (d > R) {
							col = 0;
						} else if (d > R - 9) {
							// the rim, with little lights
							double a = Math.atan2(dx, -dy) / (Math.PI * 2);
							a -= Math.floor(a);
							double bulb = a * n * 2 - Math.floor(a * n * 2);
							boolean light = Math.abs(bulb - 0.5) < 0.14 && Math.abs(d - (R - 4.5f)) < 2.6f;
							col = light ? 0xFFFFF3C4 : d > R - 1.5f || d < R - 7.5f ? RIM_DARK : RIM;
						} else if (d < 15) {
							col = d < 12 ? HUB : RIM;
						} else {
							double a = Math.atan2(dx, -dy) / (Math.PI * 2);
							a -= Math.floor(a);
							int i = Math.min(n - 1, (int) (a * n));
							double edge = (a * n - i) * (Math.PI * 2 * d / n);
							double edge2 = (1 - (a * n - i)) * (Math.PI * 2 * d / n);
							int base = wedgeColor(wedges[i], i);
							col = edge < 1.2 || edge2 < 1.2 ? 0xFF1A1626 : Theme.lerp(base, 0xFF000000, (float) (0.18 * (d / R)));
						}
						wheelTex.setPixel(px, py, col);
					}
				}
				wheelTex.upload();
				texWedges = wedges;
			}
			return wheelTex;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Wheel wh = wheel();
		int chips = preview ? 1000 : wallet().chips();
		y += chipsHeader(g, x, y, Math.max(0, chips - wh.spinningPrize()));
		long freeIn = preview ? 0 : wh.freeIn();
		boolean can = preview || wh.canSpin();

		Theme.text(g, font, "DAILY SPIN", x, y, Theme.TEXT_FAINT);
		y += 11;
		String freeLabel = freeIn < 0 ? "Checking..." : freeIn == 0 ? "Free spin!" : "Free in " + duration(freeIn);
		button(g, "free", freeLabel, x, y, w, 22, UiScreen.Style.SUCCESS, can && freeIn == 0, () -> wh.spin(true));
		y += 30;

		Theme.text(g, font, "PAID SPIN", x, y, Theme.TEXT_FAINT);
		y += 11;
		button(g, "paid", "Spin  ·  " + wh.cost() + " chips", x, y, w, 20, UiScreen.Style.PRIMARY, can && chips >= wh.cost(), () -> wh.spin(false));
		y += 28;

		// the lottery pot: the purple wedge wins all of it
		Theme.text(g, font, "LOTTERY POT", x, y, Theme.TEXT_FAINT);
		y += 11;
		g.fill(x, y + 1, x + 6, y + 7, wedgeColor(Wheel.POT, 0));
		String pot = wh.pot() >= 0 ? String.format("%,d", wh.pot()) : "...";
		Theme.text(g, font, pot, x + 9, y, 0xFFFFD770);
		String odds = "1 in " + String.format("%,d", wh.odds());
		if (x + 9 + font.width(pot) + 8 + font.width(odds) <= x + w) Theme.text(g, font, odds, x + w - font.width(odds), y, Theme.TEXT_FAINT);
		y += 16;

		// what's on the wheel, biggest first
		Theme.text(g, font, "PRIZES", x, y, Theme.TEXT_FAINT);
		y += 11;
		int[] wedges = wh.wedges();
		java.util.TreeMap<Integer, Integer> counts = new java.util.TreeMap<>(java.util.Collections.reverseOrder());
		for (int p : wedges) if (p != Wheel.POT) counts.merge(p, 1, Integer::sum);
		int colW = w / 2, i = 0, rows = (counts.size() + 1) / 2;
		for (var e : counts.entrySet()) {
			int cx = x + (i / rows) * colW, cy = y + (i % rows) * 10;
			if (cy + 9 > bottom - 12) break;
			g.fill(cx, cy + 1, cx + 6, cy + 7, wedgeColor(e.getKey(), 0));
			Theme.text(g, font, e.getKey() + (e.getValue() > 1 ? "  x" + e.getValue() : ""), cx + 9, cy, Theme.TEXT_DIM);
			i++;
		}

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private static String duration(long ms) {
		long m = (ms + 59_999) / 60_000;
		return m >= 60 ? m / 60 + "h " + m % 60 + "m" : m + "m";
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		if (event.key() == InputConstants.KEY_SPACE) {
			Wheel wh = wheel();
			if (wh.freeIn() == 0) wh.spin(true);
			else if (wallet().chips() >= wh.cost()) wh.spin(false);
			return true;
		}
		return super.keyPressed(event);
	}

	/** The menu tile's icon: a little wheel with a pointer. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int r = Math.max(4, size / 2);
		int[] cols = {0xFFE5484D, 0xFF3C8DDE, 0xFFFFC83D, 0xFF2BB673};
		Theme.beginBatch();
		Theme.dot(g, cx, cy + 1, r, RIM);
		int q = Math.max(1, (r - 1) * 7 / 10);
		g.fill(cx - q, cy + 1 - q, cx, cy + 1, cols[0]);
		g.fill(cx, cy + 1 - q, cx + q, cy + 1, cols[1]);
		g.fill(cx - q, cy + 1, cx, cy + 1 + q, cols[2]);
		g.fill(cx, cy + 1, cx + q, cy + 1 + q, cols[3]);
		Theme.dot(g, cx, cy + 1, Math.max(1, r / 4), HUB);
		g.fill(cx - 1, cy - r - 1, cx + 2, cy - r + 2, 0xFFF5F2EA);
		Theme.endBatch(g);
	}
}
