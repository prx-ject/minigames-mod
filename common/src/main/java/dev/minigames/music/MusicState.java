package dev.minigames.music;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.MinigamesState;
import dev.minigames.net.RelayConnection;
import dev.minigames.ui.Theme;

/**
 * The shared music queue, run by the relay: one song plays for everyone online, and anyone can request
 * the next ones by link or by name. This keeps the relay's view and tells {@link MusicPlayer} what to play.
 * Game thread only.
 */
public final class MusicState {
	/** One song: playing, or waiting in the queue. state is finding, resolved, downloading or ready. */
	public record Track(String id, String title, String artist, int dur, String by, String src, String state) {
		public boolean mine() {
			return by.equalsIgnoreCase(MinigamesState.myName());
		}

		/** "Title · Artist", or just the title. */
		public String label() {
			return artist.isEmpty() ? title : title + "  ·  " + artist;
		}
	}

	private boolean known, ok;
	private String status = "";
	private Track now;
	/** Where the song playing was when the relay sent it (ms; negative = it starts in that long). */
	private long nowPos;
	/** {@link MinigamesClient#now()} when that was. */
	private long nowAt;
	private final List<Track> queue = new ArrayList<>();
	private int votes, need = 1, limit = 10, listeners, maxSeconds = 600;
	/** Skip vote sent for the song playing (the relay doesn't say who voted). */
	private String votedFor = "";
	private String lastAnnounced = "";
	private long requestedAt;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** The relay has said anything about music (older relays never do). */
	public boolean known() {
		return known;
	}

	/** The relay's music player works (yt-dlp and ffmpeg are there). */
	public boolean ok() {
		return ok;
	}

	public String status() {
		return status;
	}

	public Track now() {
		return now;
	}

	/** Milliseconds into the song playing right now (negative before it starts). */
	public long position() {
		return nowPos + (MinigamesClient.now() - nowAt);
	}

	public List<Track> queue() {
		return queue;
	}

	public int votes() {
		return votes;
	}

	public int need() {
		return need;
	}

	public int limit() {
		return limit;
	}

	public int listeners() {
		return listeners;
	}

	public int maxSeconds() {
		return maxSeconds;
	}

	public boolean voted() {
		return now != null && now.id.equals(votedFor);
	}

	/** Songs of mine still waiting. */
	public int mine() {
		int n = 0;
		for (Track t : queue) if (t.mine()) n++;
		return n;
	}

	/** True for a second after a request, so the button can't be spammed. */
	public boolean requesting() {
		return MinigamesClient.now() - requestedAt < 1000;
	}

	// ----- asking the relay -----

	public void request(String q) {
		q = q == null ? "" : q.trim();
		if (q.isEmpty() || !online()) return;
		requestedAt = MinigamesClient.now();
		JsonObject m = msg("music_request");
		m.addProperty("q", q.length() > 300 ? q.substring(0, 300) : q);
		MinigamesClient.connection().send(m);
	}

	public void skip() {
		if (now == null || !online()) return;
		votedFor = voted() ? "" : now.id;
		MinigamesClient.connection().send(msg("music_skip"));
	}

	public void remove(Track t) {
		if (!online()) return;
		JsonObject m = msg("music_remove");
		m.addProperty("id", t.id);
		MinigamesClient.connection().send(m);
	}

	/** Tells the relay whether this player is listening (only listeners count toward skip votes). */
	public void sendListening() {
		if (!online()) return;
		JsonObject m = msg("music_listen");
		m.addProperty("on", MinigamesClient.config().musicOn);
		MinigamesClient.connection().send(m);
	}

	/** Music switched on or off in Settings. */
	public void onSettingChanged() {
		sendListening();
		MusicPlayer.sync(this);
	}

	private static JsonObject msg(String t) {
		JsonObject m = new JsonObject();
		m.addProperty("t", t);
		return m;
	}

	// ----- relay messages -----

	public void onConnected() {
		sendListening();
		MinigamesClient.connection().send(msg("music_state"));
	}

	public void onDisconnected() {
		known = false;
		now = null;
		queue.clear();
		MusicPlayer.stop();
	}

	public void onMusic(JsonObject msg) {
		known = true;
		ok = bool(msg, "ok");
		status = str(msg, "status");
		votes = num(msg, "votes", 0);
		need = Math.max(1, num(msg, "need", 1));
		limit = num(msg, "limit", 10);
		listeners = num(msg, "listeners", 0);
		maxSeconds = num(msg, "maxSeconds", 600);
		queue.clear();
		JsonElement q = msg.get("queue");
		if (q instanceof JsonArray arr) {
			for (JsonElement e : arr) {
				if (e instanceof JsonObject o) queue.add(track(o));
			}
		}
		Track before = now;
		if (msg.get("now") instanceof JsonObject o) {
			now = track(o);
			nowPos = o.has("pos") ? o.get("pos").getAsLong() : 0;
			nowAt = MinigamesClient.now();
		} else {
			now = null;
		}
		if (now == null || !now.id.equals(votedFor)) votedFor = votes == 0 ? "" : votedFor;
		if (now != null && (before == null || !before.id.equals(now.id)) && !now.id.equals(lastAnnounced)) {
			lastAnnounced = now.id;
			MinigamesConfig cfg = MinigamesClient.config();
			if (cfg.musicOn && cfg.musicPopups) {
				MinigamesClient.state().notice("Now playing", now.title + (now.artist.isEmpty() ? "" : " · " + now.artist), Theme.ACCENT);
			}
		}
		MusicPlayer.sync(this);
	}

	private static Track track(JsonObject o) {
		return new Track(str(o, "id"), str(o, "title"), str(o, "artist"), num(o, "dur", 0), str(o, "by"), str(o, "src"), str(o, "state"));
	}

	private static String str(JsonObject o, String key) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
		} catch (RuntimeException e) {
			return "";
		}
	}

	private static int num(JsonObject o, String key, int def) {
		try {
			return o.has(key) ? o.get(key).getAsInt() : def;
		} catch (RuntimeException e) {
			return def;
		}
	}

	private static boolean bool(JsonObject o, String key) {
		try {
			return o.has(key) && o.get(key).getAsBoolean();
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** "3:07" */
	public static String time(long seconds) {
		if (seconds < 0) seconds = 0;
		return seconds / 60 + ":" + String.format("%02d", seconds % 60);
	}
}
