package dev.minigames.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.minigames.ui.BattleshipScreen;
import dev.minigames.ui.BlackjackScreen;
import dev.minigames.ui.BattleshipTeamScreen;
import dev.minigames.ui.ChessScreen;
import dev.minigames.ui.CoinflipScreen;
import dev.minigames.ui.ColorburstScreen;
import dev.minigames.ui.SnakeScreen;
import dev.minigames.ui.MinesScreen;
import dev.minigames.ui.PlinkoScreen;
import dev.minigames.ui.ScratchScreen;
import dev.minigames.ui.HiLoScreen;
import dev.minigames.ui.TrioScreen;
import dev.minigames.ui.WheelScreen;
import dev.minigames.ui.SlotsScreen;
import dev.minigames.ui.RouletteScreen;
import dev.minigames.ui.HoldemScreen;
import dev.minigames.ui.Connect4Screen;
import dev.minigames.ui.RpsScreen;
import dev.minigames.ui.TicTacToeScreen;
import dev.minigames.ui.UpdraftScreen;
import dev.minigames.ui.WordweaveScreen;

/** All mini games the mod knows. Add new ones here. */
public final class Games {
	private static final List<MiniGame> ALL = new ArrayList<>();

	public static final MiniGame TIC_TAC_TOE = register(new MiniGame(
			"tictactoe",
			"Tic Tac Toe",
			"Three in a row wins",
			0xFF7C5CFF,
			TicTacToeSession::new,
			session -> new TicTacToeScreen((TicTacToeSession) session)));

	public static final MiniGame CONNECT_4 = register(new MiniGame(
			"connect4",
			"Connect 4",
			"Drop discs, four in a row",
			0xFF4FC3F7,
			Connect4Session::new,
			session -> new Connect4Screen((Connect4Session) session)));

	public static final MiniGame ROCK_PAPER_SCISSORS = register(new MiniGame(
			"rps",
			"Rock Paper Scissors",
			"Best of 3, fair reveal",
			0xFFFF6B9A,
			RpsSession::new,
			session -> new RpsScreen((RpsSession) session)));

	public static final MiniGame BATTLESHIP = register(new MiniGame(
			"battleship",
			"Battleship",
			"Hide your fleet, sink theirs",
			0xFF3DDC97,
			// a group lobby of four plays 2v2; everything else is the classic 1-on-1
			info -> info.players().size() > 2 ? new BattleshipTeamSession(info) : new BattleshipSession(info),
			session -> session instanceof BattleshipTeamSession team
					? new BattleshipTeamScreen(team)
					: new BattleshipScreen((BattleshipSession) session)));

	public static final MiniGame CHESS = register(new MiniGame(
			"chess",
			"Chess",
			"Full rules, checkmate wins",
			0xFFFFB547,
			ChessSession::new,
			session -> new ChessScreen((ChessSession) session)));

	public static final MiniGame WORDWEAVE = register(new MiniGame(
			"wordweave",
			"Wordweave",
			"Weave words on a shared board",
			0xFFE9C46A,
			WordweaveSession::new,
			session -> new WordweaveScreen((WordweaveSession) session)));

	public static final MiniGame BLACKJACK = register(new MiniGame(
			"blackjack",
			"Blackjack",
			"Beat the house to 21",
			0xFF2EC4B6,
			BlackjackSession::new,
			session -> new BlackjackScreen((BlackjackSession) session)));

	public static final MiniGame COLORBURST = register(new MiniGame(
			"colorburst",
			"Colorburst",
			"Match colours and numbers, empty your hand",
			0xFFFF7A6B,
			ColorburstSession::new,
			session -> new ColorburstScreen((ColorburstSession) session)));

	/** Solo only: opens straight away, has no session, and keeps a high score table on the relay. */
	public static final MiniGame UPDRAFT = register(new MiniGame(
			"updraft",
			"Updraft",
			"Glide through the light gates",
			UpdraftScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Updraft is a solo game");
			},
			session -> new UpdraftScreen()));

	/** Casino: a friend match (one flip, wagerable); the Casino tab also has a solo flip against the house. */
	public static final MiniGame COINFLIP = register(new MiniGame(
			"coinflip",
			"Coinflip",
			"Call it, flip it, double or nothing",
			CoinflipScreen.ACCENT,
			CoinflipSession::new,
			session -> new CoinflipScreen((CoinflipSession) session)));

	/** Solo only, like Updraft. */
	public static final MiniGame SNAKE = register(new MiniGame(
			"snake",
			"Snake",
			"Eat, grow, don't bite yourself",
			SnakeScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Snake is a solo game");
			},
			session -> new SnakeScreen()));

	/** Casino, solo: opens straight away; the relay runs it and keeps the chips. */
	public static final MiniGame MINES = register(new MiniGame(
			"mines",
			"Mines",
			"Find gems, dodge mines, cash out",
			MinesScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Mines is a solo game");
			},
			session -> new MinesScreen()));

	/** Casino, solo, like Mines. */
	public static final MiniGame PLINKO = register(new MiniGame(
			"plinko",
			"Plinko",
			"Drop balls through the pegs",
			PlinkoScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Plinko is a solo game");
			},
			session -> new PlinkoScreen()));

	/** Casino, solo, like Mines: the relay prints each ticket. */
	public static final MiniGame SCRATCH = register(new MiniGame(
			"scratch",
			"Scratch-offs",
			"Scratch the foil, match three",
			ScratchScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Scratch-offs are a solo game");
			},
			session -> ScratchScreen.plain()));

	/** Casino, solo, like Mines; the jackpot is shared by everyone on the relay. */
	public static final MiniGame SLOTS = register(new MiniGame(
			"slots",
			"Slots",
			"Spin for the shared jackpot",
			SlotsScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Slots is a solo game");
			},
			session -> new SlotsScreen()));

	/** Casino: one table on the relay shared by everyone who has it open. */
	public static final MiniGame ROULETTE = register(new MiniGame(
			"roulette",
			"Roulette",
			"Bet with friends on the same spin",
			RouletteScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Roulette has no matches");
			},
			session -> new RouletteScreen()));

	/** Casino, group: 2 to 4 players at one table; each buys in from their wallet and cashes out on leaving. */
	public static final MiniGame HOLDEM = register(new MiniGame(
			"holdem",
			"Texas Hold'em",
			"Play poker with friends' chips",
			HoldemScreen.ACCENT,
			HoldemSession::new,
			session -> new HoldemScreen((HoldemSession) session)));

	/** Casino, solo, like Mines: the relay deals and judges each guess. */
	public static final MiniGame HILO = register(new MiniGame(
			"hilo",
			"Hi-Lo",
			"Higher or lower, cash out any time",
			HiLoScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Hi-Lo is a solo game");
			},
			session -> new HiLoScreen()));

	/** Casino, solo: a free spin a day, or pay to spin. */
	public static final MiniGame WHEEL = register(new MiniGame(
			"wheel",
			"Prize Wheel",
			"A free spin every day",
			WheelScreen.ACCENT,
			info -> {
				throw new IllegalStateException("The Prize Wheel is a solo game");
			},
			session -> new WheelScreen()));

	/** Casino, solo: our own three card poker against the dealer. */
	public static final MiniGame TRIO = register(new MiniGame(
			"trio",
			"Trio Poker",
			"Three cards against the dealer",
			TrioScreen.ACCENT,
			info -> {
				throw new IllegalStateException("Trio Poker is a solo game");
			},
			session -> new TrioScreen()));

	/** Casino, solo: lottery tickets are scratch-offs too, so this opens the Scratch-offs screen on them. */
	public static final MiniGame LOTTERY = register(new MiniGame(
			"lottery",
			"Lottery",
			"Scratch for the shared pot",
			0xFFFFC83D,
			info -> {
				throw new IllegalStateException("The lottery is solo");
			},
			session -> ScratchScreen.lottery()));

	private Games() {
	}

	/** Games played alone, with no invites, matches or W/L record. */
	public static boolean isSolo(MiniGame game) {
		return game == UPDRAFT || game == SNAKE || game == MINES || game == PLINKO || game == SLOTS || game == ROULETTE || game == SCRATCH
				|| game == HILO || game == WHEEL || game == TRIO || game == LOTTERY;
	}

	public static MiniGame register(MiniGame game) {
		ALL.add(game);
		return game;
	}

	public static List<MiniGame> all() {
		return Collections.unmodifiableList(ALL);
	}

	public static MiniGame byId(String id) {
		for (MiniGame g : ALL) {
			if (g.id().equals(id)) return g;
		}
		return null;
	}
}
