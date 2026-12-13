package dev.minigames.ui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import dev.minigames.mc.Gfx;
import dev.minigames.net.RelayConnection;
import dev.minigames.schem.LitematicaBridge;
import dev.minigames.schem.SchemShare;

/**
 * Shared Litematica schematics: on the left, your own placements with who to share one with; on the right,
 * what others have shared with you, each with Load (download it and place it where they have it) and a
 * dismiss button. See {@link SchemShare} and {@link LitematicaBridge}.
 */
public final class SchematicsScreen extends UiScreen {
	public static final int ACCENT = 0xFF4FD1C5;

	/** CI screenshot check only: draw as if Litematica had these placements. */
	public static boolean preview;
	public static final List<String[]> PREVIEW_PLACEMENTS = new ArrayList<>();

	private static String selected = "";
	private static boolean everyone = true;
	private static final Set<String> picked = new LinkedHashSet<>();
	/** First name shown in the SHARE WITH chips (they page when there are more than fit). */
	private static int chipStart;

	public SchematicsScreen() {
		super("Schematics");
	}

	private static SchemShare schem() {
		return MinigamesClient.state().schem();
	}

	@Override
	protected void drawContents(Gfx g) {
		int[] f = casinoFrame(g, "Schematics", "Share Litematica builds", 540, 300);
		int px = f[0], py = f[1], pw = f[2], ph = f[3];
		int top = py + 44, bottom = py + ph - 10;
		int leftW = Math.round(pw * 0.52f);
		int lx = px + 16, lw = leftW - 16 - 10;
		int divX = px + leftW;
		g.fill(divX, py + 41, divX + 1, py + ph - 1, Theme.PANEL_EDGE);
		int rx = divX + 10, rw = px + pw - 14 - rx;
		drawMine(g, lx, top, lw, bottom);
		drawShared(g, rx, top, rw, bottom);
	}

	// ----- your placements -----

	private void drawMine(Gfx g, int x, int y, int w, int bottom) {
		Theme.text(g, font, "YOUR PLACEMENTS", x, y, Theme.TEXT_FAINT);
		y += 12;
		boolean lite = preview || LitematicaBridge.available();
		if (!lite) {
			Theme.text(g, font, "Litematica isn't installed", x, y + 4, Theme.TEXT);
			Theme.text(g, font, Theme.fit(font, "Install Litematica to share your builds", w), x, y + 18, Theme.TEXT_DIM);
			Theme.text(g, font, Theme.fit(font, "and load the ones friends share.", w), x, y + 30, Theme.TEXT_DIM);
			return;
		}
		List<LitematicaBridge.Placement> list = preview ? previewPlacements() : LitematicaBridge.placements();
		int footer = 16 + 12 + 30 + 22 + 12; // who to share with, the button and the status line
		int rowH = 18, maxRows = Math.max(1, (bottom - footer - y) / (rowH + 2));
		if (list.isEmpty()) {
			Theme.text(g, font, Theme.fit(font, "No placements yet. Load a schematic in", w), x, y + 4, Theme.TEXT_DIM);
			Theme.text(g, font, Theme.fit(font, "Litematica, then come back here to share it.", w), x, y + 16, Theme.TEXT_DIM);
		}
		LitematicaBridge.Placement sel = null;
		for (LitematicaBridge.Placement p : list) if (key(p).equals(selected)) sel = p;
		if (sel == null && !list.isEmpty()) {
			sel = list.get(0);
			selected = key(sel);
		}
		int shown = Math.min(list.size(), maxRows);
		for (int i = 0; i < shown; i++) {
			LitematicaBridge.Placement p = list.get(i);
			boolean on = p == sel;
			int ry = y + i * (rowH + 2);
			float hv = hoverAnim("pl:" + i, isHovered(x, ry, w, rowH));
			Theme.card(g, x, ry, w, rowH, 4, on ? Theme.lerp(Theme.SURFACE, ACCENT, 0.22f) : Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
					on ? ACCENT : Theme.SURFACE_EDGE);
			String where = p.x() + ", " + p.y() + ", " + p.z();
			int ww = font.width(where);
			Theme.text(g, font, Theme.fit(font, p.name(), w - 16 - ww - 8), x + 6, ry + 5, Theme.TEXT);
			Theme.text(g, font, where, x + w - 6 - ww, ry + 5, Theme.TEXT_FAINT);
			String k = key(p);
			clickable(x, ry, w, rowH, () -> selected = k);
		}
		if (list.size() > shown) Theme.text(g, font, "+" + (list.size() - shown) + " more in Litematica", x, y + shown * (rowH + 2), Theme.TEXT_FAINT);

		// who to share with
		int fy = bottom - footer + 4;
		Theme.text(g, font, "SHARE WITH", x, fy, Theme.TEXT_FAINT);
		fy += 12;
		List<String> others = new ArrayList<>();
		String me = MinigamesState.myName();
		for (MinigamesState.Player pl : MinigamesClient.state().online()) {
			if (!pl.name().equalsIgnoreCase(me)) others.add(pl.name());
		}
		picked.retainAll(others);
		int cx = x, cy = fy, ch = 14;
		cx += chip(g, "everyone", "Everyone online", everyone, cx, cy, () -> everyone = true) + 4;
		// two rows of names; when they don't all fit, the last spot pages through the rest
		if (chipStart >= others.size()) chipStart = 0;
		int pageW = Math.max(font.width("+999 more"), font.width("Start over")) + 12;
		int row = 0, i = chipStart;
		for (; i < others.size(); i++) {
			String n = others.get(i);
			int cw = font.width(n) + 12;
			boolean last = i == others.size() - 1;
			// on the second row, keep room for the paging chip unless this name ends the list on the first page
			int room = x + w - (row == 1 && !(last && chipStart == 0) ? pageW + 4 : 0);
			if (cx + cw > room) {
				if (row == 1) break;
				row = 1;
				cx = x;
				cy += ch + 3;
				room = x + w - (!(last && chipStart == 0) ? pageW + 4 : 0);
				if (cx + cw > room) break;
			}
			boolean on = !everyone && picked.contains(n);
			cx += chip(g, "p:" + n, n, on, cx, cy, () -> {
				if (everyone) {
					everyone = false;
					picked.clear();
				}
				if (!picked.remove(n)) picked.add(n);
				if (picked.isEmpty()) everyone = true;
			}) + 4;
		}
		int left = others.size() - i;
		if (left > 0 || chipStart > 0) {
			if (row == 0 && cx + pageW > x + w) {
				cx = x;
				cy += ch + 3;
			}
			final int next = left > 0 ? i : 0;
			chip(g, "page", left > 0 ? "+" + left + " more" : "Start over", false, cx, cy, () -> chipStart = next);
		}
		if (!everyone && !picked.isEmpty()) {
			// picks on other pages still count: say how many are picked in all
			String np = picked.size() + " picked";
			Theme.text(g, font, np, x + w - font.width(np), fy - 12, Theme.TEXT_DIM);
		}
		fy += 30;

		SchemShare sh = schem();
		boolean onlineNow = preview || MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
		boolean can = sel != null && onlineNow && !sh.sending() && (everyone ? !others.isEmpty() || preview : !picked.isEmpty());
		String label = sh.sending() ? "Sharing..." : sel == null ? "Share" : "Share " + sel.name();
		LitematicaBridge.Placement chosen = sel;
		button(g, "share", Theme.fit(font, label, w - 12), x, fy, w, 18, UiScreen.Style.PRIMARY, can,
				() -> sh.share(chosen, everyone ? null : new ArrayList<>(picked)));
		fy += 22;
		String st = sh.status();
		if (st.isEmpty() && !onlineNow) st = "Connect to the relay to share";
		else if (st.isEmpty() && everyone && others.isEmpty()) st = "Nobody else is online right now";
		if (!st.isEmpty()) Theme.text(g, font, Theme.fit(font, st, w), x, fy, sh.statusBad() ? Theme.RED : Theme.TEXT_DIM);
	}

	private int chip(Gfx g, String key, String label, boolean on, int x, int y, Runnable action) {
		int w = font.width(label) + 12, h = 14;
		float hv = hoverAnim("chip:" + key, isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, h / 2, on ? Theme.lerp(Theme.SURFACE, ACCENT, 0.35f) : Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
				on ? ACCENT : Theme.SURFACE_EDGE);
		Theme.textCentered(g, font, label, x + w / 2, y + 3, on ? Theme.TEXT : Theme.TEXT_DIM);
		clickable(x, y, w, h, action);
		return w;
	}

	private static String key(LitematicaBridge.Placement p) {
		return p.hash().isEmpty() ? p.file() + "@" + p.x() + "," + p.y() + "," + p.z() : p.hash();
	}

	private static List<LitematicaBridge.Placement> previewPlacements() {
		List<LitematicaBridge.Placement> out = new ArrayList<>();
		int i = 0;
		for (String[] s : PREVIEW_PLACEMENTS) {
			out.add(new LitematicaBridge.Placement(null, s[0], java.nio.file.Path.of(s[0] + ".litematic"), "preview-" + i++,
					Integer.parseInt(s[1]), Integer.parseInt(s[2]), Integer.parseInt(s[3])));
		}
		return out;
	}

	// ----- shared with you -----

	private void drawShared(Gfx g, int x, int y, int w, int bottom) {
		Theme.text(g, font, "SHARED WITH YOU", x, y, Theme.TEXT_FAINT);
		y += 12;
		SchemShare sh = schem();
		List<SchemShare.Offer> offers = new ArrayList<>(sh.offers());
		if (offers.isEmpty()) {
			Theme.text(g, font, Theme.fit(font, "Nothing yet. When someone shares", w), x, y + 4, Theme.TEXT_DIM);
			Theme.text(g, font, Theme.fit(font, "a schematic with you, it shows up here.", w), x, y + 16, Theme.TEXT_DIM);
			return;
		}
		boolean lite = preview || LitematicaBridge.available();
		int cardH = 42, gap = 4;
		for (int i = 0; i < offers.size(); i++) {
			SchemShare.Offer o = offers.get(i);
			int cy = y + i * (cardH + gap);
			if (cy + cardH > bottom) {
				Theme.text(g, font, "+" + (offers.size() - i) + " more", x, cy, Theme.TEXT_FAINT);
				break;
			}
			Theme.card(g, x, cy, w, cardH, 4, Theme.SURFACE, Theme.SURFACE_EDGE);
			int bw = font.width("Load") + 16, xw = 16;
			int textW = w - 12 - bw - 4 - xw - 4;
			Theme.text(g, font, Theme.fit(font, o.name(), textW), x + 6, cy + 5, Theme.TEXT);
			Theme.text(g, font, Theme.fit(font, "from " + o.from() + "  ·  " + size(o.size()), textW), x + 6, cy + 17, Theme.TEXT_FAINT);
			String st = sh.offerStatus(o.id());
			String line3;
			int col;
			if (!st.isEmpty()) {
				line3 = st;
				col = st.startsWith("Downloading") ? Theme.TEXT_DIM : Theme.RED;
			} else {
				String away = preview ? "" : o.elsewhere();
				line3 = away.isEmpty() ? "at " + o.coords() : away;
				col = away.isEmpty() ? Theme.TEXT_FAINT : Theme.AMBER;
			}
			Theme.text(g, font, Theme.fit(font, line3, w - 12), x + 6, cy + 29, col);
			int by = cy + 5;
			button(g, "load:" + o.id(), "Load", x + w - 6 - xw - 4 - bw, by, bw, 16, UiScreen.Style.PRIMARY,
					lite && !st.startsWith("Downloading"), () -> sh.load(o));
			button(g, "x:" + o.id(), "x", x + w - 6 - xw, by, xw, 16, UiScreen.Style.GHOST, true, () -> sh.dismiss(o));
		}
	}

	private static String size(int bytes) {
		if (bytes >= 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1024f / 1024f);
		return Math.max(1, (bytes + 1023) / 1024) + " KB";
	}
}
