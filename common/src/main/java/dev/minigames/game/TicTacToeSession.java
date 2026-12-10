package dev.minigames.game;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * Tic tac toe rules. Both players run the same rules, so the relay just passes moves along.
 * The player who starts a round plays X. Starts alternate on each rematch.
 */
public final class TicTacToeSession extends GameSession {
	public static final int EMPTY = 0, X = 1, O = 2;
	private static final int[][] LINES = {
			{0, 1, 2}, {3, 4, 5}, {6, 7, 8},
			{0, 3, 6}, {1, 4, 7}, {2, 5, 8},
			{0, 4, 8}, {2, 4, 6}};

	private final int[] board = new int[9];
	private final long[] placedAt = new long[9];
	private int lastPlaced = -1;
	private boolean iStartRound;
	private int turn = X;
	private int round = 1;
	private int winner = EMPTY;
	private boolean draw;
	private int[] winLine;
	private long overAt;

	private boolean iWantRematch;
	private boolean theyWantRematch;
	private long roundStartedAt = MinigamesClient.now();

	private int myWins, theirWins, draws;
	/** Round number last written to the scoreboard, so a round is never counted twice. */
	private int recordedRound;

	public TicTacToeSession(Info info) {
		super(info);
		this.iStartRound = info.iStart();
	}

	// ----- state for the screen -----

	public int cell(int i) {
		return board[i];
	}

	public long placedAt(int i) {
		return placedAt[i];
	}

	public int lastPlaced() {
		return lastPlaced;
	}

	public int myMark() {
		return iStartRound ? X : O;
	}

	public int theirMark() {
		return iStartRound ? O : X;
	}

	public int turnMark() {
		return turn;
	}

	public boolean isOver() {
		return winner != EMPTY || draw;
	}

	public boolean iWon() {
		return winner != EMPTY && winner == myMark();
	}

	public boolean theyWon() {
		return winner != EMPTY && winner == theirMark();
	}

	public boolean isDraw() {
		return draw;
	}

	public int[] winLine() {
		return winLine;
	}

	public long overAt() {
		return overAt;
	}

	public long roundStartedAt() {
		return roundStartedAt;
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
		return !isEnded() && !isOver() && turn == myMark();
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		if (iWon()) return "You won";
		if (theyWon()) return opponent() + " won";
		if (draw) return "Draw";
		return isMyTurn() ? "Your turn" : opponent() + "'s turn";
	}

	// ----- actions -----

	/** Places the local player's mark. Returns false if the move isn't allowed. */
	public boolean play(int i) {
		if (!canMove() || i < 0 || i > 8 || board[i] != EMPTY) return false;
		place(i, myMark());
		JsonObject d = new JsonObject();
		d.addProperty("type", "move");
		d.addProperty("cell", i);
		d.addProperty("round", round);
		sendData(d);
		return true;
	}

	public void requestRematch() {
		if (!isOver() || iWantRematch || isEnded()) return;
		iWantRematch = true;
		JsonObject d = new JsonObject();
		d.addProperty("type", "rematch");
		d.addProperty("round", round);
		sendData(d);
		if (theyWantRematch) newRound();
	}

	@Override
	public void onData(JsonObject data) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		switch (type) {
			case "move" -> {
				int i = data.has("cell") ? data.get("cell").getAsInt() : -1;
				if (isOver() || turn != theirMark() || i < 0 || i > 8 || board[i] != EMPTY) return;
				place(i, theirMark());
				MinigamesClient.state().onOpponentMoved(this);
			}
			case "rematch" -> {
				if (!isOver()) return;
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
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		if (type.equals("move") && data.has("cell")) play(data.get("cell").getAsInt());
		else if (type.equals("rematch")) requestRematch();
	}

	private void place(int i, int mark) {
		board[i] = mark;
		placedAt[i] = MinigamesClient.now();
		lastPlaced = i;
		turn = mark == X ? O : X;
		checkOver();
	}

	private void checkOver() {
		for (int[] line : LINES) {
			int a = board[line[0]];
			if (a != EMPTY && a == board[line[1]] && a == board[line[2]]) {
				winner = a;
				winLine = line;
				overAt = MinigamesClient.now();
				if (a == myMark()) myWins++;
				else theirWins++;
				recordRound(a == myMark() ? Stats.Result.WIN : Stats.Result.LOSS);
				return;
			}
		}
		for (int c : board) {
			if (c == EMPTY) return;
		}
		draw = true;
		overAt = MinigamesClient.now();
		draws++;
		recordRound(Stats.Result.DRAW);
	}

	/** Adds the finished round to the all-time scoreboard, once per round. */
	private void recordRound(Stats.Result result) {
		if (recordedRound == round || isEnded()) return;
		recordedRound = round;
		recordStat(opponent(), result);
		if (result == Stats.Result.WIN) reportWin(round);
	}

	private void newRound() {
		wagerNextRound();
		java.util.Arrays.fill(board, EMPTY);
		java.util.Arrays.fill(placedAt, 0L);
		lastPlaced = -1;
		iStartRound = !iStartRound;
		turn = X;
		round++;
		winner = EMPTY;
		draw = false;
		winLine = null;
		overAt = 0;
		iWantRematch = false;
		theyWantRematch = false;
		roundStartedAt = MinigamesClient.now();
	}
}
