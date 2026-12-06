package dev.minigames.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.minigames.MinigamesClient;
import dev.minigames.Updater;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/**
 * "Minigames x.y.z is available": asks before downloading an update, shows the download's
 * progress, and once it's staged offers to close Minecraft so it installs. Drawn over the screen it
 * was opened from, which comes back when this one closes.
 */
public final class UpdatePromptScreen extends UiScreen {
	private static final int NOTE_LINES = 5;

	private final Screen parent;
	private boolean parentFailed;
	/** Animated panel height and progress bar fill. */
	private float shownH = -1, shownProgress;

	public UpdatePromptScreen(Screen parent) {
		super("Minigames update");
		this.parent = parent;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		// the screen underneath stays visible, dimmed
		if (parent != null && !parentFailed) {
			try {
				parent.extractRenderStateWithTooltipAndSubtitles(g, -10000, -10000, partialTick);
			} catch (RuntimeException e) {
				parentFailed = true;
				MinigamesClient.LOGGER.warn("Minigames: couldn't draw the screen behind the update prompt", e);
			}
			g.nextStratum();
		}
		super.extractBackground(g, mouseX, mouseY, partialTick);
	}

	@Override
	public void resize(int w, int h) {
		super.resize(w, h);
		if (parent != null) parent.resize(w, h);
	}

	@Override
	public void onClose() {
		// Esc is "Later"
		Updater.later();
		minecraft.gui.setScreen(parent);
	}

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		Updater.Phase phase = Updater.phase();
		boolean ready = phase == Updater.Phase.READY;
		int pw = Math.min(300, width - 24);
		int inner = pw - 32;

		String title = ready ? "Update downloaded" : "Minigames " + Updater.offeredVersion() + " is available";
		String sub = ready ? "Restart to finish installing." : "You have " + Updater.currentVersion();
		List<String> notes = ready ? List.of() : noteLines(Updater.notes(), inner - 16);
		List<String> errLines = phase == Updater.Phase.FAILED
				? Theme.wrap(font, "Download failed: " + Updater.error(), inner, 2) : List.of();
		List<String> closeNote = ready ? Theme.wrap(font, "Minecraft will close. Open it again from your launcher to finish.", inner, 2) : List.of();

		// height of everything below the header
		int h = 16 + 14 + 12 + 14; // padding, title, subtitle, gap
		if (!notes.isEmpty()) h += 16 + notes.size() * 10 + 12;
		if (phase == Updater.Phase.DOWNLOADING) h += 26;
		h += errLines.size() * 10 + (errLines.isEmpty() ? 0 : 6);
		h += 20; // buttons
		if (phase == Updater.Phase.AVAILABLE) h += 18; // skip link
		if (!closeNote.isEmpty()) h += 6 + closeNote.size() * 10;
		h += 16;
		shownH = shownH < 0 ? h : Theme.approach(shownH, h, dt, 16f);
		int ph = Math.round(shownH);
		int px = (width - pw) / 2, py = (height - ph) / 2;
		int x = px + 16;

		// shapes first, in one element: shadow, panel, notes card, progress bar
		int y = py + 16 + 14 + 12 + 14;
		int notesY = y;
		if (!notes.isEmpty()) y += 16 + notes.size() * 10 + 12;
		int barY = y + 14;
		float target = 0;
		if (phase == Updater.Phase.DOWNLOADING) {
			long total = Updater.bytesTotal(), done = Updater.bytesDone();
			target = total > 0 ? Theme.clamp(done / (float) total) : 0;
		} else if (ready) {
			target = 1;
		}
		shownProgress = Theme.approach(shownProgress, target, dt, 9f);

		g.enableScissor(px - 10, py - 10, px + pw + 10, py + ph + 12);
		Theme.beginBatch();
		Theme.shadow(g, px, py, pw, ph, 12, 1f);
		Theme.card(g, px, py, pw, ph, 12, Theme.PANEL, Theme.PANEL_EDGE);
		if (!notes.isEmpty()) Theme.card(g, x, notesY, inner, notes.size() * 10 + 20, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		if (phase == Updater.Phase.DOWNLOADING) {
			Theme.roundRect(g, x, barY, inner, 6, 3, 0xFF2A2F3A);
			int fw = Math.round(inner * shownProgress);
			if (fw >= 2) Theme.roundRect(g, x, barY, fw, 6, 3, Theme.ACCENT);
		}
		Theme.endBatch(g);

		// text
		Theme.textScaled(g, font, Theme.fit(font, title, Math.round(inner / 1.25f)), x, py + 16, 1.25f, Theme.TEXT);
		Theme.text(g, font, sub, x, py + 32, ready ? Theme.GREEN : Theme.TEXT_DIM);
		if (!notes.isEmpty()) {
			Theme.text(g, font, "WHAT'S NEW", x + 8, notesY + 7, Theme.TEXT_FAINT);
			int ly = notesY + 19;
			for (String line : notes) {
				Theme.text(g, font, line, x + 8, ly, Theme.TEXT_DIM);
				ly += 10;
			}
		}
		if (phase == Updater.Phase.DOWNLOADING) {
			long total = Updater.bytesTotal(), done = Updater.bytesDone();
			String left = "Downloading... " + mb(done) + (total > 0 ? " / " + mb(total) : "");
			Theme.text(g, font, left, x, y + 2, Theme.TEXT_DIM);
			if (total > 0) {
				String pct = Math.round(shownProgress * 100) + "%";
				Theme.text(g, font, pct, x + inner - font.width(pct), y + 2, Theme.TEXT);
			}
			y += 26;
		}
		for (String line : errLines) {
			Theme.text(g, font, line, x, y, 0xFFFF8A8A);
			y += 10;
		}
		if (!errLines.isEmpty()) y += 6;

		// buttons: secondary on the left, primary on the right
		int bw = (inner - 8) / 2;
		int rightX = x + inner - bw;
		switch (phase) {
			case AVAILABLE -> {
				button(g, "later", "Later", x, y, bw, 20, Style.SECONDARY, true, this::onClose);
				button(g, "update", "Update now", rightX, y, bw, 20, Style.PRIMARY, true, Updater::startDownload);
			}
			case DOWNLOADING -> {
				button(g, "later", "Later", x, y, bw, 20, Style.SECONDARY, true, this::onClose);
				button(g, "update", "Downloading...", rightX, y, bw, 20, Style.PRIMARY, false, () -> {
				});
			}
			case FAILED -> {
				button(g, "later", "Close", x, y, bw, 20, Style.SECONDARY, true, this::onClose);
				button(g, "update", "Try again", rightX, y, bw, 20, Style.PRIMARY, true, Updater::startDownload);
			}
			case READY -> {
				button(g, "later", "Later", x, y, bw, 20, Style.SECONDARY, true, this::onClose);
				button(g, "restart", "Restart now", rightX, y, bw, 20, Style.SUCCESS, true, Updater::restartNow);
			}
			default -> button(g, "later", "Close", x, y, inner, 20, Style.SECONDARY, true, this::onClose);
		}
		y += 20;

		if (phase == Updater.Phase.AVAILABLE) {
			String skip = "Skip this version";
			int sw = font.width(skip);
			int sx = px + (pw - sw) / 2, sy = y + 7;
			boolean hov = isHovered(sx - 4, sy - 3, sw + 8, 14);
			float hv = hoverAnim("skip", hov);
			int color = Theme.lerp(Theme.TEXT_FAINT, Theme.TEXT_DIM, hv);
			Theme.text(g, font, skip, sx, sy, color);
			if (hv > 0.05f) g.fill(sx, sy + 9, sx + sw, sy + 10, Theme.alpha(color, hv));
			clickable(sx - 4, sy - 3, sw + 8, 14, () -> {
				Updater.skip();
				minecraft.gui.setScreen(parent);
			});
		}
		if (!closeNote.isEmpty()) {
			int ly = y + 6;
			for (String line : closeNote) {
				Theme.textCentered(g, font, line, px + pw / 2, ly, Theme.TEXT_FAINT);
				ly += 10;
			}
		}
		g.disableScissor();
	}

	/** The first few lines of the release notes, with Markdown marks taken off. */
	private List<String> noteLines(String body, int w) {
		List<String> out = new ArrayList<>();
		if (body == null || body.isBlank()) return out;
		for (String raw : body.replace("\r", "").split("\n")) {
			String line = raw.strip();
			if (line.isEmpty() || line.startsWith("```") || line.startsWith("<!--")) continue;
			line = line.replaceFirst("^#+\\s*", "").replaceFirst("^[*+]\\s+", "- ").replace("**", "").replace("__", "").replace("`", "");
			line = line.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1"); // [text](link) -> text
			if (line.isBlank()) continue;
			for (String part : Theme.wrap(font, line, w, NOTE_LINES)) {
				if (out.size() == NOTE_LINES) {
					String last = out.get(NOTE_LINES - 1);
					if (!last.endsWith("...")) out.set(NOTE_LINES - 1, Theme.fit(font, last + " ...", w));
					return out;
				}
				out.add(part);
			}
		}
		return out;
	}

	private static String mb(long bytes) {
		if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " KB";
		return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
	}
}
