package dev.minigames.game;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;

/** One live match against other players. Subclasses hold the game's rules and state. */
public abstract class GameSession {
	/**
	 * What the relay told us when the match started.
	 *
	 * @param players everyone in the match in seat order, starting with the first player (2 for most games)
	 */
	public record Info(MiniGame game, String id, String me, String opponent, boolean iStart, List<String> players) {
		public Info {
			players = List.copyOf(players);
		}

		/** A 1-on-1 match. */
		public Info(MiniGame game, String id, String me, String opponent, boolean iStart) {
			this(game, id, me, opponent, iStart, iStart ? List.of(me, opponent) : List.of(opponent, me));
		}

		/** A group match: the opponent label lists everyone else. */
		public static Info group(MiniGame game, String id, String me, List<String> players) {
			List<String> others = new ArrayList<>();
			for (String p : players) {
				if (!p.equalsIgnoreCase(me)) others.add(p);
			}
			return new Info(game, id, me, String.join(", ", others), !players.isEmpty() && players.get(0).equalsIgnoreCase(me), players);
		}
	}

	protected final Info info;
	private boolean ended;
	private String endReason = "";

	protected GameSession(Info info) {
		this.info = info;
	}

	public MiniGame game() {
		return info.game();
	}

	public String id() {
		return info.id();
	}

	public String me() {
		return info.me();
	}

	/** The other player's name; in a group match, everyone else's names joined with commas. */
	public String opponent() {
		return info.opponent();
	}

	/** Everyone in the match, in seat order. */
	public List<String> players() {
		return info.players();
	}

	public boolean isEnded() {
		return ended;
	}

	public String endReason() {
		return endReason;
	}

	/** True when it's the local player's move (shown in the menu's game list). */
	public abstract boolean isMyTurn();

	/** Short status line for the menu, such as "Your turn". */
	public abstract String statusLine();

	/** Handles game data sent by the opponent. */
	public abstract void onData(JsonObject data);

	/** Handles game data from a named player. Group games override this; others ignore the name. */
	public void onData(String from, JsonObject data) {
		onData(data);
	}

	/** Someone left a group match that goes on without them. */
	public void onMemberLeft(String name) {
	}

	/** Sends game data to the other players. */
	protected void sendData(JsonObject data) {
		if (ended) return;
		JsonObject msg = new JsonObject();
		msg.addProperty("t", "game");
		msg.addProperty("id", info.id());
		msg.add("data", data);
		MinigamesClient.connection().send(msg);
	}

	/** Called when the relay says the match is over (opponent left or disconnected). */
	public void markEnded(String reason) {
		ended = true;
		endReason = reason;
	}
}
