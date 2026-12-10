package dev.minigames;

import java.util.List;

import dev.minigames.game.GameSession;
import dev.minigames.game.MiniGame;

/**
 * Plays a saved game back move by move. The game is rebuilt as a read-only session (like watching a
 * friend's match) and the saved moves are fed into it. Stepping back rebuilds it with one move fewer.
 */
public final class ReplayPlayer {
	public static final long STEP_MS = 900;

	private final Replays.Replay replay;
	private final GameSession session;
	private int pos;
	private boolean playing;
	private long nextAt;

	private ReplayPlayer(Replays.Replay replay, GameSession session) {
		this.replay = replay;
		this.session = session;
	}

	/** Opens a replay with the first {@code moves} moves already made. */
	public static void open(Replays.Replay replay, int moves, boolean playing) {
		GameSession s = build(replay, moves, playing);
		if (s != null) dev.minigames.mc.Mc.setScreen(replay.miniGame().screens().apply(s));
	}

	/** Builds the replay's session (for the screenshot check too). Null if the game is gone. */
	public static GameSession build(Replays.Replay replay, int moves, boolean playing) {
		MiniGame game = replay.miniGame();
		if (game == null) return null;
		List<String> seats = replay.iStart() ? List.of(replay.me(), replay.opponent()) : List.of(replay.opponent(), replay.me());
		GameSession.Info info = new GameSession.Info(game, "replay-" + replay.game() + "-" + replay.savedAt(), replay.me(), replay.opponent(),
				replay.iStart(), seats, GameSession.Kind.SPECTATE);
		GameSession s = game.sessions().apply(info);
		ReplayPlayer p = new ReplayPlayer(replay, s);
		s.setReplay(p);
		int n = Math.max(0, Math.min(moves, replay.entries().size()));
		for (int i = 0; i < n; i++) p.feed();
		s.settleReplay();
		s.setLive();
		p.playing = playing && p.pos < p.total();
		p.nextAt = MinigamesClient.now() + STEP_MS;
		return s;
	}

	private void feed() {
		Replays.Entry e = replay.entries().get(pos++);
		if (!session.isEnded()) session.onSpectatorData(e.from(), e.data().deepCopy());
	}

	public Replays.Replay replay() {
		return replay;
	}

	public int position() {
		return pos;
	}

	public int total() {
		return replay.entries().size();
	}

	public boolean playing() {
		return playing;
	}

	/** Called every frame by the screen: moves on by itself while playing. */
	public void tick() {
		if (!playing) return;
		long now = MinigamesClient.now();
		if (now < nextAt) return;
		if (pos >= total()) {
			playing = false;
			return;
		}
		feed();
		nextAt = now + STEP_MS;
		if (pos >= total()) playing = false;
	}

	public void forward() {
		playing = false;
		if (pos < total()) feed();
	}

	public void back() {
		if (pos > 0) open(replay, pos - 1, false);
	}

	public void toStart() {
		open(replay, 0, false);
	}

	public void toEnd() {
		if (pos < total()) open(replay, total(), false);
	}

	public void togglePlay() {
		if (playing) {
			playing = false;
			return;
		}
		if (pos >= total()) {
			open(replay, 0, true); // from the top again
			return;
		}
		playing = true;
		nextAt = MinigamesClient.now() + 250;
	}
}
