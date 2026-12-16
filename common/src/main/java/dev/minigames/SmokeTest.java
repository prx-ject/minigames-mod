package dev.minigames;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import dev.minigames.game.Games;
import dev.minigames.mc.Mc;
import dev.minigames.ui.ItemPopupScreen;
import dev.minigames.ui.MenuScreen;
import dev.minigames.ui.SnakeScreen;
import dev.minigames.ui.UpdraftScreen;

/**
 * Screenshot check for CI, on only with -Dminigames.smoketest=true (never in normal play): once the
 * game has loaded it opens each menu tab and the game screens against the computer, then (where
 * the build supports it) makes a throwaway creative world for the in-world features. It saves a
 * screenshot of each step, then quits. It stays offline: no relay, no update check.
 */
public final class SmokeTest {
	public static final boolean ON = Boolean.getBoolean("minigames.smoketest");
	/** Ticks to wait for the title screen, then between steps (open animations take well under a second). */
	private static final int STARTUP_TICKS = 200, STEP_TICKS = 40;

	/** Each step returns true when it's done; the next one starts STEP_TICKS later. */
	private static final List<BooleanSupplier> STEPS = new ArrayList<>();
	private static int tick, next = STARTUP_TICKS, index, waited;
	private static MenuScreen menu;

	private SmokeTest() {
	}

	private static void step(Runnable r) {
		STEPS.add(() -> {
			r.run();
			return true;
		});
	}

	private static void shot(String name) {
		step(() -> {
			MinigamesClient.LOGGER.info("Minigames smoke test: screenshot {}", name);
			Mc.screenshot("minigames-" + name);
		});
	}

	private static void game(dev.minigames.game.MiniGame g, String name) {
		step(() -> MinigamesClient.state().startVsAi(g, 1));
		shot(name);
	}

	static {
		step(() -> Mc.setScreen(menu = new MenuScreen()));
		shot("menu-first");
		step(() -> {
			// the Play and Casino tabs as they look online: friends, a wallet and the Casino top 5
			MenuScreen.previewOnline = true;
			MinigamesState st = MinigamesClient.state();
			String me = MinigamesState.myName();
			st.onMessage(json("{\"t\":\"online\",\"players\":[{\"name\":\"Steve\",\"uuid\":\"\"},{\"name\":\"Alex\",\"uuid\":\"\"},{\"name\":\"Mira\",\"uuid\":\"\"}]}"));
			st.onMessage(json("{\"t\":\"chips\",\"chips\":2450,\"refill\":100}"));
			st.onMessage(json("{\"t\":\"leaderboard\",\"game\":\"casino\",\"entries\":[{\"rank\":1,\"name\":\"Mira\",\"score\":8920},"
					+ "{\"rank\":2,\"name\":\"Steve\",\"score\":6105},{\"rank\":3,\"name\":\"Alex\",\"score\":3330},"
					+ "{\"rank\":4,\"name\":\"" + me + "\",\"score\":2450},{\"rank\":5,\"name\":\"Jonah\",\"score\":1210}],\"you\":{\"rank\":4,\"score\":2450}}"));
			MinigamesClient.config().notePlayed("chess");
			MinigamesClient.config().notePlayed("colorburst");
			MinigamesClient.config().notePlayed("updraft");
			menu.showTab(0);
		});
		shot("menu-play");
		step(() -> menu.showTab(1));
		shot("menu-casino");
		step(() -> {
			// a wagered invite waiting, and the bet picker under Friends
			MinigamesClient.state().onMessage(json("{\"t\":\"invite\",\"id\":\"w1\",\"from\":\"Steve\",\"game\":\"chess\",\"wager\":250}"));
			menu.showTab(0);
		});
		shot("menu-wager");
		step(() -> {
			dev.minigames.ui.ProfileScreen.preview = true;
			MinigamesClient.state().profiles().onProfile(json("{\"t\":\"profile\",\"name\":\"Mira\",\"known\":true,\"online\":true,"
					+ "\"playing\":\"chess\",\"chips\":8920,\"chipsRank\":1,\"totalWins\":57,\"favourite\":\"chess\",\"jamesTime\":754,"
					+ "\"wins\":{\"chess\":21,\"connect4\":14,\"tictactoe\":9,\"battleship_team\":6,\"wordweave\":5,\"rps\":2},"
					+ "\"bests\":{\"updraft\":48,\"snake\":112},\"plays\":{\"chess\":40}}"));
			Mc.setScreen(new dev.minigames.ui.ProfileScreen("Mira", menu));
		});
		shot("profile");
		step(() -> {
			// replays of the last Chess and Connect 4 games in the Watch tab
			String me = MinigamesState.myName();
			java.util.List<Replays.Entry> chess = new java.util.ArrayList<>();
			String[][] mate = {{"e2", "e4"}, {"e7", "e5"}, {"f1", "c4"}, {"b8", "c6"}, {"d1", "h5"}, {"g8", "f6"}, {"h5", "f7"}};
			for (int i = 0; i < mate.length; i++) {
				chess.add(new Replays.Entry(i % 2 == 0 ? me : "Mira", json("{\"type\":\"move\",\"from\":\"" + mate[i][0] + "\",\"to\":\"" + mate[i][1]
						+ "\",\"promo\":\"\",\"round\":1}")));
			}
			Replays.putForPreview(new Replays.Replay("chess", me, "Mira", true, chess, System.currentTimeMillis() - 3_600_000L, "win", false));
			java.util.List<Replays.Entry> c4 = new java.util.ArrayList<>();
			int[] cols = {3, 3, 2, 2, 4, 4, 1};
			for (int i = 0; i < cols.length; i++) {
				c4.add(new Replays.Entry(i % 2 == 0 ? "Steve" : me, json("{\"type\":\"move\",\"col\":" + cols[i] + ",\"round\":1}")));
			}
			Replays.putForPreview(new Replays.Replay("connect4", me, "Steve", false, c4, System.currentTimeMillis() - 600_000L, "loss", false));
			Mc.setScreen(menu);
			menu.showTab(2);
		});
		shot("menu-watch-replays");
		step(() -> {
			Replays.Replay r = Replays.get("chess");
			Mc.setScreen(Games.CHESS.screens().apply(ReplayPlayer.build(r, 5, false)));
		});
		shot("replay-chess");
		step(() -> {
			Replays.Replay r = Replays.get("connect4");
			Mc.setScreen(Games.CONNECT_4.screens().apply(ReplayPlayer.build(r, r.entries().size(), false)));
		});
		shot("replay-connect4");
		step(() -> {
			dev.minigames.ui.AdminScreen.previewTab(0, "Steve");
			Mc.setScreen(new dev.minigames.ui.AdminScreen());
		});
		shot("admin-players");
		step(() -> {
			dev.minigames.ui.AdminScreen.previewSound("creeper", "minecraft:entity.creeper.primed");
			Mc.setScreen(new dev.minigames.ui.AdminScreen());
		});
		shot("admin-sound");
		step(() -> {
			dev.minigames.ui.AdminScreen.previewTab(3, "");
			Mc.setScreen(new dev.minigames.ui.AdminScreen());
		});
		shot("admin-server");
		step(() -> {
			dev.minigames.ui.AdminScreen.previewTab(1, "");
			Mc.setScreen(new dev.minigames.ui.AdminScreen());
		});
		shot("admin-matches");
		step(() -> {
			dev.minigames.ui.AdminScreen.previewTab(5, "");
			Mc.setScreen(new dev.minigames.ui.AdminScreen());
		});
		shot("admin-staff");
		step(() -> dev.minigames.ui.AdminScreen.preview = false);
		step(() -> Mc.setScreen(menu));
		step(() -> {
			dev.minigames.ui.ProfileScreen.preview = false;
			Mc.setScreen(menu);
			MenuScreen.previewOnline = false;
			MinigamesClient.state().onMessage(json("{\"t\":\"online\",\"players\":[]}"));
		});
		step(() -> menu.showTab(3));
		shot("menu-scoreboard");
		step(() -> fakeChat(1));
		step(() -> menu.showTab(4));
		shot("menu-chat");
		step(() -> Mc.setScreen(new ItemPopupScreen(menu, sword(), "Steve")));
		shot("item-popup");
		step(() -> Mc.setScreen(menu));
		step(() -> {
			MinigamesClient.state().onMessage(json("{\"t\":\"music\",\"ok\":true,\"status\":\"ready\",\"votes\":1,\"need\":2,\"limit\":3,\"listeners\":3,"
					+ "\"now\":{\"id\":\"x\",\"title\":\"Midnight Drive\",\"artist\":\"Neon Coast\",\"dur\":214,\"by\":\"Steve\",\"state\":\"ready\",\"pos\":83000},"
					+ "\"queue\":[{\"id\":\"a\",\"title\":\"Paper Planes\",\"artist\":\"Skyline\",\"dur\":187,\"by\":\"Alex\",\"state\":\"ready\"}]}"));
			menu.showTab(5);
		});
		shot("menu-music");
		step(() -> menu.showTab(6));
		shot("menu-settings");
		// the experimental layout: every view, then each Settings section
		step(() -> {
			MinigamesClient.config().experimentalUi = true;
			MenuScreen.previewOnline = true;
			Mc.setScreen(menu = new MenuScreen());
			menu.showTab(0);
		});
		shot("exp-play");
		String[] expViews = {"casino", "watch", "scores", "chat", "music", "settings"};
		for (int i = 0; i < expViews.length; i++) {
			int tab = i + 1;
			step(() -> menu.showTab(tab));
			shot("exp-" + expViews[i]);
		}
		for (int i = 1; i < 6; i++) {
			int sec = i;
			step(() -> MenuScreen.previewSection(sec));
			shot("exp-settings-" + sec);
		}
		step(() -> {
			MenuScreen.previewSection(0);
			MenuScreen.previewOnline = false;
			menu.showTab(0);
		});
		shot("exp-play-offline");
		game(Games.TIC_TAC_TOE, "tictactoe");
		step(() -> {
			// how a wagered round looks: the pot above the board
			if (Mc.screen() instanceof dev.minigames.ui.GameScreenBase gs) {
				gs.session().setWager(250);
				gs.session().onWager(json("{\"t\":\"wager\",\"id\":\"x\",\"round\":1,\"amount\":250,\"pot\":500,\"state\":\"live\"}"));
			}
		});
		shot("tictactoe-wager");
		game(Games.CONNECT_4, "connect4");
		game(Games.ROCK_PAPER_SCISSORS, "rps");
		game(Games.BLACKJACK, "blackjack");
		game(Games.CHESS, "chess");
		game(Games.WORDWEAVE, "wordweave");
		game(Games.COLORBURST, "colorburst");
		game(Games.BATTLESHIP, "battleship");
		step(() -> Mc.setScreen(new UpdraftScreen()));
		shot("updraft");
		step(() -> Mc.setScreen(new SnakeScreen()));
		shot("snake");
		step(() -> {
			dev.minigames.ui.MinesScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.MinesScreen());
		});
		shot("mines-bet");
		step(() -> MinigamesClient.state().mines().onMines(com.google.gson.JsonParser.parseString(
				"{\"t\":\"mines\",\"id\":\"smoke\",\"bet\":100,\"count\":3,\"picked\":[0,6,12,7],\"state\":\"lost\","
						+ "\"mult\":1.75,\"next\":2.17,\"payout\":0,\"mines\":[8,17,23],\"hit\":8}").getAsJsonObject()));
		shot("mines-lost");
		step(() -> {
			MinigamesClient.state().mines().clear();
			dev.minigames.ui.MinesScreen.preview = false;
			dev.minigames.ui.PlinkoScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.PlinkoScreen());
			// three balls from the relay, as it would send them
			String[] paths = {"[0,1,1,0,1,0,0,1,1,0,1,1]", "[1,1,1,1,0,1,1,1,0,1,1,1]", "[0,0,1,0,0,0,1,0,0,0,0,0]"};
			for (int i = 0; i < paths.length; i++) {
				MinigamesClient.state().plinko().onPlinko(com.google.gson.JsonParser.parseString(
						"{\"t\":\"plinko\",\"seq\":" + (900 + i) + ",\"bet\":10,\"risk\":\"medium\",\"path\":" + paths[i] + ",\"payout\":10}")
						.getAsJsonObject());
			}
		});
		shot("plinko");
		step(() -> {
			dev.minigames.ui.PlinkoScreen.preview = false;
			dev.minigames.ui.CoinflipHouseScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.CoinflipHouseScreen());
			// a few tosses from the relay, as it would send them
			String[] tosses = {"\"side\":\"heads\",\"result\":\"heads\",\"payout\":99", "\"side\":\"heads\",\"result\":\"tails\",\"payout\":0",
					"\"side\":\"tails\",\"result\":\"tails\",\"payout\":99"};
			for (int i = 0; i < tosses.length; i++) {
				MinigamesClient.state().coinflip().onCoinflip(json("{\"t\":\"coinflip\",\"seq\":" + (800 + i) + ",\"bet\":50," + tosses[i] + "}"));
			}
		});
		int[] coinWait = {0};
		STEPS.add(() -> ++coinWait[0] > 45); // let the coin land
		shot("coinflip-house");
		step(() -> {
			dev.minigames.ui.CoinflipHouseScreen.preview = false;
			String me = MinigamesState.myName();
			Mc.setScreen(new dev.minigames.ui.CoinflipScreen(new dev.minigames.game.CoinflipSession(
					new dev.minigames.game.GameSession.Info(Games.COINFLIP, "smoke-coinflip", me, "Steve", true))));
		});
		shot("coinflip-friend");
		step(() -> {
			dev.minigames.ui.ScratchScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.ScratchScreen());
			// a winning ticket (three bells), part scratched
			MinigamesClient.state().scratch().onScratch(com.google.gson.JsonParser.parseString(
					"{\"t\":\"scratch\",\"seq\":1,\"price\":50,\"grid\":[1,0,3,2,1,4,0,2,1],\"win\":1,\"cells\":[0,4,8],"
							+ "\"mult\":2,\"payout\":100}").getAsJsonObject());
			dev.minigames.Scratch sc = MinigamesClient.state().scratch();
			for (int i = 0; i < 6; i++) sc.scratch(2, 3 + i * 2.4f, 18, 4 + i * 2.4f, 2.6f);
			sc.scratch(24, 26, 36, 50, 2.6f);
			sc.scratch(44, 44, 58, 52, 2.6f);
		});
		shot("scratch");
		step(() -> MinigamesClient.state().scratch().revealAll());
		shot("scratch-won");
		step(() -> {
			dev.minigames.ui.HiLoScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.HiLoScreen());
			MinigamesClient.state().hilo().onHilo(com.google.gson.JsonParser.parseString(
					"{\"t\":\"hilo\",\"id\":\"x\",\"bet\":50,\"cards\":[5,20,33,8],\"mult\":2.37,\"wins\":3,\"state\":\"playing\","
							+ "\"hi\":3.2,\"lo\":4.1,\"payout\":0}").getAsJsonObject());
		});
		shot("hilo");
		step(() -> {
			dev.minigames.ui.HiLoScreen.preview = false;
			dev.minigames.ui.TrioScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.TrioScreen());
			MinigamesClient.state().trio().onTrio(com.google.gson.JsonParser.parseString(
					"{\"t\":\"trio\",\"id\":\"y\",\"ante\":50,\"pair\":10,\"cards\":[12,25,3],\"hand\":\"Pair\",\"state\":\"deciding\"}").getAsJsonObject());
		});
		shot("trio");
		step(() -> MinigamesClient.state().trio().onTrio(com.google.gson.JsonParser.parseString(
				"{\"t\":\"trio\",\"id\":\"y\",\"ante\":50,\"pair\":10,\"cards\":[12,25,3],\"hand\":\"Pair\",\"state\":\"done\","
						+ "\"dealer\":[10,22,40],\"dealerHand\":\"High card\",\"played\":true,\"qualifies\":true,\"outcome\":\"win\","
						+ "\"payout\":220,\"bonus\":0,\"pairWin\":20,\"staked\":110}").getAsJsonObject()));
		shot("trio-done");
		step(() -> {
			dev.minigames.ui.TrioScreen.preview = false;
			dev.minigames.ui.WheelScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.WheelScreen());
			MinigamesClient.state().wheel().onWheel(com.google.gson.JsonParser.parseString(
					"{\"t\":\"wheel\",\"seq\":1,\"wedge\":8,\"prize\":500,\"free\":true,\"cost\":300,\"wait\":86000000,\"pot\":48210,\"odds\":10000}").getAsJsonObject());
		});
		shot("wheel");
		int[] wheelWait = {0};
		STEPS.add(() -> ++wheelWait[0] > 120); // let it land
		shot("wheel-landed");
		step(() -> {
			dev.minigames.ui.SchematicsScreen.preview = true;
			dev.minigames.ui.SchematicsScreen.PREVIEW_PLACEMENTS.add(new String[] {"Iron farm", "120", "64", "-340"});
			dev.minigames.ui.SchematicsScreen.PREVIEW_PLACEMENTS.add(new String[] {"Base v3", "-40", "70", "12"});
			MinigamesClient.state().schem().addOfferForPreview(json("{\"t\":\"schem_offer\",\"id\":\"0123456789abcdef01234567\",\"from\":\"Bob\","
					+ "\"name\":\"Sugarcane farm.litematic\",\"size\":48211,\"sha\":\"\",\"placement\":{\"origin\":[200,63,-80]},"
					+ "\"dim\":\"\",\"world\":\"\",\"at\":0}"));
			MinigamesClient.state().schem().showStatus("Shared Iron farm.litematic with 2 players", false);
			Mc.setScreen(new dev.minigames.ui.SchematicsScreen());
		});
		shot("schematics");
		step(SmokeTest::litematicaCheck);
		step(() -> {
			dev.minigames.ui.WheelScreen.preview = false;
			dev.minigames.ui.ShopScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.ShopScreen());
			MinigamesClient.state().shop().onShop(com.google.gson.JsonParser.parseString(
					"{\"t\":\"shop\",\"items\":[{\"id\":\"color_red\",\"kind\":\"color\",\"name\":\"Red name\",\"price\":2500,\"value\":16735324},"
							+ "{\"id\":\"color_rainbow\",\"kind\":\"color\",\"name\":\"Rainbow name\",\"price\":75000,\"value\":-1},"
							+ "{\"id\":\"title_lucky\",\"kind\":\"title\",\"name\":\"Lucky\",\"price\":2500,\"value\":\"Lucky\"},"
							+ "{\"id\":\"back_blue\",\"kind\":\"cardback\",\"name\":\"Blue card backs\",\"price\":2500,\"value\":\"blue\"}],"
							+ "\"owned\":[\"color_red\",\"back_blue\"],\"equipped\":{\"color\":\"color_red\",\"title\":null,\"cardback\":\"back_blue\"}}").getAsJsonObject());
		});
		shot("shop");
		step(() -> {
			dev.minigames.ui.ShopScreen.preview = false;
			dev.minigames.ui.Cards.useBack("");
		});
		step(() -> {
			dev.minigames.ui.ChipHistoryScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.ChipHistoryScreen(null, null));
		});
		shot("chip-history");
		step(() -> Mc.setScreen(new dev.minigames.ui.ChipHistoryScreen("Steve", null)));
		shot("chip-history-player");
		step(() -> dev.minigames.ui.ChipHistoryScreen.preview = false);
		step(() -> {
			MinigamesClient.state().scratch().clear();
			dev.minigames.ui.ScratchScreen.preview = false;
			dev.minigames.ui.SlotsScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.SlotsScreen());
			// coins across the middle row, as the relay would send it
			MinigamesClient.state().slots().onSpin(com.google.gson.JsonParser.parseString(
					"{\"t\":\"slots\",\"bet\":10,\"stops\":[0,7,12],\"lines\":[{\"line\":0,\"symbol\":2,\"count\":3,\"pay\":50}],"
							+ "\"payout\":50,\"jackpotWon\":0,\"jackpot\":1234}").getAsJsonObject());
		});
		STEPS.add(() -> ++waited > 60); // let the reels stop
		shot("slots");
		step(() -> {
			dev.minigames.ui.SlotsScreen.preview = false;
			dev.minigames.ui.RouletteScreen.preview = true;
			Mc.setScreen(new dev.minigames.ui.RouletteScreen());
			// a betting window with my bets and a friend's, as the relay would send it
			String me = MinigamesState.myName();
			MinigamesClient.state().roulette().onRoulette(com.google.gson.JsonParser.parseString(
					"{\"t\":\"roulette\",\"round\":4,\"phase\":\"betting\",\"left\":9000,\"players\":[\"" + me + "\",\"Alex\"],"
							+ "\"bets\":[{\"name\":\"" + me + "\",\"kind\":\"number\",\"value\":17,\"amount\":50},"
							+ "{\"name\":\"" + me + "\",\"kind\":\"red\",\"value\":null,\"amount\":100},"
							+ "{\"name\":\"Alex\",\"kind\":\"dozen\",\"value\":1,\"amount\":200},"
							+ "{\"name\":\"Alex\",\"kind\":\"number\",\"value\":17,\"amount\":10}],"
							+ "\"last\":[32,0,17,8,21,13,4,26]}").getAsJsonObject());
		});
		shot("roulette");
		step(() -> dev.minigames.ui.RouletteScreen.preview = false);
		step(() -> {
			// a Hold'em table on the turn, my move, as the relay would send it (others' cards hidden)
			String me = MinigamesState.myName();
			dev.minigames.game.HoldemSession th = (dev.minigames.game.HoldemSession) Games.HOLDEM.sessions().apply(
					dev.minigames.game.GameSession.Info.group(Games.HOLDEM, "smoke-holdem", me, List.of(me, "Alex", "Steve")));
			th.onTable(com.google.gson.JsonParser.parseString(
					"{\"t\":\"holdem\",\"id\":\"smoke-holdem\",\"hand\":3,\"phase\":\"betting\",\"street\":\"turn\",\"pot\":340,"
							+ "\"currentBet\":60,\"minRaise\":60,\"toAct\":\"" + me + "\",\"button\":\"Alex\",\"turnLeft\":24000,"
							+ "\"board\":[12,49,36,8],"
							+ "\"seats\":[{\"name\":\"" + me + "\",\"stack\":870,\"bet\":0,\"total\":70,\"inHand\":true,\"cards\":[25,51]},"
							+ "{\"name\":\"Alex\",\"stack\":1210,\"bet\":60,\"total\":130,\"inHand\":true,\"cards\":[-1,-1]},"
							+ "{\"name\":\"Steve\",\"stack\":580,\"bet\":0,\"total\":140,\"folded\":true,\"inHand\":true,\"cards\":[-1,-1]}],"
							+ "\"you\":{\"toCall\":60,\"minRaiseTo\":120,\"maxRaiseTo\":870}}").getAsJsonObject());
			Mc.setScreen(new dev.minigames.ui.HoldemScreen(th));
		});
		shot("holdem");
		step(() -> {
			// the showdown: everyone still in shows their cards, the winner's hand is named
			String me = MinigamesState.myName();
			if (Mc.screen() instanceof dev.minigames.ui.HoldemScreen hs && hs.session() instanceof dev.minigames.game.HoldemSession th) {
				th.onTable(com.google.gson.JsonParser.parseString(
						"{\"t\":\"holdem\",\"id\":\"smoke-holdem\",\"hand\":3,\"phase\":\"result\",\"street\":\"river\",\"pot\":0,"
								+ "\"currentBet\":0,\"minRaise\":10,\"toAct\":\"\",\"button\":\"Alex\",\"turnLeft\":0,"
								+ "\"board\":[12,49,36,8,3],"
								+ "\"seats\":[{\"name\":\"" + me + "\",\"stack\":1350,\"bet\":0,\"total\":190,\"inHand\":true,\"cards\":[25,51]},"
								+ "{\"name\":\"Alex\",\"stack\":1090,\"bet\":0,\"total\":190,\"inHand\":true,\"cards\":[7,20]},"
								+ "{\"name\":\"Steve\",\"stack\":580,\"bet\":0,\"total\":140,\"folded\":true,\"inHand\":true,\"cards\":[-1,-1]}],"
								+ "\"result\":{\"showdown\":true,\"winners\":[{\"name\":\"" + me + "\",\"amount\":520,\"hand\":\"Full house\"}]}}").getAsJsonObject());
			}
		});
		shot("holdem-result");

		// in a world: the HUD pieces, James Mode and the chat switch
		STEPS.add(() -> {
			Mc.setScreen(null);
			if (!Mc.openTestWorld()) {
				MinigamesClient.LOGGER.info("Minigames smoke test: no test world on this build, skipping the in-world steps");
				index = STEPS.size() - 2; // straight to "done"
			}
			return true;
		});
		STEPS.add(() -> Mc.inWorld() && Mc.screen() == null || ++waited > 2400); // up to two minutes to load
		shot("world");
		step(() -> MinigamesClient.config().jamesMode = true);
		shot("james-mode");
		step(() -> {
			MinigamesClient.config().jamesMode = false;
			Pranks.holdGhost = true; // keep the figure where the check puts it
			net.minecraft.world.entity.player.Player p = net.minecraft.client.Minecraft.getInstance().player;
			net.minecraft.world.phys.Vec3 look = p.getViewVector(1f);
			double len = Math.max(0.01, Math.sqrt(look.x * look.x + look.z * look.z));
			dev.minigames.mc.Ghost.spawn(p.getX() + look.x / len * 4, p.getY(), p.getZ() + look.z / len * 4);
			dev.minigames.mc.Ghost.face(p.getEyePosition());
		});
		step(() -> dev.minigames.mc.Ghost.face(net.minecraft.client.Minecraft.getInstance().player.getEyePosition()));
		shot("herobrine");
		step(() -> Pranks.start("dinnerbone", 30_000));
		shot("dinnerbone");
		step(() -> {
			int before = Mc.renderDistance();
			Pranks.start("potato", 30_000);
			MinigamesClient.LOGGER.info("Minigames smoke test: potato mode {} -> {} chunks, {} fps", before, Mc.renderDistance(), Mc.framerateLimit());
		});
		step(() -> {
			Pranks.holdGhost = false;
			dev.minigames.mc.Ghost.remove();
			Pranks.jumpscare();
		});
		for (int i = 0; i < 6; i++) step(() -> {
		});
		step(() -> MinigamesClient.LOGGER.info("Minigames smoke test: jumpscare figure {}", dev.minigames.mc.Ghost.exists() ? "running at them" : "not found"));
		step(() -> {
			Pranks.stopAll();
			MinigamesClient.LOGGER.info("Minigames smoke test: pranks stopped, {} chunks, {} fps, ghost {}", Mc.renderDistance(), Mc.framerateLimit(),
					dev.minigames.mc.Ghost.exists() ? "STILL THERE" : "gone");
		});
		step(() -> {
			MinigamesClient.config().pinnedOverlay = true;
			MinigamesClient.state().startVsAi(Games.TIC_TAC_TOE, 1);
		});
		step(() -> Mc.setScreen(null)); // the match stays pinned on the HUD
		step(() -> MinigamesClient.state().notice("Smoke test", "A notice pops up here", 0xFF3DDC97));
		shot("pinned-and-notice");
		step(() -> fakeChat(2));
		step(() -> Mc.openChat());
		shot("chat-switch");
		step(() -> MinigamesClient.LOGGER.info("Minigames smoke test: clicking the item in Minecraft's chat {}",
				Mc.clickChatItem() ? "opened the pop-up" : "FAILED"));
		shot("item-popup-world");
		step(() -> Mc.setScreen(null));
		step(() -> MinigamesClient.chat("a line from the mod in Minecraft's chat"));
		step(() -> Mc.runCommand("show smoke test")); // offline, so it answers "Gamblin Time chat is offline"
		shot("chat-line");
		step(Mc::fakeTimeout);
		step(() -> MinigamesClient.LOGGER.info("Minigames smoke test: after time out, in world: {}", Mc.inWorld()));
		shot("timeout");

		STEPS.add(() -> true); // marker the no-world path jumps to
		step(() -> {
			MinigamesClient.LOGGER.info("Minigames smoke test: done");
			Mc.quit();
		});
	}

	/** With Litematica installed (the CI Litematica job): writes a tiny schematic, places it and reads it back. */
	private static void litematicaCheck() {
		dev.minigames.ui.SchematicsScreen.preview = false;
		if (!dev.minigames.schem.LitematicaBridge.available()) {
			MinigamesClient.LOGGER.info("Minigames smoke test: litematica not here, skipping the schematic check");
			return;
		}
		try {
			java.nio.file.Path dir = dev.minigames.schem.LitematicaBridge.schematicsDir().resolve("shared").resolve("SmokeTest");
			java.nio.file.Files.createDirectories(dir);
			java.nio.file.Path file = dir.resolve("smoke.litematic");
			net.minecraft.nbt.CompoundTag root = new net.minecraft.nbt.CompoundTag();
			root.putInt("Version", 7);
			root.putInt("MinecraftDataVersion", net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version());
			net.minecraft.nbt.CompoundTag meta = new net.minecraft.nbt.CompoundTag();
			meta.putString("Name", "Smoke");
			meta.putString("Author", "SmokeTest");
			meta.putString("Description", "");
			meta.putInt("RegionCount", 1);
			meta.putInt("TotalBlocks", 2);
			meta.putInt("TotalVolume", 2);
			meta.put("EnclosingSize", pos(2, 1, 1));
			meta.putLong("TimeCreated", 0L);
			meta.putLong("TimeModified", 0L);
			root.put("Metadata", meta);
			net.minecraft.nbt.CompoundTag region = new net.minecraft.nbt.CompoundTag();
			region.put("Position", pos(0, 0, 0));
			region.put("Size", pos(2, 1, 1));
			net.minecraft.nbt.ListTag palette = new net.minecraft.nbt.ListTag();
			net.minecraft.nbt.CompoundTag air = new net.minecraft.nbt.CompoundTag();
			air.putString("Name", "minecraft:air");
			net.minecraft.nbt.CompoundTag stone = new net.minecraft.nbt.CompoundTag();
			stone.putString("Name", "minecraft:stone");
			palette.add(air);
			palette.add(stone);
			region.put("BlockStatePalette", palette);
			region.put("BlockStates", new net.minecraft.nbt.LongArrayTag(new long[] {5L})); // two stone blocks, 2 bits each
			region.put("TileEntities", new net.minecraft.nbt.ListTag());
			region.put("Entities", new net.minecraft.nbt.ListTag());
			region.put("PendingBlockTicks", new net.minecraft.nbt.ListTag());
			region.put("PendingFluidTicks", new net.minecraft.nbt.ListTag());
			net.minecraft.nbt.CompoundTag regions = new net.minecraft.nbt.CompoundTag();
			regions.put("Main", region);
			root.put("Regions", regions);
			net.minecraft.nbt.NbtIo.writeCompressed(root, file);
			com.google.gson.JsonObject placement = json("{\"name\":\"Smoke share\",\"origin\":[10,70,-5],\"rotation\":\"CLOCKWISE_90\","
					+ "\"mirror\":\"LEFT_RIGHT\",\"hash_code\":\"5a3b4c5d-0000-4000-8000-000000000001\",\"placements\":[]}");
			String err = dev.minigames.schem.LitematicaBridge.place(file, placement, "smoke");
			MinigamesClient.LOGGER.info("Minigames smoke test: litematica place -> {}", err == null ? "ok" : err);
			java.util.List<dev.minigames.schem.LitematicaBridge.Placement> list = dev.minigames.schem.LitematicaBridge.placements();
			MinigamesClient.LOGGER.info("Minigames smoke test: litematica placements {}", list.size());
			for (dev.minigames.schem.LitematicaBridge.Placement p : list) {
				MinigamesClient.LOGGER.info("Minigames smoke test: litematica placement '{}' at {},{},{} hash {} json {}", p.name(), p.x(), p.y(), p.z(), p.hash(),
						dev.minigames.schem.LitematicaBridge.shareJson(p));
			}
			// placing the same share again replaces it rather than adding a second one
			dev.minigames.schem.LitematicaBridge.place(file, placement, "smoke");
			MinigamesClient.LOGGER.info("Minigames smoke test: litematica placements after a re-share {}", dev.minigames.schem.LitematicaBridge.placements().size());
		} catch (Exception | LinkageError e) {
			MinigamesClient.LOGGER.warn("Minigames smoke test: litematica check failed", e);
		}
	}

	private static net.minecraft.nbt.CompoundTag pos(int x, int y, int z) {
		net.minecraft.nbt.CompoundTag t = new net.minecraft.nbt.CompoundTag();
		t.putInt("x", x);
		t.putInt("y", y);
		t.putInt("z", z);
		return t;
	}

	private static com.google.gson.JsonObject json(String text) {
		return com.google.gson.JsonParser.parseString(text).getAsJsonObject();
	}

		private static dev.minigames.chat.ItemCard sword() {
		return dev.minigames.chat.ItemCard.of("minecraft:diamond_sword", "Excalibur", 1,
				List.of("Sharpness V", "Unbreaking III", "Mending", "Curse of Vanishing", "", "When in Main Hand:", " 8 Attack Damage", " 1.6 Attack Speed"),
				310, 1561, "rare", true);
	}

	/** A win line and a showcased item, as the relay would send them. */
	private static void fakeChat(int n) {
		com.google.gson.JsonObject win = new com.google.gson.JsonObject();
		win.addProperty("t", "chat");
		win.addProperty("id", "smoke-win-" + n);
		win.addProperty("from", "Steve");
		win.addProperty("at", System.currentTimeMillis());
		win.addProperty("kind", "win");
		win.addProperty("text", "Steve has won Rock Paper Scissors 2-1 against Alex");
		MinigamesClient.state().chat().onChat(win);
		com.google.gson.JsonObject item = new com.google.gson.JsonObject();
		item.addProperty("t", "chat");
		item.addProperty("id", "smoke-item-" + n);
		item.addProperty("from", "Steve");
		item.addProperty("at", System.currentTimeMillis());
		item.addProperty("text", "look what I found");
		item.add("item", sword().toJson());
		MinigamesClient.state().chat().onChat(item);
	}

	static void tick() {
		if (!ON || index >= STEPS.size()) return;
		if (++tick < next) return;
		try {
			if (!STEPS.get(index).getAsBoolean()) return; // still waiting
		} catch (Throwable t) {
			MinigamesClient.LOGGER.error("Minigames smoke test: step {} failed", index, t);
		}
		index++;
		next = tick + STEP_TICKS;
	}
}
