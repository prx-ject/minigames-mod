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
 * Coinflip against a friend: one flip a match. The caller (taking turns each match, the inviter first)
 * picks heads or tails; the coin is fair because both players add a secret random bit through
 * commit-reveal (each sends a hash first, and only reveals once both hashes are in), and the coin is
 * the two bits XORed. Neither player can steer it, and a reveal that doesn't match its hash ends the
 * match. Wagers ride on the existing match wager (see {@link GameSession#recordStat}).
 */
public final class CoinflipSession extends GameSession {
	public static final int HEADS = 0, TAILS = 1;
	public static final String[] SIDES = {"Heads", "Tails"};

	/** A finished flip, kept for the animation. */
	public record Flip(int call, boolean iCalled, int face, boolean iWon, long at) {
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private int seq = 1;
	private int call = -1;
	private int myBit = -1, theirBit = -1;
	private String myNonce, myHash, theirHash;
	private boolean committed, revealSent;

	private int match = 1;
	private boolean matchOver;
	private Flip lastFlip;
	private boolean iWantRematch, theyWantRematch;
	private int recordedMatch;
	private int myWins, theirWins;

	public CoinflipSession(Info info) {
		super(info);
	}

	// ----- state for the screen -----

	/** True if the local (or followed) player calls this match's flip. */
	public boolean iCall() {
		return info.iStart() == (match % 2 == 1);
	}

	/** The called side for this flip, or -1 before the call. */
	public int call() {
		return call;
	}

	public boolean canCall() {
		return !spectating() && !isEnded() && !matchOver && iCall() && call < 0;
	}

	/** True while the coin is being decided (called, waiting for both secrets). */
	public boolean flipping() {
		return call >= 0 && !matchOver;
	}

	public boolean isMatchOver() {
		return matchOver;
	}

	public Flip lastFlip() {
		return lastFlip;
	}

	public boolean iWantRematch() {
		return iWantRematch;
	}

	public boolean theyWantRematch() {
		return theyWantRematch;
	}

	/** True once the coin has finished spinning on screen (the result can be shown). */
	public boolean landed() {
		return matchOver && (lastFlip == null || MinigamesClient.now() - lastFlip.at() >= FLIP_MS);
	}

	/** Wins to show: the flip still in the air doesn't count yet. */
	public int shownMyWins() {
		return !landed() && matchOver && lastFlip != null && lastFlip.iWon() ? myWins - 1 : myWins;
	}

	public int shownTheirWins() {
		return !landed() && matchOver && lastFlip != null && !lastFlip.iWon() ? theirWins - 1 : theirWins;
	}

	public int myWins() {
		return myWins;
	}

	public int theirWins() {
		return theirWins;
	}

	@Override
	public boolean isMyTurn() {
		return canCall();
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		if (matchOver && !landed()) return "Flipping...";
		if (matchOver) return lastFlip != null && lastFlip.iWon() ? "You won the flip" : opponent() + " won the flip";
		if (call < 0) return iCall() ? "Call heads or tails" : opponent() + " is calling";
		return "Flipping...";
	}

	// ----- actions -----

	/** The caller picks a side; the coin starts flipping. */
	public void callSide(int side) {
		if (!canCall() || side < HEADS || side > TAILS) return;
		call = side;
		JsonObject d = new JsonObject();
		d.addProperty("type", "call");
		d.addProperty("side", side);
		d.addProperty("round", seq);
		sendData(d);
		commit();
	}

	public void requestRematch() {
		if (!matchOver || iWantRematch || isEnded() || spectating()) return;
		iWantRematch = true;
		JsonObject d = new JsonObject();
		d.addProperty("type", "rematch");
		d.addProperty("match", match);
		sendData(d);
		if (theyWantRematch) newMatch();
	}

	/** Sends the hash of a fresh secret bit (players only). */
	private void commit() {
		if (committed || spectating()) return;
		committed = true;
		myBit = RANDOM.nextInt(2);
		byte[] n = new byte[16];
		RANDOM.nextBytes(n);
		myNonce = HexFormat.of().formatHex(n);
		JsonObject d = new JsonObject();
		d.addProperty("type", "commit");
		d.addProperty("hash", hash(myBit, myNonce));
		d.addProperty("round", seq);
		sendData(d);
		maybeReveal();
	}

	private void maybeReveal() {
		if (!committed || theirHash == null || revealSent) return;
		revealSent = true;
		JsonObject d = new JsonObject();
		d.addProperty("type", "reveal");
		d.addProperty("bit", myBit);
		d.addProperty("nonce", myNonce);
		d.addProperty("round", seq);
		sendData(d);
		maybeResolve();
	}

	@Override
	public void onData(JsonObject data) {
		handle(data, false);
	}

	/** Spectators: the followed player's own messages. */
	@Override
	protected void onOwnData(JsonObject data) {
		handle(data, true);
	}

	private void handle(JsonObject data, boolean mine) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		if (type.equals("rematch")) {
			if (data.get("match") == null || data.get("match").getAsInt() != match || !matchOver) return;
			if (mine) {
				iWantRematch = true;
			} else {
				theyWantRematch = true;
				if (!iWantRematch && !spectating()) MinigamesClient.state().onRematchRequested(this);
			}
			if (iWantRematch && theyWantRematch) newMatch();
			return;
		}
		if (data.get("round") == null || data.get("round").getAsInt() != seq || matchOver) return;
		switch (type) {
			case "call" -> {
				int side = data.has("side") ? data.get("side").getAsInt() : -1;
				if (call >= 0 || side < HEADS || side > TAILS) return;
				// only the caller may call
				if (mine != iCall()) return;
				call = side;
				if (!mine) {
					MinigamesClient.state().onOpponentMoved(this);
					commit();
				}
			}
			case "commit" -> {
				if (!data.has("hash")) return;
				if (mine) {
					if (myHash == null) myHash = data.get("hash").getAsString();
				} else if (theirHash == null) {
					theirHash = data.get("hash").getAsString();
					maybeReveal();
				}
			}
			case "reveal" -> {
				int bit = data.has("bit") ? data.get("bit").getAsInt() : -1;
				String nonce = data.has("nonce") ? data.get("nonce").getAsString() : "";
				if (mine) {
					if (myBit >= 0 || myHash == null) return;
					if ((bit != 0 && bit != 1) || !hash(bit, nonce).equals(myHash)) return;
					myBit = bit;
				} else {
					if (theirBit >= 0 || theirHash == null) return;
					if ((bit != 0 && bit != 1) || !hash(bit, nonce).equals(theirHash)) {
						if (!spectating()) MinigamesClient.state().abort(this, "Opponent's coin didn't verify");
						return;
					}
					theirBit = bit;
				}
				maybeResolve();
			}
			default -> {
			}
		}
	}

	private void maybeResolve() {
		if (call < 0 || myBit < 0 || theirBit < 0 || matchOver) return;
		if (!spectating() && !revealSent) return;
		int face = myBit ^ theirBit;
		boolean callerWins = face == call;
		boolean won = iCall() == callerWins;
		lastFlip = new Flip(call, iCall(), face, won, MinigamesClient.now());
		matchOver = true;
		seq++;
		if (won) myWins++;
		else theirWins++;
		if (recordedMatch != match && !isEnded()) {
			recordedMatch = match;
			// the result lands with the coin: the screen holds it back until the animation ends
			MinigamesClient.runLater(FLIP_MS, () -> {
				recordStat(opponent(), won ? Stats.Result.WIN : Stats.Result.LOSS);
				if (won) reportWin(match);
			});
		}
	}

	/** How long the coin spins on screen. */
	public static final long FLIP_MS = 1800;

	private void newMatch() {
		wagerNextRound();
		match++;
		call = -1;
		myBit = theirBit = -1;
		myNonce = myHash = theirHash = null;
		committed = revealSent = false;
		matchOver = false;
		iWantRematch = theyWantRematch = false;
	}

	@Override
	protected String winScore() {
		return null;
	}

	private static String hash(int bit, String nonce) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(md.digest(("coin:" + bit + ":" + nonce).getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
