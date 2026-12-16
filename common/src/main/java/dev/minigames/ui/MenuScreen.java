package dev.minigames.ui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.Leaderboards;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.MinigamesState;
import dev.minigames.Sounds;
import dev.minigames.Stats;
import dev.minigames.Updater;
import dev.minigames.game.ChessPosition;
import dev.minigames.game.GameSession;
import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;
import dev.minigames.net.RelayConnection;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.components.EditBox;
import dev.minigames.mc.KeyEvent;
import net.minecraft.network.chat.Component;

/** The main menu: who's online, invites, running matches, and settings. */
public final class MenuScreen extends UiScreen {
	public static final String TITLE = "Gamblin Time";
	private static final int[] AVATAR_COLORS = {0xFF7C5CFF, 0xFF4FC3F7, 0xFFFF6B9A, 0xFF3DDC97, 0xFFFFB547, 0xFFB388FF, 0xFF64FFDA};

	private boolean settings;
	private MiniGame selectedGame = Games.all().get(0);
	private float playerScroll;
	private float playerScrollTarget;
	/** Which header tab is open: Watch, Scoreboard (Play when neither, Settings is its own flag). */
	private boolean scoreboard, watch;
	/** Difficulty picked for "Play vs AI": 0 Easy, 1 Medium, 2 Hard. */
	private static int aiLevel = 1;
	/** Friend wagers for invites: chips each, -1 = all in. */
	/** Invite bets: 0 off, -2 a typed amount (customWager), -1 all in. */
	private static final int[] WAGERS = {0, 50, 250, -2, -1};
	private static final String[] WAGER_LABELS = {"Off", "50", "250", "Any", "All"};
	private static int customWager;
	private static int wagerIdx;
	private float watchScroll, watchScrollTarget;
	/** 0 = pill on Play, 1 = pill on Scoreboard; slides toward the open tab. */
	private float tabAnim;
	private float boardScroll;
	private float boardScrollTarget;
	/** Scoreboard tab shows the relay's leaderboards instead of the per-opponent record. */
	private static boolean boardLeaderboard;
	private float boardAnim = boardLeaderboard ? 1 : 0;
	/** The Leaderboard view's dropdown and table. */
	private final LeaderboardView leaderboardView = new LeaderboardView(this);
	/** Name of the game tile under the mouse this frame, shown in place of the selected game's name. */
	private String hoverName;
	/** Players picked for a group invite (Wordweave), in the order they were added. */
	private final Set<String> picked = new LinkedHashSet<>();
	/** Small tooltip drawn at the mouse this frame, or null. */
	private String hoverHint;
	/** Battleship mode picked in the 1v1 | 2v2 toggle. */
	private boolean battleship2v2;
	private float modeAnim;
	/** The Chat tab (Settings is its own flag). */
	private boolean chatTab;
	private final ChatPanel chatPanel = new ChatPanel(this);
	/** The Settings tab's right column scrolls (it has the chat options under the game ones). */
	private float settingsScroll, settingsScrollTarget;
	private int settingsClipTop = Integer.MIN_VALUE, settingsClipBottom = Integer.MAX_VALUE;

	// panel layout, computed in init(); in the experimental layout ph stops above the music bar and fullPh is the whole panel
	private int px, py, pw, ph, fullPh;
	/** Height of the experimental layout's music bar along the bottom of the panel. */
	private static final int MUSIC_BAR = 22;
	/** Height of the experimental Play tab's Games | Watch | Scores row. */
	private static final int SUBNAV = 20;
	/** The Play tab's friends list, placed by the Play tab each frame. */
	private int sideX, sideY, sideW, sideH;
	/** The Casino tab. */
	private boolean casinoTab;
	/** Play tab category: 0 All, then {@link #FILTERS}. */
	private static int playFilter;
	private static final String[] FILTERS = {"All", "Board", "Cards", "Party", "Solo"};
	/** The casino games, in the Casino tab's order. */
	private static final MiniGame[] CASINO = {Games.BLACKJACK, Games.HOLDEM, Games.COINFLIP, Games.ROULETTE, Games.SLOTS, Games.MINES, Games.PLINKO, Games.SCRATCH, Games.HILO, Games.TRIO, Games.WHEEL};
	private static final int SETTINGS_TAB = 6;
	private static final int MUSIC_TAB = 5;
	/** The Music tab: the shared song, the request box and the queue. */
	private boolean musicTab;
	private EditBox musicBox;
	private String musicDraft = "";
	private float musicScroll, musicScrollTarget;
	/** Screenshot check only: draw the Play and Casino tabs as if the relay were online. */
	public static boolean previewOnline;

	public MenuScreen() {
		super(TITLE);
		settings = !MinigamesClient.config().isConfigured();
		tabAnim = settings ? Math.max(0, tabPos(SETTINGS_TAB)) : 0;
	}

	/** The menu opened on the Chat tab (the "Open Minigames chat" key). */
	public static MenuScreen chat() {
		MenuScreen s = new MenuScreen();
		if (!s.settings) {
			s.chatTab = true;
			s.tabAnim = tabPos(CHAT_TAB);
		}
		return s;
	}

	/** A small tooltip at the mouse this frame (for the chat panel). */
	void hint(String text) {
		hoverHint = text;
	}

	@Override
	protected void init() {
		float s = uiScale();
		pw = Math.min(520, (int) (width / s) - 24);
		ph = Math.min(310, (int) (height / s) - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		fullPh = ph;
		if (exp()) ph -= MUSIC_BAR;

		hexBox = new EditBox(font, 0, 0, 50, 12, Component.literal("Hex color"));
		hexBox.setMaxLength(7);
		hexBox.setBordered(false);
		hexBox.setTextColor(Theme.TEXT);
		hexBox.setResponder(this::hexTyped);
		hexBox.visible = hexBox.active = false;
		hsbLoadedFor = -1;
		addRenderableWidget(hexBox);
		for (EditBox box : chatPanel.init(px + 16, py + 48, pw - 32, ph - 48 - 12)) addRenderableWidget(box);
		musicBox = new EditBox(font, 0, 0, 100, 12, Component.literal("Song request"));
		musicBox.setMaxLength(300);
		musicBox.setBordered(false);
		musicBox.setTextColor(Theme.TEXT);
		musicBox.setValue(musicDraft);
		musicBox.setResponder(v -> musicDraft = v);
		dev.minigames.mc.Mc.setHint(musicBox, "Paste a link or type a song name");
		musicBox.visible = musicBox.active = false;
		addRenderableWidget(musicBox);
		updateWidgets();
		if (chatTab && !settings) chatPanel.focusInput();
		if (pendingDm != null && chatTab) {
			chatPanel.dmPrefill(pendingDm);
			pendingDm = null;
		}
	}

	@Override
	public void removed() {
		super.removed();
		// GIF textures are freed when the menu closes (they download again next time)
		dev.minigames.chat.GifCache.clear();
	}

	private void updateWidgets() {
		if (hexBox == null) return;
		if (!settings) setFocused(null);
		chatPanel.setVisible(chatTab && !settings);
		if (musicBox != null && !(musicTab && !settings)) {
			musicBox.visible = musicBox.active = false;
			musicBox.setFocused(false);
		}
		if (hexBox != null && !settings) {
			hexBox.visible = hexBox.active = false;
			hexBox.setFocused(false);
		}
	}

	@Override
	protected float uiScale() {
		return MinigamesClient.config().menuScale / 100f;
	}

	private void setSettings(boolean on) {
		settings = on;
		updateWidgets();
	}

	/** Width of each of the Settings tab's two columns. */
	private int settingsColW() {
		return (pw - 32 - 14) / 2;
	}

	@Override
	protected void drawContents(Gfx g) {
		panel(px, py, pw, fullPh);
		// text boxes follow a theme switch at once
		hexBox.setTextColor(Theme.TEXT);
		Theme.panel(g, px, py, pw, fullPh, 12);

		// header
		Theme.textScaled(g, font, TITLE, px + 18, py + 14, 1.5f, Theme.TEXT);
		drawStatus(g);
		g.fill(px + 1, py + 40, px + pw - 1, py + 41, Theme.PANEL_EDGE);

		boolean exp = exp();
		// the experimental music bar, on every tab but Music (which has the full player)
		if (exp && (settings || !musicTab)) drawMusicBar(g, px + 1, py + ph, pw - 2, fullPh - ph);
		if (settings) {
			if (exp) {
				drawSettingsSections(g);
				drawHoverHint(g);
			} else {
				drawSettings(g);
			}
			return;
		}
		RelayConnection.Status status = previewOnline ? RelayConnection.Status.ONLINE : MinigamesClient.connection().status();
		if (musicBox != null) musicBox.visible = musicBox.active = false; // drawMusic shows it
		boolean playFamily = exp && !chatTab && !musicTab && !casinoTab;
		int savedPy = py, savedPh = ph;
		if (exp && musicTab) ph = fullPh; // no music bar under the player itself
		if (playFamily) {
			// Games | Watch | Scores, then the body under it
			drawPlaySubnav(g, status);
			py += SUBNAV;
			ph -= SUBNAV;
		}
		if (chatTab) {
			chatPanel.draw(g);
		} else if (musicTab) {
			if (status == RelayConnection.Status.ONLINE) drawMusic(g);
			else drawOfflineBody(g, status, px + pw / 2);
		} else if (scoreboard) {
			drawScoreboard(g);
		} else if (watch) {
			if (status == RelayConnection.Status.ONLINE) drawWatch(g);
			else drawOfflineBody(g, status, px + pw / 2);
		} else if (casinoTab) {
			drawCasino(g, status);
		} else {
			drawPlayTab(g, status);
		}
		py = savedPy;
		ph = savedPh;

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) {
			int w = font.width(err) + 20;
			int ey = chatTab || musicTab ? py + 54 : py + ph - 26; // in Chat and Music, clear of the input box
			Theme.card(g, px + (pw - w) / 2, ey, w, 18, 9, Theme.errorFill(), Theme.errorEdge());
			Theme.textCentered(g, font, err, px + pw / 2, ey + 5, Theme.errorText());
		}

		drawHoverHint(g);
	}

	private void drawHoverHint(Gfx g) {
		if (hoverHint != null) {
			int w = font.width(hoverHint) + 12;
			int hx = Math.min(mouseX + 8, width - w - 4), hy = mouseY - 18;
			Theme.card(g, hx, hy, w, 14, 6, Theme.TOOLTIP, Theme.SURFACE_EDGE);
			Theme.text(g, font, hoverHint, hx + 6, hy + 3, Theme.TEXT_DIM);
			hoverHint = null;
		}
	}

	/** The hidden way into the admin panel: only there once the relay has accepted this player's admin key. */
	private int adminPill(Gfx g, int right, int tabsRight) {
		if (MinigamesClient.state().admin().isAdmin()) {
			int w = font.width("Admin") + 12;
			if (right - w >= tabsRight + 4) { // no room: /mgadmin still opens it
				button(g, "admin", "Admin", right - w, py + 12, w, 16, UiScreen.Style.GHOST, true,
						() -> dev.minigames.mc.Mc.setScreen(new AdminScreen()));
				right -= w + 4;
			}
		}
		return right;
	}

	/**
	 * Shared Litematica schematics: a small button at the right of the FRIENDS header on the Play tab, there when
	 * Litematica is installed or someone has shared one with us. (The header bar is full of tabs, so it lives here.)
	 */
	private int drawSchematicsButton(Gfx g, int left, int y, int right, int h) {
		int n = MinigamesClient.state().schem().offers().size();
		if (!dev.minigames.schem.LitematicaBridge.available() && n == 0) return right;
		String label = n > 0 ? "Schematics " + n : "Schematics";
		int w = font.width(label) + 10;
		if (right - w < left) {
			label = n > 0 ? "Sch " + n : "Sch";
			w = font.width(label) + 10;
			if (right - w < left) return right; // no room: /gtschematics still opens it
		}
		button(g, "schematics", label, right - w, y, w, h, n > 0 ? UiScreen.Style.PRIMARY : h > 12 ? UiScreen.Style.GHOST : UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new SchematicsScreen()));
		if (isHovered(right - w, y, w, h)) hoverHint = n > 0 ? n + " shared with you" : "Share Litematica schematics";
		return right - w - 4;
	}

	private void drawStatus(Gfx g) {
		if (exp()) {
			drawHeaderExp(g);
			return;
		}
		RelayConnection.Status status = MinigamesClient.connection().status();
		String label;
		int color;
		switch (status) {
			case ONLINE -> {
				int n = MinigamesClient.state().online().size();
				label = "Online" + (n > 0 ? "  ·  " + n + (n == 1 ? " friend" : " friends") : "");
				color = Theme.GREEN;
			}
			case CONNECTING -> {
				label = "Connecting";
				color = Theme.AMBER;
			}
			case OFFLINE -> {
				label = "Offline";
				color = Theme.RED;
			}
			default -> {
				label = "Not set up";
				color = Theme.TEXT_FAINT;
			}
		}
		// status pill on the far right
		int gx = px + pw - 12 + 6;

		// Play / Scoreboard / Settings tabs sit between the title and the status pill
		int tabsX = px + 18 + Math.round(font.width(TITLE) * 1.5f) + 8;
		int tabsRight = tabsX + drawTabs(g, tabsX, py + 12);
		if (gx - font.width(label) - 24 - 6 < tabsRight + 6) {
			// not enough room: drop the friend count from the status pill
			int dot = label.indexOf("  ·");
			if (dot > 0) label = label.substring(0, dot);
		}

		boolean dotOnly = gx - font.width(label) - 24 - 6 < tabsRight + 6;
		if (dotOnly) {
			int sx = gx - 16 - 6;
			if (sx < tabsRight + 4) return;
			Theme.card(g, sx, py + 12, 16, 16, 8, Theme.SURFACE, MinigamesClient.config().doNotDisturb ? Theme.ACCENT : Theme.SURFACE_EDGE);
			Theme.dot(g, sx + 8, py + 20, 3, color);
			dndClick(sx, py + 12, 16, 16, label);
			adminPill(g, sx - 4, tabsRight);
			return;
		}
		int w = font.width(label) + 24;
		int sx = gx - w - 6;
		adminPill(g, sx - 4, tabsRight);
		boolean dnd = MinigamesClient.config().doNotDisturb;
		Theme.card(g, sx, py + 12, w, 16, 8, Theme.SURFACE, dnd ? Theme.ACCENT : Theme.SURFACE_EDGE);
		dndClick(sx, py + 12, w, 16, null);
		float pulse = status == RelayConnection.Status.CONNECTING
				? 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 180.0)
				: 1f;
		Theme.dot(g, sx + 10, py + 20, 3, Theme.lerp(Theme.SURFACE, color, 0.35f + 0.65f * pulse));
		Theme.text(g, font, label, sx + 17, py + 16, Theme.TEXT_DIM);
	}

	/**
	 * The experimental header: four tabs, then (from the right) the Settings gear, a status dot (hover for the
	 * details), Schematics and Admin.
	 */
	private void drawHeaderExp(Gfx g) {
		int tabsX = px + 18 + Math.round(font.width(TITLE) * 1.5f) + 8;
		int tabsRight = tabsX + drawTabs(g, tabsX, py + 12);
		int right = px + pw - 12;

		// the gear: opens Settings, or goes back to where you were
		int gx = right - 16, gy = py + 12;
		button(g, "gear", "", gx, gy, 16, 16, settings ? UiScreen.Style.PRIMARY : UiScreen.Style.GHOST, true,
				() -> openTab(settings ? 0 : SETTINGS_TAB));
		drawGear(g, gx + 8, gy + 8, settings ? Theme.ON_ACCENT : Theme.TEXT_DIM);
		if (isHovered(gx, gy, 16, 16)) hoverHint = settings ? "Close settings" : "Settings";
		right = gx - 4;

		// connection: just a dot
		RelayConnection.Status status = MinigamesClient.connection().status();
		String label;
		int color;
		switch (status) {
			case ONLINE -> {
				int n = MinigamesClient.state().online().size();
				label = "Online" + (n > 0 ? "  ·  " + n + (n == 1 ? " friend" : " friends") : "");
				color = Theme.GREEN;
			}
			case CONNECTING -> {
				label = "Connecting";
				color = Theme.AMBER;
			}
			case OFFLINE -> {
				label = "Offline";
				color = Theme.RED;
			}
			default -> {
				label = "Not set up";
				color = Theme.TEXT_FAINT;
			}
		}
		int sx = right - 16;
		if (sx >= tabsRight + 4) {
			boolean dnd = MinigamesClient.config().doNotDisturb;
			Theme.card(g, sx, gy, 16, 16, 8, Theme.SURFACE, dnd ? Theme.ACCENT : Theme.SURFACE_EDGE);
			float pulse = status == RelayConnection.Status.CONNECTING ? 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 180.0) : 1f;
			Theme.dot(g, sx + 8, gy + 8, 3, Theme.lerp(Theme.SURFACE, color, 0.35f + 0.65f * pulse));
			dndClick(sx, gy, 16, 16, label);
			right = sx - 4;
		}
		right = drawSchematicsButton(g, tabsRight + 4, gy, right, 16);
		adminPill(g, right, tabsRight);
	}

	/** The status pill switches Do Not Disturb; its tooltip says so (after the status text, when given). */
	private void dndClick(int x, int y, int w, int h, String status) {
		MinigamesConfig cfg = MinigamesClient.config();
		clickable(x, y, w, h, () -> {
			cfg.doNotDisturb = !cfg.doNotDisturb;
			cfg.save();
			Sounds.click();
		});
		if (isHovered(x, y, w, h)) {
			String dnd = cfg.doNotDisturb ? "Do Not Disturb is on: click to turn it off" : "Click for Do Not Disturb";
			hoverHint = status == null ? dnd : status + "  ·  " + dnd;
		}
	}

	/** A small cog: a ring with eight teeth. */
	private static void drawGear(Gfx g, int cx, int cy, int color) {
		Theme.beginBatch();
		Theme.dot(g, cx, cy, 4, color);
		Theme.roundRect(g, cx - 1, cy - 6, 2, 2, 0, color);
		Theme.roundRect(g, cx - 1, cy + 4, 2, 2, 0, color);
		Theme.roundRect(g, cx - 6, cy - 1, 2, 2, 0, color);
		Theme.roundRect(g, cx + 4, cy - 1, 2, 2, 0, color);
		Theme.roundRect(g, cx - 5, cy - 5, 2, 2, 0, color);
		Theme.roundRect(g, cx + 3, cy - 5, 2, 2, 0, color);
		Theme.roundRect(g, cx - 5, cy + 3, 2, 2, 0, color);
		Theme.roundRect(g, cx + 3, cy + 3, 2, 2, 0, color);
		Theme.endBatch(g);
		Theme.dot(g, cx, cy, 2, Theme.PANEL);
	}

	// ----- online view -----

	private void drawPlayers(Gfx g) {
		MinigamesState state = MinigamesClient.state();
		int cx = sideX, cy = sideY;
		int cw = sideW;
		int ch = sideH;
		Theme.text(g, font, "FRIENDS", cx, cy, Theme.TEXT_FAINT);
		if (!exp()) drawSchematicsButton(g, cx + font.width("FRIENDS") + 6, cy - 2, cx + cw, 12); // the experimental header has room for it

		List<MinigamesState.Player> players = state.online();
		picked.removeIf(n -> players.stream().noneMatch(p -> p.name().equalsIgnoreCase(n)));
		boolean group = isGroupGame();
		boolean wagers = MinigamesState.wagerable(selectedGame) && (state.wallet().known() || previewOnline);
		int wagerH = wagers ? 17 : 0;
		if (wagers) drawWagerRow(g, cx, cy + 13, cw);
		int listY = cy + 14 + wagerH, listH = ch - 14 - wagerH - (group ? 26 : 0);
		if (group) drawGroupBar(g, cx, listY + listH + 6, cw);
		if (players.isEmpty()) {
			Theme.card(g, cx, listY, cw, 46, 6, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.textCentered(g, font, Theme.fit(font, "Nobody else is online yet", cw - 8), cx + cw / 2, listY + 12, Theme.TEXT_DIM);
			Theme.textCentered(g, font, Theme.fit(font, "Friends need the mod too", cw - 8), cx + cw / 2, listY + 26, Theme.TEXT_FAINT);
			return;
		}

		int rowH = 24, gap = 3;
		int contentH = players.size() * (rowH + gap) - gap;
		float maxScroll = Math.max(0, contentH - listH);
		playerScrollTarget = Math.max(0, Math.min(maxScroll, playerScrollTarget));
		playerScroll = Theme.approach(playerScroll, playerScrollTarget, dt, 20f);

		g.enableScissor(cx, listY, cx + cw, listY + listH);
		int y = listY - Math.round(playerScroll);
		for (MinigamesState.Player p : players) {
			if (y + rowH >= listY && y <= listY + listH) drawPlayerRow(g, p, cx, y, cw, rowH, listY, listH);
			y += rowH + gap;
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int trackH = listH;
			int thumbH = Math.max(16, Math.round(trackH * (listH / (float) contentH)));
			int thumbY = listY + Math.round((trackH - thumbH) * (playerScroll / maxScroll));
			Theme.roundRect(g, cx + cw + 3, thumbY, 3, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	private void drawPlayerRow(Gfx g, MinigamesState.Player p, int x, int y, int w, int h, int clipY, int clipH) {
		MinigamesState state = MinigamesClient.state();
		boolean inClip = mouseY >= clipY && mouseY < clipY + clipH;
		float hv = hoverAnim("row:" + p.name(), inClip && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.SURFACE_EDGE);

		int color = AVATAR_COLORS[Math.floorMod(p.name().toLowerCase().hashCode(), AVATAR_COLORS.length)];
		Theme.bevel(g, x + 5, y + h / 2 - 8, 16, 16, 3, color, Theme.lerp(color, 0xFF000000, 0.5f));
		Theme.textCentered(g, font, p.name().substring(0, 1).toUpperCase(), x + 13, y + h / 2 - 4, 0xFFFFFFFF);

		MinigamesState.Outgoing out = state.outgoingTo(p.name());
		int bw = out != null ? 54 : 44;
		int bx = x + w - bw - 4, by = y + (h - 16) / 2;
		Theme.text(g, font, Theme.fit(font, p.name(), bx - x - 30), x + 26, y + h / 2 - 4, Theme.TEXT);

		if (!inClip) return;
		// the avatar and name open their profile card
		String who = p.name();
		clickable(x, y, Math.max(20, bx - x - 4), h, () -> ProfileScreen.open(who));
		if (isHovered(x, y, Math.max(20, bx - x - 4), h)) hoverHint = "See " + who + "'s profile";
		if (Games.isSolo(selectedGame)) return; // nothing to invite to
		if (out != null) {
			long secs = Math.max(0, 60 - (MinigamesClient.now() - out.sentAt()) / 1000);
			boolean hov = isHovered(bx, by, bw, 16);
			button(g, "cancel:" + p.name(), hov ? "Cancel" : "Sent " + secs + "s", bx, by, bw, 16,
					hov ? UiScreen.Style.DANGER : UiScreen.Style.SECONDARY, true, () -> state.cancelInvite(out));
		} else if (isGroupGame()) {
			// pick up to 3 players, then invite them together from the bar under the list
			MinigamesState.Lobby lobby = state.myLobby();
			boolean inLobby = lobby != null && !lobby.stateOf(p.name()).isEmpty() && !lobby.stateOf(p.name()).equals("declined");
			boolean on = isPicked(p.name());
			boolean full = picked.size() >= MinigamesState.MAX_GROUP - 1;
			String label = inLobby ? "In lobby" : on ? "Added" : "Add";
			button(g, "pick:" + p.name(), label, bx, by, bw, 16, on ? UiScreen.Style.SUCCESS : UiScreen.Style.SECONDARY,
					!inLobby && lobby == null && (on || !full), () -> togglePick(p.name()));
		} else {
			button(g, "invite:" + p.name(), "Invite", bx, by, bw, 16, UiScreen.Style.PRIMARY, true,
					() -> state.invite(p.name(), selectedGame, currentWager()));
		}
	}

	// ----- friend wagers -----

	/** The wager my next invite carries (0: none, -1: all in). */
	private int currentWager() {
		if (!MinigamesState.wagerable(selectedGame)) return 0;
		return WAGERS[wagerIdx] == -2 ? customWager : WAGERS[wagerIdx];
	}

	/** "BET  Off 50 250 1k All" under the friends header: chips each player puts in for invites I send. */
	private void drawWagerRow(Gfx g, int x, int y, int w) {
		int chips = MinigamesClient.state().wallet().chips();
		if (WAGERS[wagerIdx] > chips) wagerIdx = 0;
		if (WAGERS[wagerIdx] == -2 && (customWager < 10 || customWager > chips)) wagerIdx = 0;
		Theme.text(g, font, "BET", x, y + 3, Theme.TEXT_FAINT);
		int sx0 = x + font.width("BET") + 5, sw = w - (sx0 - x), h = 13;
		if (editingAmount("wager")) {
			drawAmountBox(g, sx0, y, sw, h, "Type a bet, then Enter");
			return;
		}
		int n = WAGERS.length, seg = (sw - 4) / n;
		final int gold = 0xFFFFD770;
		Theme.beginBatch();
		Theme.card(g, sx0, y, sw, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < n; i++) {
			int sx = sx0 + 2 + i * seg;
			boolean can = WAGERS[i] <= chips && (WAGERS[i] >= 0 || chips >= 10);
			float hv = hoverAnim("wager:" + i, can && isHovered(sx, y, seg, h));
			if (i == wagerIdx) {
				Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, i == 0 ? Theme.SURFACE_HOVER : Theme.lerp(gold, 0xFF000000, 0.45f));
			} else if (WAGERS[i] == -1 && armed("wager:all")) {
				Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(Theme.RED, 0xFF000000, 0.25f));
			} else if (hv > 0.01f) {
				Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
			}
		}
		Theme.endBatch(g);
		for (int i = 0; i < n; i++) {
			int sx = sx0 + 2 + i * seg;
			boolean can = WAGERS[i] <= chips && (WAGERS[i] >= 0 || chips >= 10);
			boolean sure = WAGERS[i] == -1 && i != wagerIdx && armed("wager:all");
			String base = WAGERS[i] == -2 && customWager >= 10 ? shortChips(customWager) : WAGER_LABELS[i];
			String label = Theme.fit(font, sure ? "Sure?" : base, seg - 2);
			int color = !can ? Theme.TEXT_FAINT : i == wagerIdx ? (i == 0 ? Theme.TEXT : 0xFFFFF2C4) : sure ? 0xFFFFFFFF : Theme.TEXT_DIM;
			Theme.textCentered(g, font, label, sx + seg / 2, y + (h - 8) / 2, color);
			final int idx = i;
			if (!can) continue;
			if (WAGERS[i] == -1 && i != wagerIdx) clickable(sx, y, seg, h, () -> confirmClick("wager:all", () -> wagerIdx = idx));
			else if (WAGERS[i] == -2) clickable(sx, y, seg, h, () -> startAmount("wager", chips, v -> {
				if (v >= 10) {
					customWager = v;
					wagerIdx = idx;
				}
			}));
			else clickable(sx, y, seg, h, () -> wagerIdx = idx);
			if (isHovered(sx, y, seg, h)) {
				hoverHint = WAGERS[i] == 0 ? "Invites without a bet"
						: WAGERS[i] == -2 ? "Type your own bet (any amount you have)"
						: WAGERS[i] < 0 ? "All in: as many chips as every player can cover (click twice)"
						: "Invites bet " + WAGERS[i] + " chips each. Winner takes the pot";
			}
		}
	}

	/** 1500 -> "1.5k", 20000 -> "20k", 750 -> "750". */
	private static String shortChips(int n) {
		if (n < 1000) return String.valueOf(n);
		if (n >= 10000 || n % 1000 == 0) return (n / 1000) + "k";
		return (n / 100) / 10.0 + "k";
	}

	// ----- group invites (Wordweave) -----

	/** Games that can be played by up to 4 people (Battleship only in its 2v2 mode). */
	private boolean isGroupGame() {
		return selectedGame == Games.WORDWEAVE || selectedGame == Games.BLACKJACK || selectedGame == Games.COLORBURST || selectedGame == Games.HOLDEM
				|| isTeamBattleship();
	}

	/** 2v2 Battleship: always exactly 3 invitees. */
	private boolean isTeamBattleship() {
		return selectedGame == Games.BATTLESHIP && battleship2v2;
	}

	/** Small "1v1 | 2v2" segmented toggle for Battleship. */
	private void drawModeToggle(Gfx g, int x, int y, int w, int h) {
		String[] labels = {"1v1", "2v2"};
		modeAnim = Theme.approach(modeAnim, battleship2v2 ? 1 : 0, dt, 16f);
		int half = (w - 4) / 2;
		Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		float[] hv = new float[2];
		for (int i = 0; i < 2; i++) {
			int sx = x + 2 + i * half;
			hv[i] = hoverAnim("mode:" + i, isHovered(sx, y, half, h));
			if ((i == 1) != battleship2v2 && hv[i] > 0.01f) Theme.roundRect(g, sx, y + 2, half, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv[i]));
		}
		int pillX = Math.round(x + 2 + half * modeAnim);
		Theme.roundRect(g, pillX, y + 2, half, h - 4, (h - 4) / 2, Theme.lerp(Games.BATTLESHIP.accent(), 0xFF000000, 0.35f));
		for (int i = 0; i < 2; i++) {
			int sx = x + 2 + i * half;
			float near = Theme.clamp(1 - Math.abs(modeAnim - i));
			Theme.textCentered(g, font, labels[i], sx + half / 2, y + (h - 8) / 2, Theme.lerp(Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv[i]), Theme.ON_ACCENT, near));
			final boolean team = i == 1;
			clickable(sx, y, half, h, () -> battleship2v2 = team);
		}
	}

	private boolean isPicked(String name) {
		for (String n : picked) {
			if (n.equalsIgnoreCase(name)) return true;
		}
		return false;
	}

	private void togglePick(String name) {
		if (!picked.removeIf(n -> n.equalsIgnoreCase(name)) && picked.size() < MinigamesState.MAX_GROUP - 1) picked.add(name);
	}

	/** "Invite N players" under the player list, or a hint when nobody is picked yet. */
	private void drawGroupBar(Gfx g, int x, int y, int w) {
		MinigamesState state = MinigamesClient.state();
		int n = picked.size();
		if (state.myLobby() != null) {
			Theme.text(g, font, Theme.fit(font, "Your lobby is open above", w), x + 2, y + 5, Theme.TEXT_FAINT);
			return;
		}
		boolean team = isTeamBattleship();
		if (n == 0) {
			String tip = team ? "Add 3 players: 2v2 needs four"
					: selectedGame == Games.BLACKJACK || selectedGame == Games.HOLDEM ? "Add 1 to 3 players for the table" : "Add up to 3 players to play together";
			Theme.text(g, font, Theme.fit(font, tip, w), x + 2, y + 5, Theme.TEXT_FAINT);
			return;
		}
		String label = team ? "Invite 3 players" : "Invite " + n + (n == 1 ? " player" : " players");
		int bw = Math.min(w, font.width(label) + 28);
		if (team && n < 3 && isHovered(x, y, bw, 18)) hoverHint = "2v2 needs exactly 3 more players (" + n + "/3)";
		button(g, "groupinvite", label, x, y, bw, 18, UiScreen.Style.PRIMARY, !team || n == 3, () -> {
			state.inviteGroup(new ArrayList<>(picked), selectedGame, currentWager());
			picked.clear();
		});
		button(g, "groupclear", "Clear", x + bw + 4, y, Math.min(48, w - bw - 4), 18, UiScreen.Style.GHOST, true, picked::clear);
	}

	/** A lobby I host (with Start and Cancel) or have joined (waiting for the host). Returns its height. */
	private int drawLobby(Gfx g, MinigamesState.Lobby l, int x, int y, int w) {
		MinigamesState state = MinigamesClient.state();
		int h = lobbyHeight(l);
		float glow = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 400.0);
		Theme.card(g, x, y, w, h, 8, Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, l.game().accent(), 0.35f + 0.35f * glow));
		int ry = y + 7;
		for (MinigamesState.Member m : l.members()) {
			int color;
			String label;
			switch (m.state()) {
				case "host" -> {
					color = l.game().accent();
					label = "host";
				}
				case "accepted" -> {
					color = Theme.GREEN;
					label = "joined";
				}
				case "declined" -> {
					color = Theme.RED;
					label = "declined";
				}
				default -> {
					float p = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 200.0);
					color = Theme.lerp(Theme.SURFACE_EDGE, Theme.AMBER, 0.4f + 0.6f * p);
					label = "waiting";
				}
			}
			Theme.dot(g, x + 10, ry + 3, 3, color);
			boolean me = m.name().equalsIgnoreCase(MinigamesState.myName());
			int lw = font.width(label);
			Theme.text(g, font, Theme.fit(font, m.name() + (me ? " (you)" : ""), w - 30 - lw), x + 17, ry, m.state().equals("declined") ? Theme.TEXT_FAINT : Theme.TEXT);
			Theme.text(g, font, label, x + w - 8 - lw, ry, Theme.lerp(color, Theme.TEXT_FAINT, 0.3f));
			ry += 11;
		}
		int by = y + h - 22;
		int bw = (w - 20) / 2;
		if (hasRulesRow(l)) stackingToggle(g, "lobbystack:" + l.id(), x + 8, ry + 3, w - 16);
		if (l.mine()) {
			int n = l.accepted() + 1;
			// 2v2 Battleship starts only with all four; Wordweave with anyone who joined
			boolean team = l.game() == Games.BATTLESHIP;
			int need = team ? MinigamesState.MAX_GROUP : 2;
			String startLabel = team ? "Start (" + n + "/4)" : n >= 2 ? "Start (" + n + ")" : "Start";
			button(g, "lobbystart:" + l.id(), startLabel, x + 8, by, bw, 16, UiScreen.Style.SUCCESS, n >= need,
					() -> state.startLobby(l));
			if (team && n < need && isHovered(x + 8, by, bw, 16)) hoverHint = "2v2 starts when all 3 have joined";
			button(g, "lobbycancel:" + l.id(), "Cancel", x + 12 + bw, by, bw, 16, UiScreen.Style.DANGER, true, () -> state.cancelLobby(l));
		} else {
			String dots = ".".repeat((int) ((MinigamesClient.now() / 400) % 4));
			Theme.text(g, font, Theme.fit(font, "Waiting for " + l.host() + dots, bw + 4), x + 8, by + 4, Theme.TEXT_DIM);
			button(g, "lobbyleave:" + l.id(), "Leave", x + 12 + bw, by, bw, 16, UiScreen.Style.DANGER, true, () -> state.cancelLobby(l));
		}
		return h;
	}

	/** Colorburst lobbies I host have a row for the host's rule choice. */
	private static boolean hasRulesRow(MinigamesState.Lobby l) {
		return l.mine() && l.game() == Games.COLORBURST;
	}

	private static int lobbyHeight(MinigamesState.Lobby l) {
		return 8 + l.members().size() * 11 + 4 + 16 + 6 + (hasRulesRow(l) ? 20 : 0);
	}

	/** Colorburst's "Stacking +2/+4" switch: the host's choice, sent to everyone when the game starts. */
	private void stackingToggle(Gfx g, String key, int x, int y, int w) {
		MinigamesConfig cfg = MinigamesClient.config();
		String label = "Stacking +2 / +4: " + (cfg.colorburstStacking ? "On" : "Off");
		button(g, key, Theme.fit(font, label, w - 12), x, y, w, 16, cfg.colorburstStacking ? UiScreen.Style.SUCCESS : UiScreen.Style.SECONDARY, true, () -> {
			cfg.colorburstStacking = !cfg.colorburstStacking;
			cfg.save();
		});
		if (isHovered(x, y, w, 16)) hoverHint = "On: a +2 can be answered with a +2 or +4, and a +4 with a +4, passing the total on";
	}

	/** Category of a game in the Play tab (index into {@link #FILTERS}). */
	private static int category(MiniGame g) {
		if (g == Games.COLORBURST || g == Games.BLACKJACK || g == Games.HOLDEM || g == Games.COINFLIP) return 2;
		if (g == Games.ROCK_PAPER_SCISSORS) return 3;
		if (g == Games.UPDRAFT || g == Games.SNAKE) return 4;
		return 1;
	}

	/** Solo casino games live in the Casino tab only. */
	private static boolean casinoOnly(MiniGame g) {
		return g == Games.MINES || g == Games.PLINKO || g == Games.SLOTS || g == Games.ROULETTE || g == Games.SCRATCH
				|| g == Games.HILO || g == Games.WHEEL || g == Games.TRIO;
	}

	/** The Play tab's category chips (All, Board, Cards...), from x as far as fits before right. */
	private void drawFilterChips(Gfx g, int x, int y, int right) {
		int cx = x;
		for (int i = 0; i < FILTERS.length; i++) {
			int fw = font.width(FILTERS[i]) + 12;
			if (cx + fw > right) break;
			boolean on = playFilter == i;
			float hv = hoverAnim("filter:" + i, isHovered(cx, y, fw, 14));
			int fill = on ? Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.35f) : Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv);
			int edge = on ? Theme.ACCENT : Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv);
			Theme.bevel(g, cx, y, fw, 14, 3, fill, edge);
			Theme.textCentered(g, font, FILTERS[i], cx + fw / 2, y + 3, on ? Theme.TEXT : Theme.TEXT_DIM);
			final int f = i;
			clickable(cx, y, fw, 14, () -> playFilter = f);
			cx += fw + 4;
		}
	}

	/** Experimental Play tab: "Games | Watch | Scores" across the top, with the category chips beside it on Games. */
	private void drawPlaySubnav(Gfx g, RelayConnection.Status status) {
		String[] labels = {"Games", "Watch", "Scores"};
		int[] views = {0, 2, 3};
		int cur = watch ? 1 : scoreboard ? 2 : 0;
		int x = px + 16, y = py + 47, h = 14;
		int total = 0;
		int[] w = new int[labels.length];
		for (int i = 0; i < labels.length; i++) total += w[i] = font.width(labels[i]) + 14;
		Theme.card(g, x, y, total + 4, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		int sx = x + 2;
		for (int i = 0; i < labels.length; i++) {
			boolean on = cur == i;
			float hv = hoverAnim("subnav:" + i, isHovered(sx, y, w[i], h));
			if (on) Theme.roundRect(g, sx, y + 2, w[i], h - 4, (h - 4) / 2, Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv));
			else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, w[i], h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
			Theme.textCentered(g, font, labels[i], sx + w[i] / 2, y + 3, on ? Theme.ON_ACCENT : Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv));
			final int view = views[i];
			clickable(sx, y, w[i], h, () -> openTab(view));
			sx += w[i];
		}
		if (cur == 0) drawFilterChips(g, x + total + 14, y, px + pw - 16);
	}

	/** The Play tab: categories, recently played and the game grid on the left; invites and friends on the right. */
	private void drawPlayTab(Gfx g, RelayConnection.Status status) {
		MinigamesState state = MinigamesClient.state();
		int top = py + 50, bottom = py + ph - 10;
		int leftW = Math.round(pw * 0.60f);
		int lx = px + 16, lw = leftW - 16 - 10;
		int divX = px + leftW;
		g.fill(divX, py + 41, divX + 1, py + ph - 1, Theme.PANEL_EDGE);
		int rx = divX + 10, rw = px + pw - 14 - rx;

		// ----- left: the games -----
		int y = top;
		if (!exp()) { // the experimental layout has them in the row above
			drawFilterChips(g, lx, y, lx + lw);
			y += 20;
		}

		List<MiniGame> games = new ArrayList<>();
		for (MiniGame game : Games.all()) {
			if (casinoOnly(game)) continue;
			if (playFilter == 0 || category(game) == playFilter) games.add(game);
		}
		int tile = 24, tileGap = 4;
		int perRow = Math.max(1, (lw + tileGap) / (tile + tileGap));
		int rows = Math.max(1, (games.size() + perRow - 1) / perRow);
		int gridH = rows * (tile + tileGap) - tileGap;
		int needed = 12 + gridH + 6 + 22 + 22;

		// recently played, when there's room for it
		List<MiniGame> recent = new ArrayList<>();
		for (String id : MinigamesClient.config().recentGames) {
			for (MiniGame game : Games.all()) {
				if (game.id().equals(id) && !casinoOnly(game)) recent.add(game);
			}
		}
		if (!recent.isEmpty() && bottom - y >= needed + 12 + 24 + 8) {
			Theme.text(g, font, "RECENTLY PLAYED", lx, y, Theme.TEXT_FAINT);
			y += 12;
			int n = Math.min(3, recent.size());
			int cw = (lw - 6 * 2) / 3;
			for (int i = 0; i < n; i++) {
				MiniGame game = recent.get(i);
				int x = lx + i * (cw + 6);
				float hv = hoverAnim("recent:" + game.id(), isHovered(x, y, cw, 24));
				Theme.card(g, x, y, cw, 24, 4, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE_EDGE, game.accent(), 0.3f + 0.5f * hv));
				Theme.slot(g, x + 3, y + 3, 18, 18, Theme.lerp(Theme.PANEL, game.accent(), 0.22f), Theme.SURFACE_EDGE);
				drawGameIcon(g, game, x + 12, y + 12, 7, false);
				Theme.text(g, font, Theme.fit(font, game.name(), cw - 30), x + 25, y + 8, Theme.TEXT);
				clickable(x, y, cw, 24, () -> {
					selectedGame = game;
					if (playFilter != 0 && category(game) != playFilter) playFilter = 0;
				});
			}
			y += 32;
		}

		Theme.text(g, font, playFilter == 0 ? "ALL GAMES" : FILTERS[playFilter].toUpperCase(), lx, y, Theme.TEXT_FAINT);
		y += 12;
		for (int i = 0; i < games.size(); i++) {
			MiniGame game = games.get(i);
			int tx = lx + (i % perRow) * (tile + tileGap), ty = y + (i / perRow) * (tile + tileGap);
			boolean sel = game == selectedGame;
			boolean hov = isHovered(tx, ty, tile, tile);
			float hv = hoverAnim("game:" + game.id(), hov);
			float sv = hoverAnim("gamesel:" + game.id(), sel);
			int edge = Theme.lerp(Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv), game.accent(), sv);
			int fill = Theme.lerp(Theme.PANEL, game.accent(), 0.14f + 0.08f * hv + 0.16f * sv);
			int lift = Math.round(hv);
			Theme.slot(g, tx, ty - lift, tile, tile, fill, edge);
			drawGameIcon(g, game, tx + tile / 2, ty - lift + tile / 2, 8, false);
			if (hov && !sel) hoverName = game.name();
			clickable(tx, ty, tile, tile, () -> selectedGame = game);
		}
		y += gridH + 6;

		int x = lx, w = lw;
		String shown = hoverName != null ? hoverName : selectedGame.name();
		int textW = w;
		String tagline = selectedGame.tagline();
		if (selectedGame == Games.BATTLESHIP) {
			int tw = 62;
			textW = w - tw - 6;
			drawModeToggle(g, x + w - tw, y + 2, tw, 16);
			if (battleship2v2) tagline = "Two teams of two, 14x14 boards";
		}
		Theme.text(g, font, Theme.fit(font, shown, textW), x + 1, y, hoverName != null ? Theme.TEXT_DIM : Theme.TEXT);
		Theme.text(g, font, Theme.fit(font, tagline, textW), x + 1, y + 11, Theme.TEXT_FAINT);
		hoverName = null;
		y += 22;

		// against the computer: works offline too
		drawAiRow(g, x, y, w);
		y += 24;
		drawMatches(g, x, y, w, bottom);

		// ----- right: invites, lobbies and friends -----
		if (status != RelayConnection.Status.ONLINE) {
			drawOfflineBody(g, status, rx + rw / 2);
			return;
		}
		int sy = drawInvitesAndLobbies(g, rx, top, rw, bottom - 40);
		sideX = rx;
		sideY = sy;
		sideW = rw;
		sideH = bottom - sy;
		if (sideH >= 44) drawPlayers(g);
	}

	/** Group lobbies I'm in and invites I got, top of the Play tab's right column. Returns where they end. */
	private int drawInvitesAndLobbies(Gfx g, int x, int y, int w, int bottom) {
		MinigamesState state = MinigamesClient.state();
		int y0 = y;
		// incoming invites
		List<MinigamesState.Invite> invites = state.invites();
		if (!invites.isEmpty()) {
			if (y > y0) y += 4;
			Theme.text(g, font, "INVITES", x, y, Theme.TEXT_FAINT);
			y += 14;
			for (int i = 0; i < Math.min(2, invites.size()); i++) {
				if (y + 42 > bottom) break;
				MinigamesState.Invite inv = invites.get(invites.size() - 1 - i);
				float glow = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 300.0);
				Theme.card(g, x, y, w, 42, 8, Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, inv.game().accent(), glow));
				String from = Theme.fit(font, inv.from(), w - 16);
				Theme.text(g, font, from, x + 8, y + 6, Theme.TEXT);
				String what = !inv.group() ? inv.game().name()
						: inv.game() == Games.BATTLESHIP ? "2v2 " + inv.game().name()
						: inv.players().size() + "-player " + inv.game().name();
				String bet = inv.wager() > 0 ? inv.wager() + (inv.allIn() ? " all in" : " chips") : "";
				int betW = bet.isEmpty() ? 0 : font.width(bet) + 6;
				Theme.text(g, font, Theme.fit(font, what, Math.max(0, w - 20 - font.width(from) - betW)), x + 8 + font.width(from) + 4, y + 6, Theme.TEXT_FAINT);
				if (!bet.isEmpty()) {
					Theme.text(g, font, bet, x + w - 8 - font.width(bet), y + 6, 0xFFFFD770);
					if (isHovered(x, y, w, 42)) hoverHint = "You each put in " + inv.wager() + " chips. The winner takes the pot; leaving mid-game loses yours";
				}
				if (inv.group() && isHovered(x, y, w, 42)) {
					List<String> others = new ArrayList<>();
					for (String n : inv.players()) {
						if (!n.equalsIgnoreCase(inv.from()) && !n.equalsIgnoreCase(MinigamesState.myName())) others.add(n);
					}
					hoverHint = others.isEmpty() ? null : "Also invited: " + String.join(", ", others);
				}
				int bw = (w - 20) / 2;
				button(g, "accept:" + inv.id(), "Accept", x + 8, y + 20, bw, 16, UiScreen.Style.SUCCESS, true, () -> state.accept(inv));
				button(g, "decline:" + inv.id(), "Decline", x + 12 + bw, y + 20, bw, 16, UiScreen.Style.DANGER, true, () -> state.decline(inv));
				y += 46;
			}
		}

		// group lobbies I host or joined
		for (MinigamesState.Lobby l : state.joinedLobbies()) {
			int h = lobbyHeight(l);
			if (y + 18 + h > bottom) break;
			if (y > y0) y += 4;
			String gameLabel = l.game().name().toUpperCase() + (l.game() == Games.BATTLESHIP ? " 2V2" : "") + (l.wager() > 0 ? "  ·  " + l.wager() + " EACH" : "");
			Theme.text(g, font, Theme.fit(font, l.mine() ? "YOUR LOBBY  ·  " + gameLabel : "LOBBY  ·  " + l.host().toUpperCase() + (l.wager() > 0 ? "  ·  " + l.wager() + " EACH" : ""), w), x, y, Theme.TEXT_FAINT);
			y += 14;
			y += drawLobby(g, l, x, y, w) + 4;
		}

		return y > y0 ? y + 6 : y;
	}

	/** Running matches, under the game picker when there's room. */
	private void drawMatches(Gfx g, int x, int y, int w, int bottom) {
		MinigamesState state = MinigamesClient.state();
		// running matches
		List<GameSession> sessions = state.sessions();
		if (!sessions.isEmpty()) {
			y += 4;
			Theme.text(g, font, "YOUR MATCHES", x, y, Theme.TEXT_FAINT);
			y += 14;
			for (int i = 0; i < Math.min(2, sessions.size()); i++) {
				GameSession s = sessions.get(sessions.size() - 1 - i);
				if (y + 28 > bottom) break;
				float hv = hoverAnim("match:" + s.id(), isHovered(x, y, w, 28));
				int edge = s.isMyTurn() ? Theme.GREEN : Theme.SURFACE_EDGE;
				Theme.card(g, x, y, w, 28, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), edge);
				String who = s.spectating() ? "Watching " + String.join(s.players().size() > 2 ? ", " : " vs ", s.players())
						: s.kind() == GameSession.Kind.SOLO ? s.game().name() + "  ·  solo"
						: "vs " + s.opponent();
				Theme.text(g, font, Theme.fit(font, who, w - 16), x + 8, y + 5, s.spectating() ? Theme.AMBER : Theme.TEXT);
				Theme.text(g, font, Theme.fit(font, s.isEnded() ? s.endReason() : s.statusLine(), w - 16), x + 8, y + 16,
						s.isMyTurn() ? Theme.GREEN : Theme.TEXT_DIM);
				clickable(x, y, w, 28, () -> dev.minigames.mc.Mc.setScreen(s.game().screens().apply(s)));
				y += 32;
			}
		}
	}

	// ----- Casino tab -----

	private static String casinoPlayers(MiniGame g) {
		if (g == Games.BLACKJACK) return "1 to 4 vs the house";
		if (g == Games.HOLDEM) return "2 to 4 friends";
		if (g == Games.ROULETTE) return "Everyone on one wheel";
		if (g == Games.COINFLIP) return "Solo or vs a friend";
		return "Solo";
	}

	/** For compact casino cards. */
	private static String casinoShortName(MiniGame g) {
		if (g == Games.HOLDEM) return "Hold'em";
		if (g == Games.SCRATCH) return "Scratch";
		if (g == Games.WHEEL) return "Wheel";
		if (g == Games.TRIO) return "Trio";
		return g.name();
	}

	private static String casinoBlurb(MiniGame g) {
		if (g == Games.BLACKJACK) return "Hit, stand, double, split";
		if (g == Games.HOLDEM) return "Blinds, all-ins, side pots";
		if (g == Games.ROULETTE) return "Bet together on each spin";
		if (g == Games.SLOTS) {
			int jackpot = MinigamesClient.state().slots().jackpot();
			return jackpot > 0 ? "Jackpot " + jackpot : "Five lines, one jackpot";
		}
		if (g == Games.MINES) return "Find gems, cash out any time";
		if (g == Games.SCRATCH) return "Match three, win up to 500x";
		if (g == Games.COINFLIP) return "Call it right, win 2.04x";
		if (g == Games.HILO) return "Each right call multiplies";
		if (g == Games.TRIO) return "Ante, Play or Fold, Pair Plus";
		if (g == Games.WHEEL) {
			long in = MinigamesClient.state().wheel().freeIn();
			int pot = MinigamesClient.state().wheel().pot();
			return in == 0 ? "Your free spin is ready!" : pot > 0 ? "Lottery pot " + pot : "Free spin daily, win the pot";
		}
		return "Drop balls through the pegs";
	}

	/** How tall each casino card comes out with this many columns, under a wallet bar ending at cardsTop. */
	private static int casinoCardH(int cardsTop, int bottom, int cols, int gap) {
		int rows = (CASINO.length + cols - 1) / cols;
		return (bottom - cardsTop - gap * (rows - 1)) / rows;
	}

	/** The Casino lobby: the chip wallet, every casino game, and the Casino top 5. */
	private void drawCasino(Gfx g, RelayConnection.Status status) {
		if (status != RelayConnection.Status.ONLINE) {
			drawOfflineBody(g, status, px + pw / 2);
			return;
		}
		MinigamesState state = MinigamesClient.state();
		dev.minigames.ChipWallet wallet = state.wallet();
		int top = py + 50, bottom = py + ph - 10;
		int leftW = Math.round(pw * 0.66f);
		int lx = px + 16, lw = leftW - 16 - 10;
		int divX = px + leftW;
		g.fill(divX, py + 41, divX + 1, py + ph - 1, Theme.PANEL_EDGE);
		int rx = divX + 10, rw = px + pw - 14 - rx;
		final int gold = 0xFFFFD770, goldDim = 0xFFC9A85A, goldEdge = 0xFFC9971F;

		// the games: as many columns as fit cards 84 wide (2 to 4), and one more if the cards come out too short
		int gap = 6;
		int cols = Math.max(2, Math.min(4, (lw + gap) / (84 + gap)));
		if (cols < 4 && casinoCardH(top + 38, bottom, cols, gap) < 37 && (lw - gap * cols) / (cols + 1) >= 76) cols++;
		int rowsN = (CASINO.length + cols - 1) / cols;
		// a slimmer wallet bar when the cards are short
		boolean compact = casinoCardH(top + 38, bottom, cols, gap) < 46;

		// the wallet
		int bh = compact ? 22 : 30;
		Theme.bevel(g, lx, top, lw, bh, 4, Theme.lerp(Theme.SURFACE, goldEdge, 0.10f), Theme.lerp(Theme.SURFACE_EDGE, goldEdge, 0.5f));
		Theme.beginBatch();
		int coinR = compact ? 7 : 9;
		Theme.dot(g, lx + 16, top + bh / 2, coinR, goldEdge);
		Theme.dot(g, lx + 16, top + bh / 2, coinR - 3, 0xFFFFCF5C);
		Theme.endBatch(g);
		String chips = wallet.known() || previewOnline && wallet.chips() >= 0 ? String.valueOf(wallet.chips()) : "...";
		int chipsEnd;
		if (compact) {
			// one line: label, then the amount
			Theme.text(g, font, "YOUR CHIPS", lx + 29, top + bh / 2 - 4, goldDim);
			int ax = lx + 29 + font.width("YOUR CHIPS") + 6;
			Theme.textScaled(g, font, chips, ax, top + bh / 2 - 5, 1.25f, gold);
			chipsEnd = ax + Math.round(font.width(chips) * 1.25f);
		} else {
			Theme.text(g, font, "YOUR CHIPS", lx + 31, top + 5, goldDim);
			Theme.textScaled(g, font, chips, lx + 31, top + 15, 1.25f, gold);
			chipsEnd = lx + 31 + Math.round(font.width(chips) * 1.25f);
		}
		// the chip shop, at the right end of the wallet
		int shopW = font.width("Chip shop") + 14;
		button(g, "chipshop", "Chip shop", lx + lw - 6 - shopW, top + (bh - 14) / 2, shopW, 14, UiScreen.Style.PRIMARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new ShopScreen()));
		// where your chips came from, just left of the shop
		int histW = font.width("History") + 14;
		button(g, "chiphistory", "History", lx + lw - 6 - shopW - 4 - histW, top + (bh - 14) / 2, histW, 14, UiScreen.Style.SECONDARY, true,
				() -> ChipHistoryScreen.open(null));
		String note = "Hit 0 and you get " + Math.max(1, wallet.refill()) + " back";
		int noteX = chipsEnd + 16, noteEnd = lx + lw - 6 - shopW - 4 - histW - 8;
		String nf = Theme.fit(font, note, noteEnd - noteX);
		if (font.width(nf) > 40) Theme.text(g, font, nf, noteEnd - font.width(nf), top + bh / 2 - 4, goldDim);

		int y = top + bh + 8;
		int cw = (lw - gap * (cols - 1)) / cols;
		int chh = Math.max(26, Math.min(62, (bottom - y - gap * (rowsN - 1)) / rowsN));
		if (exp()) {
			drawCasinoSections(g, lx, top + bh + 8, lw, bottom, gap);
		} else {
			for (int i = 0; i < CASINO.length; i++) {
				int x = lx + (i % cols) * (cw + gap), cy = y + (i / cols) * (chh + gap);
				drawCasinoCard(g, CASINO[i], x, cy, cw, chh);
			}
		}

		// Casino top 5
		Leaderboards lb = state.leaderboards();
		lb.ensureFresh(LeaderboardView.CASINO);
		Theme.text(g, font, "CASINO TOP 5", rx, top, Theme.TEXT_FAINT);
		int ty = top + 13;
		Leaderboards.Board b = lb.board(LeaderboardView.CASINO);
		if (b == null || b.entries().isEmpty()) {
			Theme.text(g, font, Theme.fit(font, b == null ? "Loading..." : "Nobody has chips yet", rw), rx, ty + 4, Theme.TEXT_DIM);
			return;
		}
		int[] medal = {gold, 0xFFD7DCE6, 0xFFE0A46B};
		String me = MinigamesState.myName();
		int rowH = Math.min(18, Math.max(13, (bottom - ty - 18) / 5));
		for (int i = 0; i < Math.min(5, b.entries().size()); i++) {
			Leaderboards.Entry e = b.entries().get(i);
			boolean mine = e.name().equalsIgnoreCase(me);
			if (mine) Theme.card(g, rx - 2, ty, rw + 2, rowH, 3, Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.25f), Theme.lerp(Theme.SURFACE_EDGE, Theme.ACCENT, 0.5f));
			int ly = ty + (rowH - 8) / 2;
			Theme.textCentered(g, font, String.valueOf(e.rank()), rx + 6, ly, i < 3 ? medal[i] : Theme.TEXT_DIM);
			String sc = String.valueOf(e.score());
			Theme.text(g, font, Theme.fit(font, e.name(), rw - 20 - font.width(sc) - 6), rx + 16, ly, Theme.TEXT);
			Theme.text(g, font, sc, rx + rw - 2 - font.width(sc), ly, gold);
			String who = e.name();
			clickable(rx - 2, ty, rw + 2, rowH, () -> ProfileScreen.open(who));
			if (isHovered(rx - 2, ty, rw + 2, rowH)) hoverHint = "See " + who + "'s profile";
			ty += rowH + 2;
		}
		if (b.youRank() > 5) {
			ty += 4;
			g.fill(rx, ty, rx + rw, ty + 1, Theme.SURFACE_EDGE);
			String you = "#" + b.youRank() + "  ·  " + b.youScore();
			Theme.text(g, font, "You", rx + 2, ty + 5, Theme.TEXT_DIM);
			Theme.text(g, font, you, rx + rw - 2 - font.width(you), ty + 5, Theme.TEXT_DIM);
		}
	}

	/** The experimental Casino: TABLES (cards with room for a blurb) over QUICK GAMES (smaller cards). */
	private static final MiniGame[] CASINO_TABLES = {Games.BLACKJACK, Games.HOLDEM, Games.ROULETTE, Games.TRIO};
	private static final MiniGame[] CASINO_QUICK = {Games.COINFLIP, Games.SLOTS, Games.PLINKO, Games.MINES, Games.SCRATCH, Games.HILO, Games.WHEEL};

	private void drawCasinoSections(Gfx g, int x, int y, int w, int bottom, int gap) {
		int tCols = (w - gap * 3) / 4 >= 66 ? 4 : 2, tRows = CASINO_TABLES.length / tCols;
		int qCols = Math.max(3, Math.min(4, (w + gap) / (70 + gap))), qRows = (CASINO_QUICK.length + qCols - 1) / qCols;
		int avail = bottom - y - 12 - 8 - 12 - gap * (tRows - 1) - gap * (qRows - 1);
		// the quick games get just enough for their buttons, the tables the rest (up to a full card)
		int qh = Math.max(26, Math.min(44, avail / 2 / qRows));
		int th = Math.max(26, Math.min(62, (avail - qh * qRows) / tRows));
		Theme.text(g, font, "TABLES", x, y, Theme.TEXT_FAINT);
		y += 12;
		int tw = (w - gap * (tCols - 1)) / tCols;
		for (int i = 0; i < CASINO_TABLES.length; i++) {
			drawCasinoCard(g, CASINO_TABLES[i], x + (i % tCols) * (tw + gap), y + (i / tCols) * (th + gap), tw, th);
		}
		y += tRows * (th + gap) - gap + 8;
		Theme.text(g, font, "QUICK GAMES", x, y, Theme.TEXT_FAINT);
		y += 12;
		int qw = (w - gap * (qCols - 1)) / qCols;
		for (int i = 0; i < CASINO_QUICK.length; i++) {
			drawCasinoCard(g, CASINO_QUICK[i], x + (i % qCols) * (qw + gap), y + (i / qCols) * (qh + gap), qw, qh);
		}
	}

	/** One casino game card; its layout (full, mid, small or tight) comes from how tall it is. */
	private void drawCasinoCard(Gfx g, MiniGame game, int x, int cy, int cw, int chh) {
		final int gold = 0xFFFFD770;
		MinigamesState state = MinigamesClient.state();
		boolean full = chh >= 56, mid = !full && chh >= 44, small = !full && !mid && chh >= 37, tight = chh < 37;
		float hv = hoverAnim("casino:" + game.id(), isHovered(x, cy, cw, chh));
		Theme.card(g, x, cy, cw, chh, 4, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE_EDGE, game.accent(), 0.25f + 0.5f * hv));
		int ip = full || mid ? 5 : 4;
		int icon = tight ? 0 : full ? 22 : mid ? 18 : 14;
		if (!tight) {
			Theme.slot(g, x + ip, cy + ip, icon, icon, Theme.lerp(Theme.PANEL, game.accent(), 0.25f), Theme.SURFACE_EDGE);
			drawGameIcon(g, game, x + ip + icon / 2, cy + ip + icon / 2, full ? 9 : mid ? 7 : 6, false);
		}
		int tx = tight ? x + 5 : x + ip + icon + (small ? 4 : 6), tw = x + cw - ip - tx;
		String name = font.width(game.name()) > tw ? casinoShortName(game) : game.name();
		int nameY = full || mid ? cy + 6 : small ? cy + ip + icon / 2 - 4 : cy + 4;
		Theme.text(g, font, Theme.fit(font, name, tw), tx, nameY, Theme.TEXT);
		int bh2 = tight ? 12 : 14;
		int by = cy + chh - bh2 - (tight ? 2 : 4), bx = x + 4, bw = cw - 8;
		if (full) {
			Theme.text(g, font, Theme.fit(font, casinoPlayers(game), tw), tx, cy + 17, Theme.TEXT_FAINT);
			Theme.text(g, font, Theme.fit(font, casinoBlurb(game), cw - 10), x + 5, by - 11, game == Games.SLOTS ? gold : Theme.TEXT_DIM);
		} else if (mid) {
			Theme.text(g, font, Theme.fit(font, casinoBlurb(game), tw), tx, cy + 17, game == Games.SLOTS ? gold : Theme.TEXT_FAINT);
		}
		if (game == Games.BLACKJACK || game == Games.HOLDEM || game == Games.COINFLIP) {
			// played with friends: pick them in the Play tab
			boolean solo = game != Games.HOLDEM;
			int soloW = font.width("Solo") + 10;
			int fw = !solo ? bw : (bw - 4) / 2 >= font.width("Friends") + 10 ? (bw - 4) / 2 : bw - soloW - 3;
			int sw = !solo ? 0 : bw - fw - 3;
			button(g, "casinofriends:" + game.id(), "Friends", bx + bw - fw, by, fw, bh2, UiScreen.Style.PRIMARY, true, () -> {
				selectedGame = game;
				playFilter = 0;
				openTab(0);
			});
			if (game == Games.BLACKJACK) {
				button(g, "casinosolo", "Solo", bx, by, sw, bh2, UiScreen.Style.SECONDARY, true, () -> state.startVsAi(Games.BLACKJACK, aiLevel));
			} else if (game == Games.COINFLIP) {
				button(g, "casinosolo:coinflip", "Solo", bx, by, sw, bh2, UiScreen.Style.SECONDARY, true, () -> {
					MinigamesClient.config().notePlayed(game.id());
					dev.minigames.mc.Mc.setScreen(new CoinflipHouseScreen());
				});
			}
		} else {
			button(g, "casinoplay:" + game.id(), "Play", bx, by, bw, bh2, UiScreen.Style.PRIMARY, true, () -> {
				MinigamesClient.config().notePlayed(game.id());
				dev.minigames.mc.Mc.setScreen(game.screens().apply(null));
			});
		}
	}

	/** "Play vs AI" with an Easy / Medium / Hard picker; Blackjack plays solo against the house. */
	private void drawAiRow(Gfx g, int x, int y, int w) {
		MinigamesState state = MinigamesClient.state();
		if (selectedGame == Games.UPDRAFT) {
			int best = MinigamesClient.config().updraftBest;
			String label = best > 0 ? "Play  ·  best " + best : "Play Updraft";
			button(g, "updraft", Theme.fit(font, label, w - 12), x, y, w, 16, UiScreen.Style.PRIMARY, true,
					() -> dev.minigames.mc.Mc.setScreen(new UpdraftScreen()));
			return;
		}
		if (selectedGame == Games.SNAKE) {
			int best = SnakeScreen.bestShown();
			String label = best > 0 ? "Play  ·  best " + best : "Play Snake";
			button(g, "snake", Theme.fit(font, label, w - 12), x, y, w, 16, UiScreen.Style.PRIMARY, true,
					() -> dev.minigames.mc.Mc.setScreen(new SnakeScreen()));
			return;
		}
		if (casinoOnly(selectedGame)) {
			dev.minigames.ChipWallet wallet = state.wallet();
			MiniGame casino = selectedGame;
			String label = wallet.known() ? "Play  ·  " + wallet.chips() + " chips" : "Play " + casino.name();
			button(g, "casino:" + casino.id(), Theme.fit(font, label, w - 12), x, y, w, 16, UiScreen.Style.PRIMARY, true,
					() -> dev.minigames.mc.Mc.setScreen(casino.screens().apply(null)));
			return;
		}
		if (selectedGame == Games.COLORBURST) {
			// the rule you'll use when you host (also switchable in your lobby)
			stackingToggle(g, "stacking", x, y, w);
			return;
		}
		if (selectedGame == Games.BLACKJACK) {
			button(g, "solo", "Play solo vs the house", x, y, w, 16, UiScreen.Style.SECONDARY, true, () -> state.startVsAi(selectedGame, aiLevel));
			return;
		}
		if (!dev.minigames.ai.Bots.supports(selectedGame.id())) return;
		int bw = 56, h = 16;
		int sw = w - bw - 4;
		int seg = (sw - 4) / 3;
		Theme.beginBatch();
		Theme.card(g, x, y, sw, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < 3; i++) {
			int sx = x + 2 + i * seg;
			float hv = hoverAnim("ai:" + i, isHovered(sx, y, seg, h));
			if (i == aiLevel) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(selectedGame.accent(), 0xFF000000, 0.35f));
			else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
		}
		Theme.endBatch(g);
		for (int i = 0; i < 3; i++) {
			int sx = x + 2 + i * seg;
			String label = Theme.fit(font, dev.minigames.ai.Bots.LEVELS[i], seg - 4);
			Theme.textCentered(g, font, label, sx + seg / 2, y + (h - 8) / 2, i == aiLevel ? Theme.ON_ACCENT : Theme.TEXT_DIM);
			final int level = i;
			clickable(sx, y, seg, h, () -> aiLevel = level);
		}
		button(g, "vsai", "vs AI", x + w - bw, y, bw, h, UiScreen.Style.PRIMARY, true, () -> state.startVsAi(selectedGame, aiLevel));
		if (selectedGame == Games.BATTLESHIP && battleship2v2 && isHovered(x + w - bw, y, bw, h)) hoverHint = "The computer plays 1v1 Battleship";
	}

	// ----- watch tab -----

	/** Matches running on the relay that can be watched. */
	private void drawWatch(Gfx g) {
		MinigamesState state = MinigamesClient.state();
		long now = MinigamesClient.now();
		// refresh every few seconds while the tab is open
		if (now - state.watchAskedAt() > 5000) state.requestGames();
		int x = px + 16, w = pw - 32;
		int y = py + 50;
		List<dev.minigames.Replays.Replay> replays = dev.minigames.Replays.all();
		if (!replays.isEmpty()) {
			Theme.text(g, font, "REPLAY YOUR LAST GAME", x, y + 4, Theme.TEXT_FAINT);
			int n = Math.min(2, replays.size());
			int cw = (w - 6 * (n - 1)) / n;
			for (int i = 0; i < n; i++) drawReplayCard(g, replays.get(i), x + i * (cw + 6), y + 16, cw, 30);
			y += 16 + 30 + 10;
		}
		Theme.text(g, font, "MATCHES YOU CAN WATCH", x, y + 4, Theme.TEXT_FAINT);
		String ago = state.watchListAt() == 0 ? "" : "updated " + Math.max(0, (now - state.watchListAt()) / 1000) + "s ago";
		int rbw = 58;
		Theme.text(g, font, ago, x + w - rbw - 8 - font.width(ago), y + 4, Theme.TEXT_FAINT);
		button(g, "spec:refresh", "Refresh", x + w - rbw, y, rbw, 16, UiScreen.Style.SECONDARY, true, state::requestGames);

		int listY = y + 22, listH = py + ph - 12 - listY;
		List<MinigamesState.Watchable> rows = new ArrayList<>(state.watchList());
		if (rows.isEmpty()) {
			Theme.card(g, x, listY, w, 54, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.textCentered(g, font, state.watchListAt() == 0 ? "Looking for matches..." : "No matches running right now", x + w / 2, listY + 15, Theme.TEXT_DIM);
			Theme.textCentered(g, font, "Games your friends start show up here", x + w / 2, listY + 29, Theme.TEXT_FAINT);
			return;
		}
		int rowH = 30, gap = 4;
		int contentH = rows.size() * (rowH + gap) - gap;
		float maxScroll = Math.max(0, contentH - listH);
		watchScrollTarget = Math.max(0, Math.min(maxScroll, watchScrollTarget));
		watchScroll = Theme.approach(watchScroll, watchScrollTarget, dt, 20f);
		int rowW = maxScroll > 0 ? w - 8 : w;
		g.enableScissor(x, listY, x + rowW, listY + listH);
		int ry = listY - Math.round(watchScroll);
		for (MinigamesState.Watchable m : rows) {
			if (ry + rowH >= listY && ry <= listY + listH) drawWatchRow(g, m, x, ry, rowW, rowH, listY, listH);
			ry += rowH + gap;
		}
		g.disableScissor();
		if (maxScroll > 0) {
			int thumbH = Math.max(16, Math.round(listH * (listH / (float) contentH)));
			int thumbY = listY + Math.round((listH - thumbH) * (watchScroll / maxScroll));
			Theme.roundRect(g, x + w - 3, thumbY, 3, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	/** One saved game (Chess or Connect 4) with a Replay button. */
	private void drawReplayCard(Gfx g, dev.minigames.Replays.Replay r, int x, int y, int w, int h) {
		MiniGame game = r.miniGame();
		if (game == null) return;
		float hv = hoverAnim("replay:" + r.game(), isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE_EDGE, game.accent(), 0.25f + 0.4f * hv));
		drawGameIcon(g, game, x + 16, y + h / 2, 9);
		int bw = 50;
		int bx = x + w - bw - 7, by = y + (h - 16) / 2;
		int textW = bx - (x + 32) - 6;
		Theme.text(g, font, Theme.fit(font, game.name() + " vs " + r.opponent(), textW), x + 32, y + 6, Theme.TEXT);
		int moves = 0;
		for (dev.minigames.Replays.Entry e : r.entries()) {
			if (e.data().has("type") && "move".equals(e.data().get("type").getAsString())) moves++;
		}
		String res = switch (r.result()) {
			case "win" -> "You won";
			case "loss" -> "You lost";
			default -> "Draw";
		};
		String sub = res + "  ·  " + moves + " moves  ·  " + agoText(System.currentTimeMillis() - r.savedAt());
		int resColor = r.result().equals("win") ? Theme.GREEN : r.result().equals("loss") ? Theme.RED : Theme.TEXT_FAINT;
		Theme.text(g, font, Theme.fit(font, sub, textW), x + 32, y + 17, Theme.lerp(Theme.TEXT_FAINT, resColor, 0.5f));
		button(g, "spec:replay:" + r.game(), "Replay", bx, by, bw, 16, UiScreen.Style.PRIMARY, true, () -> dev.minigames.ReplayPlayer.open(r, 0, true));
	}

	private static String agoText(long ms) {
		long min = Math.max(0, ms / 60_000);
		if (min < 1) return "just now";
		if (min < 60) return min + "m ago";
		long h = min / 60;
		if (h < 24) return h + "h ago";
		return (h / 24) + "d ago";
	}

	private void drawWatchRow(Gfx g, MinigamesState.Watchable m, int x, int y, int w, int h, int clipY, int clipH) {
		MinigamesState state = MinigamesClient.state();
		boolean inClip = mouseY >= clipY && mouseY < clipY + clipH;
		float hv = hoverAnim("watch:" + m.id(), inClip && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE_EDGE, m.game().accent(), 0.25f + 0.4f * hv));
		drawGameIcon(g, m.game(), x + 16, y + h / 2, 9);

		boolean watching = state.isWatching(m.id());
		int bw = 56;
		int bx = x + w - bw - 7, by = y + (h - 16) / 2;
		String specs = m.spectators() == 0 ? "" : m.spectators() + " watching";
		int specW = specs.isEmpty() ? 0 : font.width(specs) + 10;
		int textW = bx - (x + 32) - 6 - specW;
		String names = m.players().size() > 2 || m.group() ? String.join(", ", m.players()) : String.join(" vs ", m.players());
		Theme.text(g, font, Theme.fit(font, names, textW), x + 32, y + 6, Theme.TEXT);
		String sub = m.game().name() + (m.game() == Games.BATTLESHIP && m.players().size() > 2 ? " 2v2" : "") + (m.started() ? "" : "  ·  starting");
		Theme.text(g, font, Theme.fit(font, sub, textW), x + 32, y + 17, Theme.TEXT_FAINT);
		if (!specs.isEmpty()) Theme.text(g, font, specs, bx - specW, y + h / 2 - 4, Theme.TEXT_DIM);
		if (!inClip) return;
		String label = watching ? "Open" : "Watch";
		button(g, "spec:watch:" + m.id(), label, bx, by, bw, 16, watching ? UiScreen.Style.SUCCESS : UiScreen.Style.PRIMARY, m.watchable() || watching,
				() -> state.spectate(m.id()));
		if (!m.watchable() && isHovered(bx, by, bw, 16)) hoverHint = "This match can't be watched";
	}

	/** Tiny icon for a game card. */
	private void drawGameIcon(Gfx g, MiniGame game, int cx, int cy, int radius) {
		drawGameIcon(g, game, cx, cy, radius, true);
	}

	/** Tiny icon for a game; disc false leaves out the round backing (for slot tiles). */
	private void drawGameIcon(Gfx g, MiniGame game, int cx, int cy, int radius, boolean disc) {
		if (disc) Theme.dot(g, cx, cy, radius, Theme.lerp(Theme.PANEL, game.accent(), 0.25f));
		float k = radius / 9f;
		if (game == Games.TIC_TAC_TOE) {
			Theme.line(g, cx - 4.5f * k, cy - 4.5f * k, cx - 0.5f * k, cy - 0.5f * k, 1, 1.5f, Theme.X_COLOR);
			Theme.line(g, cx - 0.5f * k, cy - 4.5f * k, cx - 4.5f * k, cy - 0.5f * k, 1, 1.5f, Theme.X_COLOR);
			Theme.ring(g, cx + 2.5f * k, cy + 2.5f * k, 2.5f * k, 1, 1.5f, Theme.O_COLOR);
		} else if (game == Games.CONNECT_4) {
			// a 2x2 stack of discs
			int r = Math.max(1, Math.round(2 * k));
			int o = Math.max(2, Math.round(2.5f * k));
			Theme.dot(g, cx - o, cy - o, r, Theme.O_COLOR);
			Theme.dot(g, cx + o, cy - o, r, Theme.X_COLOR);
			Theme.dot(g, cx - o, cy + o, r, Theme.X_COLOR);
			Theme.dot(g, cx + o, cy + o, r, Theme.O_COLOR);
		} else if (game == Games.BATTLESHIP) {
			// a little hull with a hit marker
			int hw = Math.max(6, Math.round(12 * k)), hh = Math.max(3, Math.round(4 * k));
			Theme.roundRect(g, cx - hw / 2, cy - hh / 2 + 1, hw, hh, hh / 2, 0xFF8A93A6);
			Theme.roundRect(g, cx - hw / 4, cy - hh / 2 - Math.max(1, hh / 2), hw / 3, Math.max(2, hh / 2), 1, 0xFF8A93A6);
			Theme.dot(g, cx + hw / 4, cy - 1, Math.max(1, Math.round(1.6f * k)), 0xFFFF5C5C);
		} else if (game == Games.WORDWEAVE) {
			// two small letter tiles, slightly overlapping
			float s = Math.max(7, 9 * k);
			WordweaveScreen.drawTile(g, cx - s * 0.85f, cy - s * 0.7f, s, 'W', false, WordweaveScreen.TILE_EDGE, 1f);
			WordweaveScreen.drawTile(g, cx - s * 0.15f, cy - s * 0.3f, s, 'W', true, WordweaveScreen.TILE_EDGE, 1f);
		} else if (game == Games.CHESS) {
			float s = Math.max(9, 15 * k);
			ChessPieces.draw(g, ChessPosition.KNIGHT, cx - s / 2f, cy - s / 2f, s);
		} else if (game == Games.ROCK_PAPER_SCISSORS) {
			// three tiny "hands" in a triangle, one per choice color
			int r = Math.max(1, Math.round(1.8f * k));
			float d = 3.2f * k;
			Theme.dot(g, cx, Math.round(cy - d), r, RpsScreen.CHOICE_COLORS[0]);
			Theme.dot(g, Math.round(cx - d * 0.87f), Math.round(cy + d * 0.5f), r, RpsScreen.CHOICE_COLORS[1]);
			Theme.dot(g, Math.round(cx + d * 0.87f), Math.round(cy + d * 0.5f), r, RpsScreen.CHOICE_COLORS[2]);
		} else if (game == Games.BLACKJACK) {
			// two small cards, fanned
			int cw = Math.max(5, Math.round(7 * k)), chh = Math.max(7, Math.round(10 * k));
			Theme.beginBatch();
			Theme.card(g, cx - cw + 1, cy - chh / 2 - 1, cw, chh, 2, 0xFFF7F6F1, 0xFFB9BEC8);
			Theme.dot(g, cx - cw / 2 + 1, cy - 1, Math.max(1, Math.round(1.5f * k)), 0xFF1E2128);
			Theme.card(g, cx - 1, cy - chh / 2 + 1, cw, chh, 2, 0xFFF7F6F1, 0xFFB9BEC8);
			Theme.dot(g, cx + cw / 2 - 1, cy + 1, Math.max(1, Math.round(1.5f * k)), 0xFFD63B45);
			Theme.endBatch(g);
		} else if (game == Games.UPDRAFT) {
			UpdraftScreen.drawGlider(g, cx + 0.5f, cy + 0.5f, Math.max(8, 13 * k), -0.25f);
		} else if (game == Games.COLORBURST) {
			// a small dark card with the four-colour burst
			int cw = Math.max(7, Math.round(10 * k)), chh = Math.max(10, Math.round(14 * k));
			Theme.card(g, cx - cw / 2, cy - chh / 2, cw, chh, 2, 0xFF1A1D26, 0xFF5A6172);
			ColorCards.burstGui(g, cx, cy, Math.max(3, 4.2f * k));
		} else if (game == Games.SNAKE) {
			SnakeScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(13 * k)));
		} else if (game == Games.MINES) {
			MinesScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(14 * k)));
		} else if (game == Games.PLINKO) {
			PlinkoScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(14 * k)));
		} else if (game == Games.SCRATCH) {
			ScratchScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.HILO) {
			HiLoScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.WHEEL) {
			WheelScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.TRIO) {
			TrioScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.SLOTS) {
			SlotsScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.ROULETTE) {
			RouletteScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.HOLDEM) {
			HoldemScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(15 * k)));
		} else if (game == Games.COINFLIP) {
			Coin.drawIcon(g, font, cx, cy, Math.max(8, Math.round(14 * k)));
		} else {
			Theme.textCentered(g, font, game.name().substring(0, 1), cx, cy - 4, Theme.TEXT);
		}
	}

	private void drawOfflineBody(Gfx g, RelayConnection.Status status, int cx) {
		int cy = py + 40 + (ph - 40) / 2;
		if (status == RelayConnection.Status.CONNECTING) {
			// spinner
			float a = (MinigamesClient.now() % 900) / 900f;
			for (int i = 0; i < 8; i++) {
				double ang = 2 * Math.PI * (i / 8.0 + a);
				float fade = 0.2f + 0.8f * (i / 7f);
				Theme.dot(g, cx + (int) Math.round(Math.cos(ang) * 10), cy - 14 + (int) Math.round(Math.sin(ang) * 10), 2,
						Theme.lerp(Theme.PANEL, Theme.ACCENT_HOVER, fade));
			}
			Theme.textCentered(g, font, "Connecting to the relay...", cx, cy + 6, Theme.TEXT_DIM);
			Theme.textCentered(g, font, MinigamesClient.config().relay, cx, cy + 18, Theme.TEXT_FAINT);
			return;
		}
		Theme.dot(g, cx, cy - 18, 12, Theme.errorFill());
		Theme.textCentered(g, font, "!", cx, cy - 22, Theme.RED);
		Theme.textCentered(g, font, "Can't reach the relay", cx, cy, Theme.TEXT);
		String err = MinigamesClient.connection().lastError();
		Theme.textCentered(g, font, Theme.fit(font, err.isEmpty() ? "Retrying shortly" : err, Math.min(pw - 40, 2 * Math.min(cx - px, px + pw - cx) - 16)), cx, cy + 12, Theme.TEXT_DIM);
		button(g, "retry", "Retry now", cx - 31, cy + 30, 62, 18, UiScreen.Style.PRIMARY, true, MinigamesClient::reconnect);
	}

	// ----- header tabs -----

	/** Draws the Play / Scoreboard / Settings segmented control and returns its width. */
	private static final String[] TABS = {"Play", "Casino", "Watch", "Scores", "Chat", "Music", "Settings"};
	private static final int CHAT_TAB = 4;

	private int currentTab() {
		return settings ? SETTINGS_TAB : chatTab ? CHAT_TAB : musicTab ? MUSIC_TAB : scoreboard ? 3 : watch ? 2 : casinoTab ? 1 : 0;
	}

	/** The experimental layout's top tabs, and which of the seven views each one opens. */
	private static final String[] EXP_TABS = {"Play", "Casino", "Chat", "Music"};
	private static final int[] EXP_TAB_IDS = {0, 1, CHAT_TAB, MUSIC_TAB};

	private static boolean exp() {
		return MinigamesClient.config().experimentalUi;
	}

	/** Where a view sits in the top tab bar (-1: Settings in the experimental layout, which has the gear instead). */
	private static int tabPos(int tab) {
		if (!exp()) return tab;
		return switch (tab) {
			case 1 -> 1;
			case CHAT_TAB -> 2;
			case MUSIC_TAB -> 3;
			case SETTINGS_TAB -> -1;
			default -> 0; // Play, Watch and Scores all live in Play
		};
	}

	private int drawTabs(Gfx g, int x, int y) {
		boolean exp = exp();
		String[] TABS = exp ? EXP_TABS : MenuScreen.TABS;
		int h = 16;
		int[] w = new int[TABS.length], sx = new int[TABS.length];
		int total = 4;
		// tighten the tabs when the panel is narrow: leave room for a short status pill on the right
		int textSum = 0;
		for (String s : TABS) textSum += font.width(s);
		// at least a dot-only status pill on the right (and the gear, Admin and Schematics in the experimental layout)
		int room = px + pw - 6 - (exp ? 150 : 30) - x;
		int pad = Math.max(6, Math.min(16, (room - 4 - textSum) / TABS.length));
		for (int i = 0; i < TABS.length; i++) {
			w[i] = font.width(TABS[i]) + pad;
			sx[i] = x + 2 + (total - 4);
			total += w[i];
		}
		int open = tabPos(currentTab());
		tabAnim = Math.max(0, Math.min(TABS.length - 1, tabAnim));
		if (open >= 0) tabAnim = Theme.approach(tabAnim, open, dt, 16f);

		Theme.card(g, x, y, total, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		float[] hv = new float[TABS.length];
		for (int i = 0; i < TABS.length; i++) {
			hv[i] = hoverAnim("tab:" + i, isHovered(sx[i], y, w[i], h));
			// hover glow behind tabs that aren't selected
			if (i != open && hv[i] > 0.01f) Theme.roundRect(g, sx[i], y + 2, w[i], h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv[i]));
		}

		// sliding accent pill, between the two tabs it's travelling between
		int a = Math.max(0, Math.min(TABS.length - 1, (int) Math.floor(tabAnim)));
		int b = Math.min(TABS.length - 1, a + 1);
		float t = tabAnim - a;
		float pillX = sx[a] + (sx[b] - sx[a]) * t;
		float pillW = w[a] + (w[b] - w[a]) * t;
		if (open >= 0) {
			int pillColor = Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv[open]);
			Theme.roundRect(g, Math.round(pillX), y + 2, Math.round(pillW), h - 4, (h - 4) / 2, pillColor);
		}

		for (int i = 0; i < TABS.length; i++) {
			float near = open < 0 ? 0 : Theme.clamp(1 - Math.abs(tabAnim - i));
			int c = Theme.lerp(Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv[i]), Theme.ON_ACCENT, near);
			Theme.textCentered(g, font, TABS[i], sx[i] + w[i] / 2, y + 4, c);
			final int tab = exp ? EXP_TAB_IDS[i] : i;
			clickable(sx[i], y, w[i], h, () -> openTab(tab));
		}
		// unread chat messages: a small badge on the Chat tab
		int unread = MinigamesClient.state().chat().unread();
		int CHAT_TAB = tabPos(MenuScreen.CHAT_TAB);
		if (unread > 0 && open != CHAT_TAB) {
			String n = unread > 99 ? "99+" : String.valueOf(unread);
			int bw = Math.max(9, font.width(n) + 5);
			int bx = sx[CHAT_TAB] + w[CHAT_TAB] - bw + 3, by = y - 4;
			Theme.card(g, bx, by, bw, 9, 4, Theme.RED, Theme.PANEL);
			Theme.textCentered(g, font, n, bx + bw / 2 + 1, by + 1, 0xFFFFFFFF);
		}
		return total;
	}

	private String pendingDm;

	/** Opens on the Chat tab with "/msg name " typed (from a profile card). Call before the screen is shown. */
	public void openDm(String name) {
		casinoTab = watch = scoreboard = musicTab = false;
		chatTab = true;
		tabAnim = tabPos(CHAT_TAB);
		pendingDm = name;
	}

	/** Opens a tab right away (0 Play, 1 Casino, 2 Watch, 3 Scores, 4 Chat, 5 Music, 6 Settings). Used by the screenshot check. */
	public void showTab(int tab) {
		openTab(tab);
		if (tabPos(tab) >= 0) tabAnim = tabPos(tab);
	}

	private void openTab(int tab) {
		casinoTab = tab == 1;
		watch = tab == 2;
		scoreboard = tab == 3;
		chatTab = tab == CHAT_TAB;
		musicTab = tab == MUSIC_TAB;
		setSettings(tab == SETTINGS_TAB);
		if (musicTab && MinigamesClient.connection().status() == RelayConnection.Status.ONLINE) focusMusicBox();
		if (casinoTab) MinigamesClient.state().wallet().request();
		if (chatTab) chatPanel.focusInput();
		if (watch && MinigamesClient.connection().status() == RelayConnection.Status.ONLINE) MinigamesClient.state().requestGames();
	}

	// ----- scoreboard view -----

	private void drawScoreboard(Gfx g) {
		int x = px + 16, w = pw - 32;
		int y = py + 50;

		// overall summary card
		Stats.Opponent all = Stats.overall();
		int cardH = 40;
		Theme.card(g, x, y, w, cardH, 10, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.text(g, font, "ALL TIME", x + 12, y + 7, Theme.TEXT_FAINT);
		int nx = x + 12;
		nx = drawBigStat(g, nx, y + 19, all.wins, "W", Theme.GREEN);
		nx = drawBigStat(g, nx + 12, y + 19, all.losses, "L", Theme.RED);
		drawBigStat(g, nx + 12, y + 19, all.draws, "D", Theme.AMBER);

		String pct = all.total() == 0 ? "-" : Math.round(all.winRate() * 100) + "%";
		float big = 1.5f;
		int pctW = Math.round(font.width(pct) * big);
		Theme.textScaled(g, font, pct, x + w - 12 - pctW, y + 9, big, Theme.TEXT);
		String sub = all.total() + (all.total() == 1 ? " game" : " games") + "  ·  win rate";
		Theme.text(g, font, sub, x + w - 12 - font.width(sub), y + 25, Theme.TEXT_FAINT);
		drawRateBar(g, x + 10, y + cardH - 4, w - 20, 2, all);

		// per-opponent list, or the relay's leaderboards
		Theme.text(g, font, boardLeaderboard ? "LEADERBOARD" : "BY OPPONENT", x, y + cardH + 8, Theme.TEXT_FAINT);
		drawBoardToggle(g, x + w, y + cardH + 4);
		int listY = y + cardH + 22, listH = py + ph - 12 - listY;
		if (boardLeaderboard) {
			leaderboardView.draw(g, font, x, listY, w, listH);
			return;
		}
		List<Stats.Opponent> rows = Stats.opponents();
		if (rows.isEmpty()) {
			Theme.card(g, x, listY, w, 54, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.textCentered(g, font, "No games yet.", x + w / 2, listY + 15, Theme.TEXT_DIM);
			Theme.textCentered(g, font, "Invite a friend to start your record.", x + w / 2, listY + 29, Theme.TEXT_FAINT);
			return;
		}

		int rowH = 30, gap = 4;
		int contentH = rows.size() * (rowH + gap) - gap;
		float maxScroll = Math.max(0, contentH - listH);
		boardScrollTarget = Math.max(0, Math.min(maxScroll, boardScrollTarget));
		boardScroll = Theme.approach(boardScroll, boardScrollTarget, dt, 20f);
		int rowW = maxScroll > 0 ? w - 8 : w;

		g.enableScissor(x, listY, x + rowW, listY + listH);
		int ry = listY - Math.round(boardScroll);
		for (Stats.Opponent o : rows) {
			if (ry + rowH >= listY && ry <= listY + listH) drawScoreRow(g, o, x, ry, rowW, rowH, listY, listH);
			ry += rowH + gap;
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int thumbH = Math.max(16, Math.round(listH * (listH / (float) contentH)));
			int thumbY = listY + Math.round((listH - thumbH) * (boardScroll / maxScroll));
			Theme.roundRect(g, x + w - 3, thumbY, 3, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	/** "Opponents | Leaderboard" switch at the right end of the scoreboard's list heading (right edge at x). */
	private void drawBoardToggle(Gfx g, int right, int y) {
		String[] labels = {"Opponents", "Leaderboard"};
		int h = 14;
		int[] sw = {font.width(labels[0]) + 14, font.width(labels[1]) + 14};
		int w = sw[0] + sw[1] + 4;
		int x = right - w;
		boardAnim = Theme.approach(boardAnim, boardLeaderboard ? 1 : 0, dt, 16f);
		Theme.beginBatch();
		Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		float pillX = x + 2 + sw[0] * boardAnim;
		float pillW = sw[0] + (sw[1] - sw[0]) * boardAnim;
		Theme.roundRect(g, Math.round(pillX), y + 2, Math.round(pillW), h - 4, (h - 4) / 2,
				Theme.lerp(Theme.ACCENT, Theme.lerp(LeaderboardView.accent(), 0xFF000000, 0.3f), boardAnim));
		Theme.endBatch(g);
		int sx = x + 2;
		for (int i = 0; i < 2; i++) {
			float near = Theme.clamp(1 - Math.abs(boardAnim - i));
			boolean hov = isHovered(sx, y, sw[i], h);
			Theme.textCentered(g, font, labels[i], sx + sw[i] / 2, y + 3, Theme.lerp(hov ? Theme.TEXT : Theme.TEXT_DIM, Theme.ON_ACCENT, near));
			final boolean up = i == 1;
			clickable(sx, y, sw[i], h, () -> {
				boardLeaderboard = up;
				if (!up) leaderboardView.close();
			});
			sx += sw[i];
		}
	}

	/** Draws a large number followed by a small letter, returns the x after it. */
	private int drawBigStat(Gfx g, int x, int y, int value, String letter, int color) {
		String n = String.valueOf(value);
		float s = 1.5f;
		Theme.textScaled(g, font, n, x, y - 4, s, color);
		int after = x + Math.round(font.width(n) * s) + 2;
		Theme.text(g, font, letter, after, y, Theme.lerp(color, Theme.TEXT_FAINT, 0.4f));
		return after + font.width(letter);
	}

	/** Thin bar: green share = wins / all games. */
	private void drawRateBar(Gfx g, int x, int y, int w, int h, Stats.Opponent o) {
		Theme.roundRect(g, x, y, w, h, h / 2, Theme.TRACK);
		if (o.total() == 0) return;
		int gw = Math.round(w * o.winRate());
		if (gw > 0) Theme.roundRect(g, x, y, gw, h, h / 2, Theme.GREEN);
	}

	private void drawScoreRow(Gfx g, Stats.Opponent o, int x, int y, int w, int h, int clipY, int clipH) {
		boolean inClip = mouseY >= clipY && mouseY < clipY + clipH;
		float hv = hoverAnim("score:" + o.name.toLowerCase(), inClip && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
				Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv));

		String name = o.name.isEmpty() ? "?" : o.name;
		int color = AVATAR_COLORS[Math.floorMod(name.toLowerCase().hashCode(), AVATAR_COLORS.length)];
		Theme.dot(g, x + 15, y + h / 2, 9, color);
		Theme.textCentered(g, font, name.substring(0, 1).toUpperCase(), x + 15, y + h / 2 - 4, 0xFFFFFFFF);

		// right side, laid out from the right edge inwards
		String pct = Math.round(o.winRate() * 100) + "%";
		int pctX = x + w - 8 - font.width("100%");
		Theme.text(g, font, pct, x + w - 8 - font.width(pct), y + h / 2 - 4, Theme.TEXT);
		int barW = 46;
		int barX = pctX - 6 - barW;
		drawRateBar(g, barX, y + h / 2 - 1, barW, 3, o);

		int colW = 30;
		int dx = barX - 10 - colW;
		int lx = dx - colW;
		int wx = lx - colW;
		drawCount(g, wx, y, h, o.wins, "W", Theme.GREEN);
		drawCount(g, lx, y, h, o.losses, "L", Theme.RED);
		drawCount(g, dx, y, h, o.draws, "D", Theme.AMBER);

		int nameW = wx - (x + 30) - 6;
		Theme.text(g, font, Theme.fit(font, name, nameW), x + 30, y + 6, Theme.TEXT);
		Theme.text(g, font, Theme.fit(font, subLine(o), nameW), x + 30, y + 17, Theme.TEXT_FAINT);
	}

	/** "2h ago  ·  TTT 3-1  C4 1-0" : last played plus a per-game breakdown. */
	private static String subLine(Stats.Opponent o) {
		StringBuilder sb = new StringBuilder(Stats.ago(o.lastPlayed));
		boolean first = true;
		for (MiniGame game : Games.all()) {
			Stats.Record r = o.games.get(game.id());
			if (r == null || r.wins + r.losses + r.draws == 0) continue;
			sb.append(first ? "  ·  " : "  ");
			first = false;
			sb.append(shortName(game)).append(' ').append(r.wins).append('-').append(r.losses);
			if (r.draws > 0) sb.append('-').append(r.draws);
		}
		return sb.toString();
	}

	private static String shortName(MiniGame game) {
		if (game == Games.TIC_TAC_TOE) return "TTT";
		if (game == Games.CONNECT_4) return "C4";
		if (game == Games.ROCK_PAPER_SCISSORS) return "RPS";
		if (game == Games.BATTLESHIP) return "BS";
		if (game == Games.CHESS) return "CH";
		if (game == Games.WORDWEAVE) return "WW";
		if (game == Games.BLACKJACK) return "BJ";
		if (game == Games.UPDRAFT) return "UD";
		if (game == Games.COLORBURST) return "CB";
		if (game == Games.SNAKE) return "SN";
		if (game == Games.MINES) return "MI";
		if (game == Games.PLINKO) return "PL";
		if (game == Games.SCRATCH) return "SC";
		if (game == Games.HILO) return "HL";
		if (game == Games.WHEEL) return "PW";
		if (game == Games.TRIO) return "TP";
		if (game == Games.SLOTS) return "SL";
		if (game == Games.ROULETTE) return "RO";
		if (game == Games.HOLDEM) return "TH";
		if (game == Games.COINFLIP) return "CF";
		return game.name();
	}

	private void drawCount(Gfx g, int x, int y, int h, int value, String letter, int color) {
		String n = String.valueOf(value);
		Theme.text(g, font, n, x, y + h / 2 - 4, color);
		Theme.text(g, font, letter, x + font.width(n) + 2, y + h / 2 - 4, Theme.lerp(color, Theme.TEXT_FAINT, 0.5f));
	}

	// ----- settings view -----

	private void drawSettings(Gfx g) {
		MinigamesConfig cfg = MinigamesClient.config();
		int colW = settingsColW();

		// left column: general
		int fx = px + 16, fw = colW;
		Theme.text(g, font, "GENERAL", fx, py + 52, Theme.TEXT_FAINT);

		// updates
		int uy = py + 66;
		uy += drawUpdatesBlock(g, cfg, fx, uy, fw);
		uy += drawExperimentalToggle(g, cfg, fx, uy, fw);
		// the James Modes go here when they fit, otherwise at the top of the right column
		boolean jamesLeft = uy + 66 <= py + ph - 8;
		if (jamesLeft) drawJamesToggles(g, cfg, fx, uy, fw);

		// divider
		int dx = fx + colW + 7;
		g.fill(dx, py + 52, dx + 1, py + ph - 14, Theme.PANEL_EDGE);

		// right column: while a game is open
		int rx = dx + 7, rw = px + pw - 16 - rx;
		Theme.text(g, font, "WHILE A GAME IS OPEN", rx, py + 52, Theme.TEXT_FAINT);
		// one-line descriptions here (the full text shows on hover); the column scrolls, with the chat
		// options below the game ones
		int top = py + 66, bottom = py + ph - 10;
		settingsClipTop = top - 4;
		settingsClipBottom = bottom;
		g.enableScissor(rx - 6, top - 4, rx + rw + 6, bottom);
		int y = top - Math.round(settingsScroll);
		if (!jamesLeft) y += drawJamesToggles(g, cfg, rx, y, rw);
		y += drawGameOptions(g, cfg, rx, y, rw);
		y += drawChatOptions(g, cfg, rx, y, rw);
		y += drawSounds(g, cfg, rx, y, rw);
		y += drawMusicSettings(g, cfg, rx, y, rw);
		y += drawThemes(g, cfg, rx, y, rw);
		g.disableScissor();
		clipSliders(settingsClipTop, settingsClipBottom);
		placeHexBox();
		settingsClipTop = Integer.MIN_VALUE;
		settingsClipBottom = Integer.MAX_VALUE;

		// scroll range and a slim scrollbar
		int contentH = y + Math.round(settingsScroll) - top;
		float maxScroll = Math.max(0, contentH - (bottom - top));
		settingsScrollTarget = Math.max(0, Math.min(maxScroll, settingsScrollTarget));
		settingsScroll = Theme.approach(settingsScroll, settingsScrollTarget, dt, 20f);
		if (maxScroll > 0) {
			int viewH = bottom - top;
			int thumbH = Math.max(16, Math.round(viewH * (viewH / (float) contentH)));
			int thumbY = top + Math.round((viewH - thumbH) * (settingsScroll / maxScroll));
			Theme.roundRect(g, px + pw - 9, thumbY, 2, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	/** "Check for updates" and the version line with its Check now / Update / Restart button. Returns the height. */
	private int drawUpdatesBlock(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		int y = y0;
		y += drawToggle(g, "updates", "Check for updates at launch", "Looks for new versions on GitHub and asks before installing one.",
				cfg.checkUpdates, x, y, w, 1, true, () -> cfg.checkUpdates = !cfg.checkUpdates);
		String st = "v" + Updater.currentVersion() + " (" + dev.minigames.mc.Mc.BUILD + "): " + Updater.status();
		// one button: Restart now once downloaded, Update while one is available, otherwise Check now
		Updater.Phase phase = Updater.phase();
		String bl;
		UiScreen.Style bs;
		Runnable act;
		if (phase == Updater.Phase.READY) {
			bl = Updater.canRelaunch() ? "Restart now" : "Close to update";
			bs = UiScreen.Style.SUCCESS;
			act = Updater::restartNow;
		} else if (phase != Updater.Phase.NONE) {
			bl = "Update";
			bs = UiScreen.Style.PRIMARY;
			act = () -> dev.minigames.mc.Mc.setScreen(new UpdatePromptScreen(this));
		} else {
			bl = "Check now";
			bs = UiScreen.Style.SECONDARY;
			act = Updater::checkNow;
		}
		int cbw = font.width(bl) + 12;
		Theme.text(g, font, Theme.fit(font, st, w - cbw - 6), x, y + 3, Theme.TEXT_FAINT);
		if (font.width(st) > w - cbw - 6 && isHovered(x, y, w - cbw - 6, 14)) hoverHint = st;
		button(g, "checknow", bl, x + w - cbw, y, cbw, 14, bs, true, act);
		if (phase == Updater.Phase.READY && isHovered(x + w - cbw, y, cbw, 14)) {
			hoverHint = "Minecraft will close. Open it again from your launcher to finish.";
		}
		return y + 20 - y0;
	}

	/** The switch between the original layout and the experimental one. Returns the height. */
	private int drawExperimentalToggle(Gfx g, MinigamesConfig cfg, int x, int y, int w) {
		return drawToggle(g, "expui", "Experimental UI", "A tidier menu: fewer tabs, a music bar, sections in Settings. Switch back any time.",
				cfg.experimentalUi, x, y, w, 1, true, () -> {
					cfg.experimentalUi = !cfg.experimentalUi;
					tabAnim = Math.max(0, tabPos(currentTab()));
					MinigamesClient.runLater(0, () -> resize(width, height)); // lay the menu out again
				});
	}

	/** One on/off row: title, a short description and an animated switch. Returns the row's height. */
	/** The "while a game is open" switches and the pinned view's corner and size. Returns the height. */
	private int drawGameOptions(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		int y = y0;
		y += drawToggle(g, "move", "Move while playing", "Walk, jump, sneak and sprint with a game open. Some anti-cheats flag this.",
				cfg.moveWhilePlaying, x, y, w, 1, true, () -> cfg.moveWhilePlaying = !cfg.moveWhilePlaying);
		y += drawToggle(g, "attack", "Attack and use outside the board", "Left-click outside the panel to swing or mine, right-click to use your item.",
				cfg.attackOutside, x, y, w, 1, true, () -> cfg.attackOutside = !cfg.attackOutside);
		y += drawToggle(g, "clear", "See the world clearly", "A lighter backdrop behind game screens.",
				cfg.clearBackdrop, x, y, w, 1, true, () -> cfg.clearBackdrop = !cfg.clearBackdrop);
		y += drawToggle(g, "keyhints", "Show keyboard shortcuts", "Space, H, S and the like on the buttons they press (Space spins, deals or plays again).",
				cfg.keyHints, x, y, w, 1, true, () -> cfg.keyHints = !cfg.keyHints);
		y += drawToggle(g, "pin", "Pin the game over the world", "Esc leaves a small live view; " + MinigamesClient.focusKeyName() + " opens it.",
				cfg.pinnedOverlay, x, y, w, 1, true, () -> cfg.pinnedOverlay = !cfg.pinnedOverlay);
		y += drawToggle(g, "automin", "Minimize after my move", "Off: the board stays open until you press " + MinigamesClient.focusKeyName() + " or Esc.",
				cfg.autoMinimize, x, y, w, 1, cfg.pinnedOverlay, () -> cfg.autoMinimize = !cfg.autoMinimize);
		// where and how big the pinned view is
		int half = (w - 4) / 2;
		String corner = Overlay.CORNERS[Math.floorMod(cfg.pinCorner, Overlay.CORNERS.length)];
		String size = Overlay.SIZES[Math.floorMod(cfg.pinSize, Overlay.SIZES.length)];
		boolean pinRowShown = mouseY >= settingsClipTop && mouseY < settingsClipBottom;
		button(g, "pincorner", Theme.fit(font, corner, half - 10), x, y, half, 16, UiScreen.Style.SECONDARY, cfg.pinnedOverlay && pinRowShown, () -> {
			cfg.pinCorner = Math.floorMod(cfg.pinCorner + 1, Overlay.CORNERS.length);
			cfg.save();
		});
		button(g, "pinsize", Theme.fit(font, size, half - 10), x + w - half, y, half, 16, UiScreen.Style.SECONDARY, cfg.pinnedOverlay && pinRowShown, () -> {
			cfg.pinSize = Math.floorMod(cfg.pinSize + 1, Overlay.SIZES.length);
			cfg.save();
		});
		y += 22;
		if (dev.minigames.TweakerooCompat.PRESENT) {
			y += drawToggle(g, "tweakeroo", "Tweakeroo while playing", "Periodic and hold attack/use keep running with a game open.",
					cfg.tweakerooCompat, x, y, w, 1, true, () -> cfg.tweakerooCompat = !cfg.tweakerooCompat);
		}

		return y - y0;
	}

	/** The CHAT switches, with their heading. Returns the height. */
	private int drawChatOptions(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		int y = y0;
		y += 6;
		Theme.text(g, font, "CHAT", x, y, Theme.TEXT_FAINT);
		y += 14;
		y += drawToggle(g, "dnd", "Do Not Disturb", "No pop-ups, and no invite or chat sounds. Invites and messages still wait here. /gtdnd switches it too.",
				cfg.doNotDisturb, x, y, w, 1, true, () -> cfg.doNotDisturb = !cfg.doNotDisturb);
		y += drawToggle(g, "chatmc", "Mirror Gamblin Time chat into Minecraft chat",
				"Gamblin Time messages also show in Minecraft's chat as [GT] Name: text, so both chats show together.",
				cfg.mirrorChat, x, y, w, 1, true, () -> cfg.mirrorChat = !cfg.mirrorChat);
		y += drawToggle(g, "chatstart", "Minecraft chat starts in Gamblin Time",
				"The Server | Gamblin Time switch in Minecraft's chat (T) starts on Gamblin Time. Click it or press Tab to switch.",
				cfg.chatStartMinigames, x, y, w, 1, true, () -> cfg.chatStartMinigames = !cfg.chatStartMinigames);
		y += drawToggle(g, "chatswitch", "Show the Server | Gamblin Time switch",
				"The switch in Minecraft's chat (T). Drag it to move it. Hidden, Tab still switches.",
				cfg.chatSwitchShown, x, y, w, 1, true, () -> cfg.chatSwitchShown = !cfg.chatSwitchShown);
		if (cfg.chatSwitchX >= 0 || cfg.chatSwitchY >= 0) {
			boolean rowShown = mouseY >= settingsClipTop && mouseY < settingsClipBottom;
			int bw = font.width("Put the switch back") + 14;
			button(g, "chatswitchreset", "Put the switch back", x, y, bw, 14, UiScreen.Style.SECONDARY, rowShown, () -> {
				cfg.chatSwitchX = cfg.chatSwitchY = -1;
				cfg.save();
			});
			y += 20;
		}
		y += drawToggle(g, "chatnotify", "Chat notifications", "A pop-up and a sound when a message arrives while the Chat tab isn't open.",
				cfg.chatNotifications, x, y, w, 1, true, () -> cfg.chatNotifications = !cfg.chatNotifications);
		y += drawToggle(g, "playgifs", "Play GIFs", "Off: GIFs show their first frame and don't move.",
				cfg.playGifs, x, y, w, 1, true, () -> cfg.playGifs = !cfg.playGifs);
		y += drawToggle(g, "gifhud", "GIFs on screen", "GIFs sent to Gamblin Time chat play for a few seconds " + (cfg.experimentalUi ? "with the other pop-ups" : "in the top left") + ", so you don't need the menu open.",
				cfg.gifsOnScreen, x, y, w, 1, true, () -> cfg.gifsOnScreen = !cfg.gifsOnScreen);
		return y - y0;
	}

	/** Experimental Settings: the sections on the left, the open one on the right (it scrolls). */
	private static final String[] SECTIONS = {"General", "Games", "Chat", "Sounds", "Music", "Look"};
	private static int settingsSection;

	/** Screenshot check only: open a Settings section of the experimental layout. */
	public static void previewSection(int section) {
		settingsSection = section;
	}

	private void drawSettingsSections(Gfx g) {
		MinigamesConfig cfg = MinigamesClient.config();
		int nx = px + 14, nw = 76, ny = py + 50;
		for (int i = 0; i < SECTIONS.length; i++) {
			int iy = ny + i * 20;
			boolean on = settingsSection == i;
			float hv = hoverAnim("section:" + i, isHovered(nx, iy, nw, 17));
			int fill = on ? Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.35f) : Theme.alpha(Theme.SURFACE_HOVER, hv);
			if (on || hv > 0.01f) Theme.roundRect(g, nx, iy, nw, 17, 5, fill);
			if (on) Theme.roundRect(g, nx + 3, iy + 4, 2, 9, 1, Theme.ACCENT);
			Theme.text(g, font, SECTIONS[i], nx + 10, iy + 5, on ? Theme.TEXT : Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv));
			final int sec = i;
			clickable(nx, iy, nw, 17, () -> {
				if (settingsSection != sec) settingsScroll = settingsScrollTarget = 0;
				settingsSection = sec;
			});
		}
		int dx = nx + nw + 8;
		g.fill(dx, py + 50, dx + 1, py + ph - 10, Theme.PANEL_EDGE);

		int x = dx + 12, w = px + pw - 18 - x;
		int top = py + 50, bottom = py + ph - 8;
		settingsClipTop = top - 4;
		settingsClipBottom = bottom;
		hexShown = false;
		g.enableScissor(x - 6, top - 4, x + w + 6, bottom);
		int y = top - Math.round(settingsScroll);
		switch (settingsSection) {
			case 1 -> {
				Theme.text(g, font, "WHILE A GAME IS OPEN", x, y + 2, Theme.TEXT_FAINT);
				y += 16;
				y += drawGameOptions(g, cfg, x, y, w);
			}
			case 2 -> y += drawChatOptions(g, cfg, x, y - 6, w) - 6;
			case 3 -> y += drawSounds(g, cfg, x, y - 6, w) - 6;
			case 4 -> y += drawMusicSettings(g, cfg, x, y - 6, w) - 6;
			case 5 -> y += drawThemes(g, cfg, x, y - 6, w) - 6;
			default -> {
				Theme.text(g, font, "GENERAL", x, y + 2, Theme.TEXT_FAINT);
				y += 16;
				y += drawUpdatesBlock(g, cfg, x, y, w);
				y += drawExperimentalToggle(g, cfg, x, y, w);
				y += drawJamesToggles(g, cfg, x, y, w);
			}
		}
		g.disableScissor();
		clipSliders(settingsClipTop, settingsClipBottom);
		placeHexBox();
		settingsClipTop = Integer.MIN_VALUE;
		settingsClipBottom = Integer.MAX_VALUE;

		int contentH = y + Math.round(settingsScroll) - top;
		float maxScroll = Math.max(0, contentH - (bottom - top));
		settingsScrollTarget = Math.max(0, Math.min(maxScroll, settingsScrollTarget));
		settingsScroll = Theme.approach(settingsScroll, settingsScrollTarget, dt, 20f);
		if (maxScroll > 0) {
			int viewH = bottom - top;
			int thumbH = Math.max(16, Math.round(viewH * (viewH / (float) contentH)));
			int thumbY = top + Math.round((viewH - thumbH) * (settingsScroll / maxScroll));
			Theme.roundRect(g, px + pw - 9, thumbY, 2, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	/** The two James Modes, which are either/or: turning one on turns the other off. Returns their height. */
	private int drawJamesToggles(Gfx g, MinigamesConfig cfg, int x, int y, int w) {
		// an admin prank shows as on, and switching it off ends the prank
		int h = drawToggle(g, "james", "James Mode", "Turns the world upside down. Controls stay normal. Just for fun.",
				cfg.jamesMode || MinigamesConfig.prankJames(), x, y, w, 1, true, () -> {
					if (MinigamesConfig.endPrank()) return;
					cfg.jamesMode = !cfg.jamesMode;
					if (cfg.jamesMode) cfg.jamesWorse = false;
				});
		h += drawToggle(g, "jamesworse", "James Mode but WORSE", "Upside-down world, inverted mouse and flipped movement. Good luck.",
				cfg.jamesWorse || MinigamesConfig.prankWorse(), x, y + h, w, 1, true, () -> {
					if (MinigamesConfig.endPrank()) return;
					cfg.jamesWorse = !cfg.jamesWorse;
					if (cfg.jamesWorse) cfg.jamesMode = false;
				});
		return h;
	}

	private int drawToggle(Gfx g, String key, String title, String desc, boolean on, int x, int y, int w, int maxLines,
			boolean enabled, Runnable flip) {
		int sw = 24, sh = 12;
		int textW = w - sw - 8;
		List<String> lines = Theme.wrap(font, desc, textW, maxLines);
		int h = 12 + lines.size() * 10 + 6;
		boolean hov = enabled && isHovered(x - 4, y - 3, w + 8, h) && mouseY >= settingsClipTop && mouseY < settingsClipBottom;
		float hv = hoverAnim("toghov:" + key, hov);
		float a = Theme.easeOut(hoverAnim("tog:" + key, on && enabled));
		// shortened description: show the whole thing as a tooltip
		if (hov && lines.size() == maxLines && font.width(desc) > textW * maxLines - 4) hoverHint = desc;
		if (hv > 0.01f) Theme.roundRect(g, x - 4, y - 3, w + 8, h, 6, Theme.alpha(Theme.SURFACE_HOVER, hv));

		Theme.text(g, font, Theme.fit(font, title, textW), x, y, enabled ? Theme.TEXT : Theme.TEXT_FAINT);
		int ly = y + 12;
		for (String line : lines) {
			Theme.text(g, font, line, x, ly, enabled ? Theme.TEXT_FAINT : Theme.alpha(Theme.TEXT_FAINT, 0.6f));
			ly += 10;
		}

		// switch: rounded track that fills with the accent, knob slides across
		int tx = x + w - sw, ty = y;
		int off = Theme.lerp(Theme.TRACK, Theme.lerp(Theme.TRACK, Theme.TEXT, 0.08f), hv);
		int track = Theme.lerp(off, Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv), a);
		Theme.beginBatch();
		Theme.roundRect(g, tx, ty, sw, sh, sh / 2, track);
		int kr = (sh - 4) / 2;
		int kx = tx + 2 + kr + Math.round((sw - sh) * a);
		Theme.dot(g, kx, ty + sh / 2, kr, Theme.lerp(Theme.light() ? 0xFFFFFFFF : 0xFFB8BECC, 0xFFFFFFFF, a));
		Theme.endBatch(g);

		int cy0 = Math.max(y - 3, settingsClipTop), cy1 = Math.min(y - 3 + h, settingsClipBottom);
		if (enabled && cy1 > cy0) clickable(x - 4, cy0, w + 8, cy1 - cy0, () -> {
			flip.run();
			MinigamesClient.config().save();
		});
		return h + 2;
	}

	// ----- SOUNDS -----

	private int drawSounds(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		int y = y0 + 6;
		Theme.text(g, font, "SOUNDS", x, y, Theme.TEXT_FAINT);
		y += 14;
		y += sliderRow(g, "vol", "Volume", cfg.soundVolume == 0 ? "Muted" : cfg.soundVolume + "%", cfg.soundVolume / 100f, null, x, y, w,
				v -> cfg.soundVolume = (int) Math.round(v * 100), () -> {
					cfg.save();
					Sounds.click();
				});
		boolean any = cfg.soundVolume > 0;
		y += compactToggle(g, "snd:click", "UI clicks", "The click when you press a button in Gamblin Time screens.", cfg.soundClicks, x, y, w, any,
				() -> cfg.soundClicks = !cfg.soundClicks);
		y += compactToggle(g, "snd:turn", "Your-turn alert", "A tick when the other player moves, and for draw offers.", cfg.soundTurn, x, y, w, any,
				() -> cfg.soundTurn = !cfg.soundTurn);
		y += compactToggle(g, "snd:chat", "Chat message ping", "A soft ping when a chat message arrives while the Chat tab is closed.", cfg.soundChat, x, y, w,
				any, () -> cfg.soundChat = !cfg.soundChat);
		y += compactToggle(g, "snd:mention", "@mention ding", "A bell when someone writes @" + MinigamesState.myName() + ".", cfg.soundMention, x, y, w, any,
				() -> cfg.soundMention = !cfg.soundMention);
		y += compactToggle(g, "snd:game", "Game sounds", "Cards, pieces and the Snake and Updraft effects.", cfg.soundGame, x, y, w, any,
				() -> cfg.soundGame = !cfg.soundGame);
		y += compactToggle(g, "snd:sting", "Win / lose stings", "A short jingle when a match ends.", cfg.soundWinLose, x, y, w, any,
				() -> cfg.soundWinLose = !cfg.soundWinLose);
		y += compactToggle(g, "snd:invite", "Invite alerts", "A chime when someone challenges you or a match starts.", cfg.soundInvite, x, y, w, any,
				() -> cfg.soundInvite = !cfg.soundInvite);
		return y - y0;
	}

	/** An on/off row without a description line; the description shows on hover. */
	private int compactToggle(Gfx g, String key, String title, String hint, boolean on, int x, int y, int w, boolean enabled, Runnable flip) {
		int h = drawToggle(g, key, title, "", on, x, y, w, 1, enabled, flip);
		if (isHovered(x - 4, y - 3, w + 8, h - 2) && mouseY >= settingsClipTop && mouseY < settingsClipBottom) hoverHint = hint;
		return h - 2;
	}

	/** Title and value on one line, the slider under them. Returns the row height. */
	private int sliderRow(Gfx g, String key, String title, String value, float v, int[] gradient, int x, int y, int w,
			java.util.function.DoubleConsumer set, Runnable done) {
		Theme.text(g, font, title, x, y, Theme.TEXT);
		Theme.text(g, font, value, x + w - font.width(value), y, Theme.TEXT_DIM);
		slider(g, key, x + 3, y + 13, w - 6, v, gradient, true, set, done);
		return 26;
	}

	// ----- THEMES -----

	private EditBox hexBox;
	/** Which Custom color the editor changes: 0 accent, 1 background, 2 text. */
	private static int editTarget;
	/** The edited color as hue/saturation/brightness (kept so hue survives a grey). */
	private float editH, editS, editB;
	private int hsbLoadedFor = -1;
	private boolean syncingHex;
	private int hexX, hexY, hexW;
	private boolean hexShown;
	/** Menu size while its slider is dragged; applied when let go (it re-lays the menu out). */
	private int pendingScale = -1;

	private static final String[] EDIT_TARGETS = {"Accent", "Background", "Text"};

	private static int customColor(MinigamesConfig cfg, int target) {
		String hex = target == 0 ? cfg.customAccent : target == 1 ? cfg.customBackground : cfg.customText;
		Integer c = ThemePreset.parseHex(hex);
		return c != null ? c : 0xFF808080;
	}

	private static void setCustomColor(MinigamesConfig cfg, int target, int color) {
		String hex = ThemePreset.toHex(color);
		if (target == 0) cfg.customAccent = hex;
		else if (target == 1) cfg.customBackground = hex;
		else cfg.customText = hex;
		Theme.applyConfig(cfg);
	}

	private void loadHsb(MinigamesConfig cfg) {
		float[] hsb = ThemePreset.toHsb(customColor(cfg, editTarget));
		editH = hsb[0];
		editS = hsb[1];
		editB = hsb[2];
		hsbLoadedFor = editTarget;
		syncHex(cfg);
	}

	private void syncHex(MinigamesConfig cfg) {
		if (hexBox == null) return;
		syncingHex = true;
		hexBox.setValue(ThemePreset.toHex(customColor(cfg, editTarget)));
		syncingHex = false;
	}

	private void hexTyped(String v) {
		if (syncingHex) return;
		Integer c = ThemePreset.parseHex(v);
		if (c == null) return;
		MinigamesConfig cfg = MinigamesClient.config();
		setCustomColor(cfg, editTarget, c);
		float[] hsb = ThemePreset.toHsb(c);
		editH = hsb[0];
		editS = hsb[1];
		editB = hsb[2];
		cfg.save();
	}

	private void hsbChanged(MinigamesConfig cfg) {
		setCustomColor(cfg, editTarget, ThemePreset.fromHsb(editH, editS, editB));
		syncHex(cfg);
	}

	private void pickTheme(MinigamesConfig cfg, String id) {
		if (ThemePreset.CUSTOM.equals(id) && !ThemePreset.CUSTOM.equals(cfg.theme)) cfg.customBase = cfg.theme; // "Reset to" that one
		cfg.theme = id;
		Theme.applyConfig(cfg);
		cfg.save();
		hsbLoadedFor = -1;
	}

	private int drawThemes(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		int y = y0 + 6;
		Theme.text(g, font, "THEMES", x, y, Theme.TEXT_FAINT);
		y += 14;
		List<ThemePreset> all = new ArrayList<>(ThemePreset.PRESETS);
		all.add(cfg.customPreset());
		int cols = 3, gap = 4;
		int cw = (w - gap * (cols - 1)) / cols, ch = 32;
		boolean inClip = mouseY >= settingsClipTop && mouseY < settingsClipBottom;
		// swatch cards: one element for all their shapes
		Theme.beginBatch();
		for (int i = 0; i < all.size(); i++) {
			ThemePreset p = all.get(i);
			int sx = x + (i % cols) * (cw + gap), sy = y + (i / cols) * (ch + gap);
			boolean sel = p.id().equalsIgnoreCase(cfg.theme);
			boolean hov = inClip && isHovered(sx, sy, cw, ch);
			if (sel) Theme.card(g, sx - 2, sy - 2, cw + 4, ch + 4, 8, Theme.ACCENT, Theme.ACCENT);
			Theme.card(g, sx, sy, cw, ch, 6, p.panel(), hov ? p.edgeHover() : p.panelEdge());
			// mini preview: a row with a title bar and an accent pill, and the two player colors
			Theme.roundRect(g, sx + 4, sy + 4, cw - 8, 10, 3, p.surface());
			Theme.roundRect(g, sx + 7, sy + 8, Math.max(6, (cw - 8) / 3), 2, 1, p.text());
			Theme.roundRect(g, sx + cw - 18, sy + 6, 11, 6, 3, p.accent());
			Theme.dot(g, sx + cw - 9, sy + ch - 7, 2, p.oColor());
			Theme.dot(g, sx + cw - 15, sy + ch - 7, 2, p.xColor());
		}
		Theme.endBatch(g);
		for (int i = 0; i < all.size(); i++) {
			ThemePreset p = all.get(i);
			int sx = x + (i % cols) * (cw + gap), sy = y + (i / cols) * (ch + gap);
			Theme.text(g, font, Theme.fit(font, p.name(), cw - 24), sx + 5, sy + ch - 11, p.text());
			String id = p.id();
			int cy0 = Math.max(sy, settingsClipTop), cy1 = Math.min(sy + ch, settingsClipBottom);
			if (cy1 > cy0) clickable(sx, cy0, cw, cy1 - cy0, () -> pickTheme(cfg, id));
			if (inClip && isHovered(sx, sy, cw, ch)) hoverHint = ThemePreset.CUSTOM.equals(id) ? "Your own colors (editor below)" : p.name();
		}
		y += ((all.size() + cols - 1) / cols) * (ch + gap) + 4;

		hexShown = false;
		if (ThemePreset.CUSTOM.equals(cfg.theme)) y += drawCustomEditor(g, cfg, x, y, w);

		y += sliderRow(g, "opacity", "Panel opacity", cfg.panelOpacity + "%", (cfg.panelOpacity - 40) / 60f, null, x, y, w, v -> {
			cfg.panelOpacity = 40 + (int) Math.round(v * 60);
			Theme.applyConfig(cfg);
		}, cfg::save);
		y += sliderRow(g, "corners", "Corner roundness", cfg.cornerRadius == 0 ? "Square" : String.valueOf(cfg.cornerRadius), cfg.cornerRadius / 12f, null,
				x, y, w, v -> {
					cfg.cornerRadius = (int) Math.round(v * 12);
					Theme.applyConfig(cfg);
				}, cfg::save);
		int shownScale = pendingScale > 0 ? pendingScale : cfg.menuScale;
		y += sliderRow(g, "menuscale", "Menu size", shownScale + "%", (shownScale - 90) / 35f, null, x, y, w,
				v -> pendingScale = 90 + (int) Math.round(v * 35), () -> {
					if (pendingScale > 0 && pendingScale != cfg.menuScale) {
						cfg.menuScale = pendingScale;
						cfg.save();
						pendingScale = -1;
						MinigamesClient.runLater(0, () -> resize(width, height)); // lay the menu out again at the new size
					}
					pendingScale = -1;
				});
		if (inClip && isHovered(x, y - 26, w, 24)) hoverHint = "Size of this menu only (games keep their size). Applies when you let go.";
		return y - y0;
	}

	private int drawCustomEditor(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		if (hsbLoadedFor != editTarget) loadHsb(cfg);
		boolean inClip = mouseY >= settingsClipTop && mouseY < settingsClipBottom;
		int y = y0;
		Theme.card(g, x - 2, y - 2, w + 4, 130, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		y += 4;
		// which color: Accent | Background | Text
		int segW = (w - 8) / 3;
		for (int i = 0; i < 3; i++) {
			final int t = i;
			button(g, "edit:" + i, EDIT_TARGETS[i], x + 2 + i * (segW + 2), y, segW, 14, editTarget == i ? UiScreen.Style.PRIMARY : UiScreen.Style.GHOST,
					inClip, () -> {
						editTarget = t;
						loadHsb(cfg);
					});
		}
		y += 20;
		// chip, hex box, reset
		int color = customColor(cfg, editTarget);
		Theme.card(g, x + 2, y, 16, 16, 4, color, Theme.EDGE_HOVER);
		hexX = x + 22;
		hexY = y;
		hexW = 62;
		hexShown = true;
		Theme.card(g, hexX, y, hexW, 16, 6, Theme.PANEL, hexBox != null && hexBox.isFocused() ? Theme.ACCENT : Theme.SURFACE_EDGE);
		int hx = hexX, hy = y;
		if (inClip) clickable(hexX, y, hexW, 16, () -> {
			if (hexBox != null) {
				hexBox.setFocused(true);
				setFocused(hexBox);
			}
		});
		String baseName = ThemePreset.byId(cfg.customBase).name();
		String rl = "Reset to " + baseName;
		int rbw = Math.min(w - (hexW + 30), font.width(rl) + 12);
		button(g, "resetcustom", Theme.fit(font, rl, rbw - 8), x + w - rbw - 2, y + 1, rbw, 14, UiScreen.Style.SECONDARY, inClip, () -> {
			cfg.resetCustomTo(ThemePreset.byId(cfg.customBase));
			Theme.applyConfig(cfg);
			cfg.save();
			hsbLoadedFor = -1;
			if (getFocused() == hexBox) setFocused(null);
			MinigamesClient.runLater(0, () -> resize(width, height)); // menu size went back to 100%
		});
		if (inClip && isHovered(x + w - rbw - 2, y + 1, rbw, 14)) hoverHint = "Colors, opacity, corners and menu size back to " + baseName;
		y += 22;
		// hue / saturation / brightness
		int[] hues = new int[7];
		for (int i = 0; i < 7; i++) hues[i] = ThemePreset.fromHsb(i / 6f, 1f, 1f);
		y += hsbRow(g, cfg, "H", Math.round(editH * 360) + "°", editH, hues, x, y, w, v -> editH = (float) Math.min(0.9999, v));
		y += hsbRow(g, cfg, "S", Math.round(editS * 100) + "%", editS,
				new int[] {ThemePreset.fromHsb(editH, 0, editB), ThemePreset.fromHsb(editH, 1, editB)}, x, y, w, v -> editS = (float) v);
		y += hsbRow(g, cfg, "B", Math.round(editB * 100) + "%", editB,
				new int[] {0xFF000000, ThemePreset.fromHsb(editH, editS, 1)}, x, y, w, v -> editB = (float) v);
		// live preview of the whole theme in miniature
		y += 2;
		ThemePreset p = cfg.customPreset();
		Theme.beginBatch();
		Theme.card(g, x + 2, y, w - 4, 34, 8, p.panel(), p.panelEdge());
		Theme.card(g, x + 8, y + 6, w - 70, 22, 6, p.surface(), p.surfaceEdge());
		Theme.card(g, x + w - 56, y + 10, 46, 14, 7, p.accent(), p.accentEdge());
		Theme.endBatch(g);
		Theme.text(g, font, Theme.fit(font, "Preview text", w - 84), x + 13, y + 9, p.text());
		Theme.text(g, font, Theme.fit(font, "Dim  ·  faint", w - 84), x + 13, y + 18, p.textDim());
		Theme.textCentered(g, font, "Play", x + w - 33, y + 13, p.onAccent());
		y += 40;
		return y - y0 + 4;
	}

	private int hsbRow(Gfx g, MinigamesConfig cfg, String label, String value, float v, int[] gradient, int x, int y, int w,
			java.util.function.DoubleConsumer set) {
		Theme.text(g, font, label, x + 3, y + 1, Theme.TEXT_DIM);
		int vw = font.width("360°");
		Theme.text(g, font, value, x + w - 2 - font.width(value), y + 1, Theme.TEXT_DIM);
		slider(g, "hsb:" + label, x + 14, y + 2, w - 14 - vw - 10, v, gradient, true, d -> {
			set.accept(d);
			hsbChanged(cfg);
		}, cfg::save);
		return 14;
	}

	/** Moves the hex box to where the editor drew it this frame, or hides it. */
	private void placeHexBox() {
		if (hexBox == null) return;
		boolean show = settings && hexShown && hexY >= settingsClipTop && hexY + 16 <= settingsClipBottom;
		hexBox.setX(hexX + 6);
		hexBox.setY(hexY + 4);
		hexBox.setWidth(hexW - 10);
		hexBox.visible = hexBox.active = show;
		if (!show && hexBox.isFocused()) {
			hexBox.setFocused(false);
			if (getFocused() == hexBox) setFocused(null);
		}
	}

	@Override
	protected void drawExtras(Gfx g) {
		// the leaderboard dropdown's list goes over everything else (it forgets itself on other tabs)
		leaderboardView.drawMenu(g, font);
		if (chatTab && !settings) chatPanel.drawPopups(g);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		if (event.key() == InputConstants.KEY_ESCAPE && leaderboardView.close()) return true;
		if (musicTab && !settings && musicBox != null && musicBox.isFocused()
				&& (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
			submitMusic();
			return true;
		}
		if (chatTab && !settings) {
			if (event.key() == InputConstants.KEY_ESCAPE && chatPanel.closePopup()) return true;
			boolean enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER;
			if (enter && chatPanel.inputFocused()) {
				chatPanel.submit();
				return true;
			}
			if (enter && chatPanel.searchFocused()) {
				chatPanel.searchNow();
				return true;
			}
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (settings) settingsScrollTarget -= (float) scrollY * 20;
		else if (chatTab) chatPanel.scrolled(toUiX(mouseX), toUiY(mouseY), scrollY);
		else if (musicTab) musicScrollTarget -= (float) scrollY * 20;
		else if (scoreboard) boardScrollTarget -= (float) scrollY * 20;
		else if (watch) watchScrollTarget -= (float) scrollY * 20;
		else playerScrollTarget -= (float) scrollY * 20;
		return true;
	}

	// ----- MUSIC -----

	private void focusMusicBox() {
		if (musicBox == null) return;
		musicBox.setFocused(true);
		setFocused(musicBox);
	}

	private void submitMusic() {
		dev.minigames.music.MusicState m = MinigamesClient.state().music();
		String q = musicDraft.trim();
		if (q.isEmpty() || m.requesting() || !m.ok()) return;
		m.request(q);
		musicDraft = "";
		musicBox.setValue("");
		Sounds.click();
	}

	/** The Music tab: what's playing (with skip and volume) and the request box on the left, the queue on the right. */
	private void drawMusic(Gfx g) {
		MinigamesConfig cfg = MinigamesClient.config();
		dev.minigames.music.MusicState m = MinigamesClient.state().music();
		int top = py + 50, bottom = py + ph - 10;
		if (!m.known() || !m.ok()) {
			musicBox.visible = musicBox.active = false;
			int cx = px + pw / 2, cy = py + ph / 2 - 20;
			drawMusicArt(g, cx - 18, cy - 30, 36, false);
			String head = !m.known() ? "The relay doesn't have the music player yet" : "The music player is starting up";
			Theme.textCentered(g, font, head, cx, cy + 14, Theme.TEXT);
			String sub = !m.known() ? "It arrives with the next relay update." : m.status();
			int ly = cy + 28;
			for (String line : Theme.wrap(font, sub, pw - 80, 3)) {
				Theme.textCentered(g, font, line, cx, ly, Theme.TEXT_FAINT);
				ly += 11;
			}
			return;
		}
		int leftW = Math.round(pw * 0.58f);
		int lx = px + 16, lw = leftW - 16 - 10;
		int divX = px + leftW;
		g.fill(divX, py + 41, divX + 1, py + ph - 1, Theme.PANEL_EDGE);
		int rx = divX + 10, rw = px + pw - 14 - rx;

		// ----- now playing -----
		Theme.text(g, font, "NOW PLAYING", lx, top, Theme.TEXT_FAINT);
		if (!cfg.musicOn) {
			String off = "Music is off for you";
			Theme.text(g, font, off, lx + lw - font.width(off), top, Theme.AMBER);
		} else if (m.listeners() > 0) {
			String ls = m.listeners() + (m.listeners() == 1 ? " listener" : " listeners");
			Theme.text(g, font, ls, lx + lw - font.width(ls), top, Theme.TEXT_FAINT);
		}
		int cy = top + 12, ch = 74;
		Theme.card(g, lx, cy, lw, ch, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		dev.minigames.music.MusicState.Track now = m.now();
		boolean live = now != null && m.position() >= 0 && cfg.musicOn;
		drawMusicArt(g, lx + 10, cy + 10, 40, live);
		int tx = lx + 60, tw = lw - 70;
		if (now == null) {
			Theme.text(g, font, "Nothing playing", tx, cy + 14, Theme.TEXT);
			for (int i = 0; i < 2; i++) {
				String line = i == 0 ? "Request a song below and it" : "starts for everyone right away.";
				Theme.text(g, font, Theme.fit(font, line, tw), tx, cy + 28 + i * 11, Theme.TEXT_FAINT);
			}
		} else {
			Theme.text(g, font, Theme.fit(font, now.title(), tw), tx, cy + 11, Theme.TEXT);
			if (!now.artist().isEmpty()) Theme.text(g, font, Theme.fit(font, now.artist(), tw), tx, cy + 23, Theme.TEXT_DIM);
			Theme.text(g, font, Theme.fit(font, "Requested by " + now.by(), tw), tx, cy + 35, Theme.TEXT_FAINT);
			if (font.width(now.title()) > tw && isHovered(tx, cy + 9, tw, 12)) hoverHint = now.title();
			// progress
			long pos = Math.max(0, m.position()) / 1000;
			long dur = Math.max(1, now.dur());
			int bx = lx + 10, bw = lw - 20, by = cy + 56;
			Theme.roundRect(g, bx, by, bw, 3, 1, Theme.TRACK);
			Theme.roundRect(g, bx, by, Math.round(bw * Math.min(1f, pos / (float) dur)), 3, 1, Theme.ACCENT);
			String a = m.position() < 0 ? "Starting..." : dev.minigames.music.MusicState.time(Math.min(pos, dur));
			String b = dev.minigames.music.MusicState.time(dur);
			Theme.text(g, font, a, bx, by + 6, Theme.TEXT_FAINT);
			Theme.text(g, font, b, bx + bw - font.width(b), by + 6, Theme.TEXT_FAINT);
		}

		// ----- skip, on/off and volume -----
		int ry = cy + ch + 6;
		boolean admin = MinigamesClient.state().admin().isAdmin();
		String skipLabel;
		if (now == null) skipLabel = "Skip";
		else if (now.mine() || admin) skipLabel = "Skip";
		else skipLabel = (m.voted() ? "Unvote " : "Vote skip ") + m.votes() + "/" + m.need();
		int sw = font.width(skipLabel) + 16;
		button(g, "music:skip", skipLabel, lx, ry, sw, 16, m.voted() ? UiScreen.Style.PRIMARY : UiScreen.Style.SECONDARY, now != null, m::skip);
		if (now != null && isHovered(lx, ry, sw, 16)) {
			hoverHint = now.mine() ? "It's your song: skips straight away" : admin ? "Admins skip straight away" : "Half the listeners voting skips the song";
		}
		String onLabel = cfg.musicOn ? "Music on" : "Music off";
		int ow = font.width(onLabel) + 16;
		button(g, "music:on", onLabel, lx + sw + 4, ry, ow, 16, cfg.musicOn ? UiScreen.Style.SUCCESS : UiScreen.Style.GHOST, true, () -> {
			cfg.musicOn = !cfg.musicOn;
			cfg.save();
			MinigamesClient.state().music().onSettingChanged();
		});
		int vx = lx + sw + 4 + ow + 10;
		String vol = cfg.musicVolume + "%";
		int vw = lx + lw - vx - font.width(vol) - 8;
		if (vw >= 30) {
			slider(g, "music:vol", vx + 3, ry + 5, vw - 6, cfg.musicVolume / 100f, null, cfg.musicOn,
					v -> cfg.musicVolume = (int) Math.round(v * 100), cfg::save);
			Theme.text(g, font, vol, lx + lw - font.width(vol), ry + 4, Theme.TEXT_DIM);
		}

		// ----- request box -----
		int qy = ry + 28;
		Theme.text(g, font, "REQUEST A SONG", lx, qy, Theme.TEXT_FAINT);
		qy += 12;
		int btnW = font.width("Request") + 16;
		int boxW = lw - btnW - 4;
		boolean focused = musicBox.isFocused();
		float hv = hoverAnim("music:box", isHovered(lx, qy, boxW, 20) || focused);
		Theme.card(g, lx, qy, boxW, 20, 6, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv * 0.6f),
				focused ? Theme.ACCENT : Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv));
		musicBox.setX(lx + 7);
		musicBox.setY(qy + 6);
		musicBox.setWidth(boxW - 12);
		musicBox.setTextColor(Theme.TEXT);
		musicBox.visible = musicBox.active = true;
		clickable(lx, qy, boxW, 20, this::focusMusicBox);
		boolean canAsk = !musicDraft.isBlank() && !m.requesting() && (m.mine() < m.limit() || admin);
		button(g, "music:req", "Request", lx + boxW + 4, qy, btnW, 20, UiScreen.Style.PRIMARY, canAsk, this::submitMusic);
		qy += 26;
		String tip = "YouTube, SoundCloud or Spotify links, or just a song name. You can have " + m.limit()
				+ " songs waiting, up to " + Math.max(1, m.maxSeconds() / 60) + " minutes each.";
		for (String line : Theme.wrap(font, tip, lw, 3)) {
			if (qy + 9 > bottom) break;
			Theme.text(g, font, line, lx, qy, Theme.TEXT_FAINT);
			qy += 11;
		}

		// ----- the queue -----
		List<dev.minigames.music.MusicState.Track> queue = m.queue();
		Theme.text(g, font, "UP NEXT" + (queue.isEmpty() ? "" : "  ·  " + queue.size()), rx, top, Theme.TEXT_FAINT);
		int listTop = top + 12, rowH = 30;
		if (queue.isEmpty()) {
			Theme.textCentered(g, font, "The queue is empty", rx + rw / 2, listTop + 30, Theme.TEXT_FAINT);
			return;
		}
		int contentH = queue.size() * (rowH + 4);
		float maxScroll = Math.max(0, contentH - (bottom - listTop));
		musicScrollTarget = Math.max(0, Math.min(maxScroll, musicScrollTarget));
		musicScroll = Theme.approach(musicScroll, musicScrollTarget, dt, 20f);
		g.enableScissor(rx - 2, listTop, rx + rw + 2, bottom);
		int y = listTop - Math.round(musicScroll);
		for (int i = 0; i < queue.size(); i++, y += rowH + 4) {
			if (y + rowH < listTop || y > bottom) continue;
			drawQueueRow(g, queue.get(i), i + 1, rx, y, rw, rowH, admin, listTop, bottom);
		}
		g.disableScissor();
	}

	private void drawQueueRow(Gfx g, dev.minigames.music.MusicState.Track t, int n, int x, int y, int w, int h, boolean admin, int clipTop, int clipBottom) {
		boolean mine = t.mine();
		boolean hov = isHovered(x, Math.max(y, clipTop), w, Math.min(y + h, clipBottom) - Math.max(y, clipTop));
		float hv = hoverAnim("music:row:" + t.id(), hov);
		Theme.card(g, x, y, w, h, 6, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), mine ? Theme.alpha(Theme.ACCENT, 0.7f) : Theme.SURFACE_EDGE);
		String num = String.valueOf(n);
		Theme.textCentered(g, font, num, x + 10, y + 11, Theme.TEXT_FAINT);
		boolean removable = (mine || admin) && y >= clipTop && y + h <= clipBottom;
		int right = x + w - 6 - (removable ? 14 : 0);
		String side;
		int sideColor;
		switch (t.state()) {
			case "finding" -> { side = "Finding"; sideColor = Theme.AMBER; }
			case "resolved", "downloading" -> { side = "Loading"; sideColor = Theme.AMBER; }
			default -> { side = t.dur() > 0 ? dev.minigames.music.MusicState.time(t.dur()) : ""; sideColor = Theme.TEXT_DIM; }
		}
		int sideW = font.width(side);
		Theme.text(g, font, side, right - sideW, y + 5, sideColor);
		int tx = x + 20, tw = right - sideW - 6 - tx;
		Theme.text(g, font, Theme.fit(font, t.title(), tw), tx, y + 5, Theme.TEXT);
		String sub = (t.artist().isEmpty() ? "" : t.artist() + "  ·  ") + (mine ? "you" : t.by());
		Theme.text(g, font, Theme.fit(font, sub, right - tx), tx, y + 17, Theme.TEXT_FAINT);
		if (hov && font.width(t.title()) > tw) hoverHint = t.label();
		if (removable) {
			int bx = x + w - 18, by = y + (h - 12) / 2;
			float bh = hoverAnim("music:x:" + t.id(), isHovered(bx, by, 12, 12));
			Theme.roundRect(g, bx, by, 12, 12, 6, Theme.alpha(Theme.RED, 0.15f + 0.5f * bh));
			Theme.textCentered(g, font, "x", bx + 6, by + 2, Theme.lerp(Theme.TEXT_DIM, 0xFFFFFFFF, bh));
			clickable(bx, by, 12, 12, () -> MinigamesClient.state().music().remove(t));
			if (isHovered(bx, by, 12, 12)) hoverHint = mine ? "Take back your request" : "Remove (admin)";
		}
	}

	/** A small album square: a note, or bouncing bars while a song plays. */
	/**
	 * The experimental layout's music bar along the bottom of the panel: what's playing with a thin progress line,
	 * then skip (or vote), music on/off and the volume. Nothing playing offers the Music tab.
	 */
	private void drawMusicBar(Gfx g, int x, int y, int w, int h) {
		MinigamesConfig cfg = MinigamesClient.config();
		dev.minigames.music.MusicState m = MinigamesClient.state().music();
		g.fill(x, y, x + w, y + 1, Theme.PANEL_EDGE);
		int cy = y + 1 + (h - 1) / 2;
		boolean online = MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
		dev.minigames.music.MusicState.Track now = online && m.known() ? m.now() : null;
		boolean live = now != null && m.position() >= 0 && cfg.musicOn;
		int ax = x + 13;
		drawMusicArt(g, ax, cy - 7, 14, live);
		int tx = ax + 20;
		int right = x + w - 12;
		if (!online || !m.known() || !m.ok()) {
			String why = !online ? "Music plays when you're online" : !m.known() ? "This relay doesn't have the music player yet" : "Music is starting up";
			Theme.text(g, font, Theme.fit(font, why, right - tx), tx, cy - 4, Theme.TEXT_FAINT);
			return;
		}
		// right side, from the edge in: volume, music on/off, skip
		String vol = cfg.musicVolume + "%";
		int volTextW = font.width("100%");
		Theme.text(g, font, vol, right - font.width(vol), cy - 4, Theme.TEXT_DIM);
		int sw = 44;
		int sx = right - volTextW - 6 - sw;
		slider(g, "bar:vol", sx, cy - 1, sw, cfg.musicVolume / 100f, null, cfg.musicOn,
				v -> cfg.musicVolume = (int) Math.round(v * 100), cfg::save);
		right = sx - 10;
		String onLabel = cfg.musicOn ? "On" : "Off";
		int ow = font.width("Off") + 12;
		button(g, "bar:on", onLabel, right - ow, cy - 7, ow, 14, cfg.musicOn ? UiScreen.Style.SUCCESS : UiScreen.Style.GHOST, true, () -> {
			cfg.musicOn = !cfg.musicOn;
			cfg.save();
			m.onSettingChanged();
		});
		if (isHovered(right - ow, cy - 7, ow, 14)) hoverHint = cfg.musicOn ? "Turn the music off for you" : "Turn the music on";
		right -= ow + 4;
		if (now == null) {
			int rw = font.width("Request a song") + 12;
			button(g, "bar:request", "Request a song", right - rw, cy - 7, rw, 14, UiScreen.Style.SECONDARY, true, () -> openTab(MUSIC_TAB));
			right -= rw + 8;
			Theme.text(g, font, Theme.fit(font, "Nothing playing", right - tx), tx, cy - 4, Theme.TEXT_DIM);
			return;
		}
		boolean admin = MinigamesClient.state().admin().isAdmin();
		String skip = now.mine() || admin ? "Skip" : (m.voted() ? "Unvote " : "Skip ") + m.votes() + "/" + m.need();
		int kw = font.width(skip) + 12;
		button(g, "bar:skip", skip, right - kw, cy - 7, kw, 14, m.voted() ? UiScreen.Style.PRIMARY : UiScreen.Style.SECONDARY, true, m::skip);
		if (isHovered(right - kw, cy - 7, kw, 14)) {
			hoverHint = now.mine() ? "It's your song: skips straight away" : admin ? "Admins skip straight away" : "Half the listeners voting skips the song";
		}
		right -= kw + 8;
		int tw = right - tx;
		String title = now.title() + (now.artist().isEmpty() ? "" : "  ·  " + now.artist());
		Theme.text(g, font, Theme.fit(font, title, tw), tx, cy - 6, Theme.TEXT);
		if (font.width(title) > tw && isHovered(tx, cy - 7, tw, 10)) hoverHint = title + "  (requested by " + now.by() + ")";
		else if (isHovered(tx, cy - 7, tw, 12)) hoverHint = "Requested by " + now.by();
		long pos = Math.max(0, m.position()) / 1000;
		long dur = Math.max(1, now.dur());
		Theme.roundRect(g, tx, cy + 5, tw, 1, 0, Theme.TRACK);
		Theme.roundRect(g, tx, cy + 5, Math.round(tw * Math.min(1f, pos / (float) dur)), 1, 0, Theme.ACCENT);
	}

	private void drawMusicArt(Gfx g, int x, int y, int s, boolean live) {
		Theme.card(g, x, y, s, s, 8, Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.35f), Theme.ACCENT);
		Theme.beginBatch();
		if (live) {
			int bars = 4, bw = Math.max(3, s / 9), gap = Math.max(2, s / 14);
			int total = bars * bw + (bars - 1) * gap;
			int bx = x + (s - total) / 2, base = y + s - s / 4;
			double t = MinigamesClient.now() / 1000.0;
			for (int i = 0; i < bars; i++) {
				float v = 0.35f + 0.65f * (float) Math.abs(Math.sin(t * (2.3 + i * 0.7) + i * 1.3));
				int bh = Math.max(3, Math.round((s / 2f) * v));
				Theme.roundRect(g, bx + i * (bw + gap), base - bh, bw, bh, 1, 0xFFFFFFFF);
			}
		} else {
			// a quaver: two heads joined by a beam
			int u = Math.max(1, s / 12);
			int hx1 = x + s / 2 - 4 * u, hx2 = x + s / 2 + 3 * u, hy = y + s - s / 3;
			Theme.dot(g, hx1, hy, 2 * u, 0xFFFFFFFF);
			Theme.dot(g, hx2, hy - u, 2 * u, 0xFFFFFFFF);
			Theme.roundRect(g, hx1 + u, y + s / 4 + u, u, hy - (y + s / 4 + u), 0, 0xFFFFFFFF);
			Theme.roundRect(g, hx2 + u, y + s / 4, u, hy - u - (y + s / 4), 0, 0xFFFFFFFF);
			Theme.roundRect(g, hx1 + u, y + s / 4, hx2 - hx1 + u, 2 * u, 0, 0xFFFFFFFF);
		}
		Theme.endBatch(g);
	}

	/** Settings: the MUSIC section (on/off, volume and the pop-up). */
	private int drawMusicSettings(Gfx g, MinigamesConfig cfg, int x, int y0, int w) {
		int y = y0 + 6;
		Theme.text(g, font, "MUSIC", x, y, Theme.TEXT_FAINT);
		y += 14;
		y += drawToggle(g, "music:play", "Play shared music", "Songs players request in the Music tab play for everyone. Off: you hear nothing.",
				cfg.musicOn, x, y, w, 1, true, () -> {
					cfg.musicOn = !cfg.musicOn;
					MinigamesClient.state().music().onSettingChanged();
				});
		y += sliderRow(g, "musicvol", "Music volume", cfg.musicVolume == 0 ? "Muted" : cfg.musicVolume + "%", cfg.musicVolume / 100f, null, x, y, w,
				v -> cfg.musicVolume = (int) Math.round(v * 100), cfg::save);
		y += compactToggle(g, "music:popup", "\"Now playing\" pop-up", "A pop-up with the song's name when a new song starts.", cfg.musicPopups, x, y, w,
				cfg.musicOn, () -> cfg.musicPopups = !cfg.musicPopups);
		return y - y0;
	}
}
