package dev.minigames.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * A chess match. Both clients run the full rules in {@link ChessPosition} and check every move they
 * receive; an illegal one ends the match. The round starter plays White; colors swap on rematch.
 */
public final class ChessSession extends GameSession {
	public enum Outcome { WIN, LOSS, DRAW }

	private ChessPosition pos = ChessPosition.start();
	private final List<String> history = new ArrayList<>();
	private final List<String> sanMoves = new ArrayList<>();
	/** Pieces the local player captured (their pieces) and pieces they captured (ours). */
	private final List<Integer> iCaptured = new ArrayList<>(), theyCaptured = new ArrayList<>();
	private boolean iStartRound;
	private int round = 1;
	private int lastFrom = -1, lastTo = -1;
	private long movedAt;
	private long roundStartedAt = MinigamesClient.now();

	private boolean over;
	private Outcome outcome;
	private String resultText = "";
	private long overAt;

	private boolean iOfferedDraw, theyOfferedDraw;
	private long drawDeclinedAt;
	private boolean iWantRematch, theyWantRematch;
	private int myWins, theirWins, draws;
	private int recordedRound;

	public ChessSession(Info info) {
		super(info);
		this.iStartRound = info.iStart();
		history.add(pos.repetitionKey());
	}

	// ----- state for the screen -----

	public ChessPosition position() {
		return pos;
	}

	public int myColor() {
		return iStartRound ? ChessPosition.WHITE : ChessPosition.BLACK;
	}

	public boolean iAmWhite() {
		return iStartRound;
	}

	public List<String> sanMoves() {
		return Collections.unmodifiableList(sanMoves);
	}

	public List<Integer> iCaptured() {
		return iCaptured;
	}

	public List<Integer> theyCaptured() {
		return theyCaptured;
	}

	public int lastFrom() {
		return lastFrom;
	}

	public int lastTo() {
		return lastTo;
	}

	public long movedAt() {
		return movedAt;
	}

	public long roundStartedAt() {
		return roundStartedAt;
	}

	public boolean isOver() {
		return over;
	}

	public Outcome outcome() {
		return outcome;
	}

	public String resultText() {
		return resultText;
	}

	public long overAt() {
		return overAt;
	}

	public boolean iOfferedDraw() {
		return iOfferedDraw;
	}

	public boolean theyOfferedDraw() {
		return theyOfferedDraw;
	}

	public long drawDeclinedAt() {
		return drawDeclinedAt;
	}

	public boolean iWantRematch() {
		return iWantRematch;
	}

	public boolean theyWantRematch() {
		return theyWantRematch;
	}

	public int myWins() {
		return myWins;
	}

	public int theirWins() {
		return theirWins;
	}

	public int draws() {
		return draws;
	}

	@Override
	public boolean isMyTurn() {
		return !spectating() && canMove();
	}

	private boolean canMove() {
		return !isEnded() && !over && pos.sideToMove() == myColor();
	}

	/** "You", or for spectators the name of the player followed. */
	private String you() {
		return spectating() ? me() : "you";
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		if (over) return resultText;
		if (isMyTurn()) return pos.inCheck(myColor()) ? "Your move (check)" : "Your move";
		return opponent() + "'s move";
	}

	@Override
	protected int replayRound() {
		return round;
	}

	@Override
	protected boolean iStartedRound() {
		return iStartRound;
	}

	// ----- actions -----

	/** Plays a local move. Returns false if it isn't legal (or needs a promotion piece). */
	public boolean play(int from, int to, int promo) {
		if (!canMove()) return false;
		ChessPosition.Move m = pos.findLegal(from, to, promo);
		if (m == null) return false;
		applyMove(m, true);
		theyOfferedDraw = false; // moving instead of answering declines their offer
		JsonObject d = new JsonObject();
		d.addProperty("type", "move");
		d.addProperty("from", ChessPosition.name(from));
		d.addProperty("to", ChessPosition.name(to));
		d.addProperty("promo", promo == 0 ? "" : String.valueOf(Character.toLowerCase(ChessPosition.letter(promo))));
		d.addProperty("round", round);
		sendData(d);
		return true;
	}

	public void resign() {
		if (over || isEnded()) return;
		send("resign");
		finish(Outcome.LOSS, spectating() ? me() + " resigned, " + opponent() + " wins" : "You resigned");
	}

	public void offerDraw() {
		if (over || isEnded() || iOfferedDraw) return;
		iOfferedDraw = true;
		send("draw_offer");
	}

	public void acceptDraw() {
		if (over || isEnded() || !theyOfferedDraw) return;
		send("draw_accept");
		finish(Outcome.DRAW, "Draw agreed");
	}

	public void declineDraw() {
		if (!theyOfferedDraw) return;
		theyOfferedDraw = false;
		send("draw_decline");
	}

	public void requestRematch() {
		if (!over || iWantRematch || isEnded()) return;
		iWantRematch = true;
		send("rematch");
		if (theyWantRematch) newRound();
	}

	private void send(String type) {
		JsonObject d = new JsonObject();
		d.addProperty("type", type);
		d.addProperty("round", round);
		sendData(d);
	}

	@Override
	public void onData(JsonObject data) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		switch (type) {
			case "move" -> {
				if (over) return;
				int from = ChessPosition.parse(str(data, "from"));
				int to = ChessPosition.parse(str(data, "to"));
				int promo = switch (str(data, "promo")) {
					case "q" -> ChessPosition.QUEEN;
					case "r" -> ChessPosition.ROOK;
					case "b" -> ChessPosition.BISHOP;
					case "n" -> ChessPosition.KNIGHT;
					default -> 0;
				};
				ChessPosition.Move m = pos.sideToMove() == myColor() || from < 0 || to < 0 ? null : pos.findLegal(from, to, promo);
				if (m == null) {
					MinigamesClient.state().abort(this, "Opponent's move didn't verify");
					return;
				}
				iOfferedDraw = false; // they moved instead of accepting
				applyMove(m, false);
				MinigamesClient.state().onOpponentMoved(this);
			}
			case "resign" -> {
				if (!over) finish(Outcome.WIN, opponent() + " resigned, " + you() + (spectating() ? " wins" : " win"));
			}
			case "draw_offer" -> {
				if (!over) {
					theyOfferedDraw = true;
					dev.minigames.Sounds.gameAlert();
				}
			}
			case "draw_accept" -> {
				if (!over && iOfferedDraw) finish(Outcome.DRAW, "Draw agreed");
			}
			case "draw_decline" -> {
				if (iOfferedDraw) {
					iOfferedDraw = false;
					drawDeclinedAt = MinigamesClient.now();
				}
			}
			case "rematch" -> {
				if (!over) return;
				theyWantRematch = true;
				if (iWantRematch) newRound();
				else MinigamesClient.state().onRematchRequested(this);
			}
			default -> {
			}
		}
	}

	@Override
	protected void onOwnData(JsonObject data) {
		if (!data.has("round") || data.get("round").getAsInt() != round) return;
		switch (str(data, "type")) {
			case "move" -> {
				int promo = switch (str(data, "promo")) {
					case "q" -> ChessPosition.QUEEN;
					case "r" -> ChessPosition.ROOK;
					case "b" -> ChessPosition.BISHOP;
					case "n" -> ChessPosition.KNIGHT;
					default -> 0;
				};
				play(ChessPosition.parse(str(data, "from")), ChessPosition.parse(str(data, "to")), promo);
			}
			case "resign" -> resign();
			case "draw_offer" -> offerDraw();
			case "draw_accept" -> acceptDraw();
			case "draw_decline" -> declineDraw();
			case "rematch" -> requestRematch();
			default -> {
			}
		}
	}

	/** Positions so far this game (for the computer player's repetition check). */
	public List<String> historyCopy() {
		return new ArrayList<>(history);
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private void applyMove(ChessPosition.Move m, boolean mine) {
		String san = pos.san(m);
		int captured = pos.capturedBy(m);
		if (captured != ChessPosition.EMPTY) (mine ? iCaptured : theyCaptured).add(captured);
		pos.apply(m);
		sanMoves.add(san);
		history.add(pos.repetitionKey());
		lastFrom = m.from();
		lastTo = m.to();
		movedAt = MinigamesClient.now();
		checkEnd();
	}

	private void checkEnd() {
		int toMove = pos.sideToMove();
		if (pos.legalMoves().isEmpty()) {
			if (pos.inCheck(toMove)) {
				boolean iWon = toMove != myColor();
				finish(iWon ? Outcome.WIN : Outcome.LOSS, iWon ? "Checkmate, " + you() + (spectating() ? " wins" : " win") : "Checkmate, " + opponent() + " wins");
			} else {
				finish(Outcome.DRAW, "Stalemate");
			}
			return;
		}
		if (pos.insufficientMaterial()) {
			finish(Outcome.DRAW, "Draw: insufficient material");
		} else if (pos.halfmoveClock() >= 100) {
			finish(Outcome.DRAW, "Draw: 50-move rule");
		} else if (Collections.frequency(history, history.get(history.size() - 1)) >= 3) {
			finish(Outcome.DRAW, "Draw by threefold repetition");
		}
	}

	private void finish(Outcome o, String text) {
		if (over) return;
		over = true;
		outcome = o;
		resultText = text;
		overAt = MinigamesClient.now();
		iOfferedDraw = false;
		theyOfferedDraw = false;
		switch (o) {
			case WIN -> myWins++;
			case LOSS -> theirWins++;
			case DRAW -> draws++;
		}
		if (recordedRound != round && !isEnded()) {
			recordedRound = round;
			recordStat(opponent(),
					o == Outcome.WIN ? Stats.Result.WIN : o == Outcome.LOSS ? Stats.Result.LOSS : Stats.Result.DRAW);
			if (o == Outcome.WIN) reportWin(round);
		}
	}

	private void newRound() {
		wagerNextRound();
		pos = ChessPosition.start();
		history.clear();
		history.add(pos.repetitionKey());
		sanMoves.clear();
		iCaptured.clear();
		theyCaptured.clear();
		iStartRound = !iStartRound;
		round++;
		lastFrom = lastTo = -1;
		movedAt = 0;
		over = false;
		outcome = null;
		resultText = "";
		overAt = 0;
		iOfferedDraw = theyOfferedDraw = false;
		iWantRematch = theyWantRematch = false;
		roundStartedAt = MinigamesClient.now();
	}
}
