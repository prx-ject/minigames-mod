package dev.minigames.game;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * Rock Paper Scissors, best of 3: first to 2 round wins takes the match; tied rounds are replayed.
 *
 * <p>Moves are fair through commit-reveal: a player first sends a hash of their choice plus a
 * random nonce, and only once both hashes are in does either side reveal. A reveal that doesn't
 * match its hash ends the match.
 *
 * <p>Each throw has a sequence number ({@code round} on the wire) that keeps counting across
 * rematches, so late messages from an old throw are ignored. Rematch messages carry the match number.
 */
public final class RpsSession extends GameSession {
	public static final int ROCK = 0, PAPER = 1, SCISSORS = 2;
	public static final int WINS_NEEDED = 2;
	public static final String[] NAMES = {"Rock", "Paper", "Scissors"};

	/** Outcome of a resolved throw, from the local player's view. */
	public enum Outcome { WIN, LOSS, TIE }

	/** A throw that has been revealed, kept for the reveal animation. */
	public record Throw(int mine, int theirs, Outcome outcome, long at) {
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	// current throw
	private int seq = 1;
	private int myChoice = -1;
	private String myNonce;
	private boolean revealSent;
	private String theirHash;
	private int theirChoice = -1;
	private int theirPeek = -1;

	// current match
	private int match = 1;
	private int myScore, theirScore;
	private boolean matchOver;
	private long overAt;
	private Throw lastThrow;
	private boolean iWantRematch, theyWantRematch;
	private int recordedMatch;

	// across matches in this session
	private int myMatchWins, theirMatchWins;

	public RpsSession(Info info) {
		super(info);
	}

	// ----- state for the screen -----

	public int myChoice() {
		return myChoice;
	}

	/** True once the opponent has locked in a move for the current throw. */
	public boolean theyAreReady() {
		return theirHash != null;
	}

	public int myScore() {
		return myScore;
	}

	public int theirScore() {
		return theirScore;
	}

	public boolean isMatchOver() {
		return matchOver;
	}

	public boolean iWonMatch() {
		return matchOver && myScore >= WINS_NEEDED;
	}

	public long overAt() {
		return overAt;
	}

	public Throw lastThrow() {
		return lastThrow;
	}

	public boolean iWantRematch() {
		return iWantRematch;
	}

	public boolean theyWantRematch() {
		return theyWantRematch;
	}

	public int myMatchWins() {
		return myMatchWins;
	}

	public int theirMatchWins() {
		return theirMatchWins;
	}

	public boolean canPick() {
		return !spectating() && pickOpen();
	}

	private boolean pickOpen() {
		return !isEnded() && !matchOver && myChoice < 0;
	}

	/** Spectators: the other player's pick for this throw once they've made it, else -1. */
	public int theirPeek() {
		return theirPeek;
	}

	@Override
	public boolean isMyTurn() {
		return canPick();
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		if (matchOver) return iWonMatch() ? "You won " + myScore + "-" + theirScore : opponent() + " won " + theirScore + "-" + myScore;
		if (myChoice < 0) return "Pick your move  ·  " + myScore + "-" + theirScore;
		return "Waiting for " + opponent();
	}

	// ----- actions -----

	/** Locks in the local player's choice and sends its commitment. */
	public void pick(int choice) {
		if (!pickOpen() || choice < ROCK || choice > SCISSORS) return;
		myChoice = choice;
		// spectators see the pick right away (sent before the commitment, so it always arrives first)
		JsonObject s = new JsonObject();
		s.addProperty("type", "pick");
		s.addProperty("choice", choice);
		s.addProperty("round", seq);
		sendSpec(s);
		byte[] n = new byte[16];
		RANDOM.nextBytes(n);
		myNonce = HexFormat.of().formatHex(n);
		JsonObject d = new JsonObject();
		d.addProperty("type", "commit");
		d.addProperty("hash", hash(choice, myNonce));
		d.addProperty("round", seq);
		sendData(d);
		maybeReveal();
	}

	public void requestRematch() {
		if (!matchOver || iWantRematch || isEnded()) return;
		iWantRematch = true;
		JsonObject d = new JsonObject();
		d.addProperty("type", "rematch");
		d.addProperty("match", match);
		sendData(d);
		if (theyWantRematch) newMatch();
	}

	@Override
	public void onData(JsonObject data) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		switch (type) {
			case "commit" -> {
				if (data.get("round") == null || data.get("round").getAsInt() != seq) return;
				if (matchOver || theirHash != null || !data.has("hash")) return;
				theirHash = data.get("hash").getAsString();
				MinigamesClient.state().onOpponentMoved(this);
				maybeReveal();
			}
			case "reveal" -> {
				if (data.get("round") == null || data.get("round").getAsInt() != seq) return;
				if (theirHash == null || theirChoice >= 0 || !revealSent) return;
				int c = data.has("choice") ? data.get("choice").getAsInt() : -1;
				String nonce = data.has("nonce") ? data.get("nonce").getAsString() : "";
				if (c < ROCK || c > SCISSORS || !hash(c, nonce).equals(theirHash)) {
					MinigamesClient.state().abort(this, "Opponent's move didn't verify");
					return;
				}
				theirChoice = c;
				resolve();
			}
			case "rematch" -> {
				if (data.get("match") == null || data.get("match").getAsInt() != match || !matchOver) return;
				theyWantRematch = true;
				if (iWantRematch) newMatch();
				else MinigamesClient.state().onRematchRequested(this);
			}
			default -> {
			}
		}
	}

	@Override
	public void onSpec(String from, JsonObject data) {
		if (!"pick".equals(data.has("type") ? data.get("type").getAsString() : "")) return;
		if (data.get("round") == null || data.get("round").getAsInt() != seq || !data.has("choice")) return;
		int c = data.get("choice").getAsInt();
		if (from.equalsIgnoreCase(me())) pick(c);
		else if (c >= ROCK && c <= SCISSORS && theirChoice < 0) theirPeek = c;
	}

	@Override
	protected void onOwnData(JsonObject data) {
		if ("rematch".equals(data.has("type") ? data.get("type").getAsString() : "")
				&& data.get("match") != null && data.get("match").getAsInt() == match) requestRematch();
	}

	/** Reveals our choice once both commitments are in. */
	private void maybeReveal() {
		if (myChoice < 0 || theirHash == null || revealSent) return;
		revealSent = true;
		JsonObject d = new JsonObject();
		d.addProperty("type", "reveal");
		d.addProperty("choice", myChoice);
		d.addProperty("nonce", myNonce);
		d.addProperty("round", seq);
		sendData(d);
	}

	private void resolve() {
		int diff = Math.floorMod(myChoice - theirChoice, 3);
		Outcome outcome = diff == 0 ? Outcome.TIE : (diff == 1 ? Outcome.WIN : Outcome.LOSS);
		lastThrow = new Throw(myChoice, theirChoice, outcome, MinigamesClient.now());
		if (outcome == Outcome.WIN) myScore++;
		if (outcome == Outcome.LOSS) theirScore++;

		// move straight on to the next throw so the opponent's next commit is never dropped;
		// the screen holds the reveal animation for a moment before letting us pick again
		seq++;
		myChoice = -1;
		myNonce = null;
		revealSent = false;
		theirHash = null;
		theirChoice = -1;
		theirPeek = -1;

		if (myScore >= WINS_NEEDED || theirScore >= WINS_NEEDED) {
			matchOver = true;
			overAt = MinigamesClient.now();
			boolean won = myScore >= WINS_NEEDED;
			if (won) myMatchWins++;
			else theirMatchWins++;
			if (recordedMatch != match && !isEnded()) {
				recordedMatch = match;
				recordStat(opponent(), won ? Stats.Result.WIN : Stats.Result.LOSS);
				if (won) reportWin(match);
			}
		}
	}

	@Override
	protected String winScore() {
		return myScore + "-" + theirScore;
	}

	private void newMatch() {
		wagerNextRound();
		match++;
		myScore = 0;
		theirScore = 0;
		matchOver = false;
		overAt = 0;
		lastThrow = null;
		iWantRematch = false;
		theyWantRematch = false;
	}

	private static String hash(int choice, String nonce) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(md.digest((choice + ":" + nonce).getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
