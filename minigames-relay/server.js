// Minigames relay server.
// Passes invites and game moves between players who have the Minigames mod.
// It knows nothing about the games themselves, so new games need no relay changes.
// Matches are 1-on-1 (invite/accept), or 2-4 players through a group lobby
// (group_invite/group_accept/group_start), used by Wordweave.
// Anyone online can spectate a running match (list_games / spectate): they get a replay
// of the match so far, then every move live, plus extra "spec" data players send only to spectators.
//
// Chat: everyone online shares one chat room (chat / chat_history), plus direct messages.
// GIFs: the relay searches KLIPY for players (gif_search / gif_trending) so the API key stays on
// the server; chat GIFs are sent by id and the relay fills in the KLIPY media links.
//
// Casino: each player has one chip wallet on the relay (chips / chips_add), shown as the "casino"
// leaderboard (top 5). Blackjack tables start from each player's wallet; broke players get 100 chips.
// Chip history ('chip_history' {name?}): every chip change per player with its game, kept in ledger.json.
// Mines (mines_start / mines_pick / mines_cash / mines_resume) is run here, so the mines stay hidden.
// Plinko (plinko_drop) too: the relay picks the bounces and pays out straight away.
// Slots (slots_spin / slots_info): the relay spins, and keeps a shared jackpot in casino.json.
// Roulette (roulette_join / _bet / _clear / _leave): one shared table, everyone bets on the same spin.
// Scratch-offs (scratch_buy): the relay prints the ticket (and pays it) the moment it's bought.
// Texas Hold'em ('holdem' matches, holdem_act): the relay deals and runs the table; stacks come from wallets.
// Profiles ('profile' {name}): one player's chips, wins per game, best scores and most-played game, all
// from the leaderboards (plays_<game> boards count matches started).
// Friend wagers: an invite can carry a wager (chips, or "all" = the most every player can cover). The relay
// holds everyone's stake during each round, then pays the pot to the winner(s) only when the players' games
// agree on who won ('outcome'); a draw or a disagreement gives the stakes back. Leaving mid-round counts as
// a loss. A rematch is wagered again once every player asks for it ('wager_round') and can still cover it.
//
// Admins ('admin_login' {key}, then 'admin_state' / 'admin_act' / 'admin_log'): config.json "admins" lists
// [{name, key, role}] (role "admin" or "mod"). Admins can edit chips, mute/kick/ban, end matches (refunding
// wagers), delete chat, announce, fix leaderboards, switch games off and send harmless pranks (James Mode,
// a fake pop-up, a sound) that switch themselves off. Every admin action is kept in moderation.json.
//
// Music: one shared radio queue (music_request / music_skip / ...), see "shared music" below. The relay
// also answers plain HTTP GET /music/<id>.ogg on the same port for the audio itself.
//
// Protocol: one JSON object per line over plain TCP.
// No dependencies: needs only Node.js 18 or newer (the music player fetches yt-dlp and ffmpeg itself).

'use strict';

const net = require('net');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

// ---------- settings ----------
// Order of priority: environment variable, then config.json next to this file, then default.
let fileConfig = {};
try {
  fileConfig = JSON.parse(fs.readFileSync(path.join(__dirname, 'config.json'), 'utf8'));
} catch (_) { /* no config.json is fine */ }

const PORT = parseInt(process.env.SERVER_PORT || process.env.PORT || fileConfig.port || 25590, 10);
const HOST = process.env.HOST || fileConfig.host || '0.0.0.0';
// Optional password. When set, players must put the same key in their mod config.
const RELAY_KEY = (process.env.RELAY_KEY ?? fileConfig.key ?? '').toString();
// KLIPY GIF API key (free at klipy.com/developers). Leave empty to turn GIFs off.
const KLIPY_KEY = (process.env.KLIPY_KEY ?? fileConfig.klipyKey ?? '').toString().trim();
const KLIPY_BASE = (process.env.KLIPY_BASE || 'https://api.klipy.com/api/v1').replace(/\/+$/, '');
// off | low | medium | high
const KLIPY_FILTER = (process.env.KLIPY_FILTER || fileConfig.klipyFilter || 'medium').toString();
const CHAT_FILE = process.env.CHAT_FILE || fileConfig.chatFile || path.join(__dirname, 'chat.json');
const MOD_FILE = process.env.MOD_FILE || fileConfig.moderationFile || path.join(__dirname, 'moderation.json');
// Admins: [{name, key, role: "admin" | "mod"}]. ADMIN_KEY (env) adds one admin with any name, for testing.
const ADMINS = (Array.isArray(fileConfig.admins) ? fileConfig.admins : [])
  .filter(a => a && typeof a.key === 'string' && a.key.length >= 6)
  .map(a => ({ name: typeof a.name === 'string' ? a.name : '', key: a.key, role: a.role === 'mod' ? 'mod' : 'admin', perms: Array.isArray(a.perms) ? a.perms : null }));
if (process.env.ADMIN_KEY) ADMINS.push({ name: process.env.ADMIN_NAME || '', key: process.env.ADMIN_KEY, role: process.env.ADMIN_ROLE === 'mod' ? 'mod' : 'admin' });

const PROTOCOL_VERSION = 1;
const MAX_LINE = 16 * 1024;          // drop clients that send absurdly long lines
const HELLO_TIMEOUT_MS = 10_000;     // must identify within 10 seconds
const IDLE_TIMEOUT_MS = 90_000;      // clients ping every 20 seconds
const INVITE_TTL_MS = 60_000;        // invites expire after a minute
const LOBBY_TTL_MS = 120_000;        // group lobbies expire after two minutes
const MAX_GROUP = 4;                 // players in a group match, host included
const MAX_LOG_ENTRIES = 5000;        // moves kept per match so spectators can catch up
const MAX_LOG_BYTES = 2 * 1024 * 1024;
const MAX_SPECTATORS = 8;
const MAX_AI_MIRRORS = 4; // watchable games against the computer per player
const AI_ID_RE = /^[A-Za-z0-9_-]{1,40}$/;
const MAX_MSGS_PER_SEC = 40;
const MAX_SCORE = 1_000_000;         // solo high scores (e.g. Updraft) above this are ignored
const LEADERBOARD_SIZE = 20;         // entries sent per leaderboard
const CHAT_HISTORY = 100;            // public messages kept and sent to players who come online
const CHAT_MAX_LEN = 256;
const CHAT_BURST = 5;                // messages a player can send at once, then 1 per second
const GIF_SEARCHES_PER_MIN = 20;
const GIF_CACHE_MS = 10 * 60_000;
const GIF_MEDIA_MAX = 5000;          // gif ids the relay remembers so chat can refer to them
const RECENT_SESSION_MS = 10 * 60_000; // wins can still be reported this long after a match ends
const STAT_BOARDS = new Set(['james_time']); // running totals a client may add to (seconds)
// Casino chips: one wallet per player, kept in the 'casino' board (score = chips right now).
const CHIPS_BOARD = 'casino';
const CHIPS_START = 1000;            // a new player's wallet
const CHIPS_REFILL = 100;            // what a broke player gets to build back up
const CHIPS_MIN_BET = 10;            // below this a player can't bet, so counts as broke
const CHIPS_MAX_DELTA = 10_000_000;
const CASINO_TOP = 5;                // the Casino leaderboard shows the top 5
const CHIP_GAMES = new Set(['blackjack']); // relay matches that start from each player's wallet
// Mines: run by the relay (it hides the mines), so the client only sees what it has uncovered.
const MINES_TILES = 25;
const MINES_HOUSE = 1.02;            // payouts are fair odds plus 2% (slightly in the player's favour)
const MINES_STALE_MS = 60 * 60_000;  // an untouched game is forfeited after an hour
// Plinko: 12 rows of pegs, 13 slots. Payouts in tenths, edge to edge (about 102% return each).
const PLINKO_ROWS = 12;
const PLINKO_TABLES = {
  low: half([90, 35, 17, 14, 11, 10, 6]),
  medium: half([220, 80, 40, 21, 12, 6, 4]),
  high: half([1120, 215, 72, 25, 9, 2, 2]),
};
const PLINKO_MAX_BET = 100_000;
const COINFLIP_MAX_BET = 100_000;
const COINFLIP_PAYOUT = 204; // hundredths: a correct call pays 2.04x (102% return)
function half(h) { return [...h, ...h.slice(0, h.length - 1).reverse()]; }
// Slots: 3 reels on one strip, 3 rows showing, 5 lines (3 rows and 2 diagonals). Symbols:
// 0 berry, 1 bell, 2 coin, 3 gem, 4 star, 5 crown. Three in a line pays SLOTS_PAY3 x the line bet
// (bet / 5); two berries from the left pay 2x; three crowns win the jackpot. About 101% return, and 1%
// of every bet goes to the jackpot (about 102% with it).
const SLOTS_REEL = [4, 2, 3, 0, 1, 5, 0, 1, 2, 0, 3, 4, 1, 2, 0, 0, 2, 1, 3, 4, 0, 2, 1, 0];
const SLOTS_LINES = [[1, 1, 1], [0, 0, 0], [2, 2, 2], [0, 1, 2], [2, 1, 0]];
const SLOTS_PAY3 = [10, 16, 25, 50, 90];
const SLOTS_PAY2_BERRY = 2;
const JACKPOT_SEED = 500;
const JACKPOT_SHARE = 0.01;
// Scratch-offs: 9 hidden symbols (the Slots ones); three of a kind wins that symbol's prize, as a
// multiple of the ticket price. Chances per million tickets; about 102% return. A losing ticket never
// has three of anything, and a winning one has exactly one set of three.
const SCRATCH_PRICES = [10, 50, 250];
const SCRATCH_PRIZES = [
  { symbol: 0, mult: 1, per: 220000 },   // berry: your money back
  { symbol: 1, mult: 2, per: 140000 },   // bell
  { symbol: 2, mult: 5, per: 50000 },    // coin
  { symbol: 3, mult: 10, per: 12000 },   // gem
  { symbol: 4, mult: 50, per: 2000 },    // star
  { symbol: 5, mult: 500, per: 100 },    // crown
];
const SCRATCH_SYMBOLS = 6;
const SCRATCH_ANNOUNCE = 50;          // wins this many times the price or more go in chat
// Roulette: one table shared by everyone who has it open. Single zero; bets are placed during a
// betting window, then the relay spins once for the whole table. Every winning bet gets ROULETTE_BONUS
// on top (about 102% return).
const ROULETTE_BET_MS = parseInt(process.env.ROULETTE_BET_MS || '15000', 10);
const ROULETTE_SPIN_MS = parseInt(process.env.ROULETTE_SPIN_MS || '6500', 10);
const ROULETTE_RED = new Set([1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36]);
const ROULETTE_MAX_BETS = 40;        // per player per spin
const ROULETTE_BONUS = 1.05;         // a winning bet pays 5% more than the usual odds
// Friend wagers: not for Blackjack or Hold'em (already played with chips).
const NO_WAGER_GAMES = new Set(['blackjack', 'holdem']);
const WAGER_REPORT_MS = parseInt(process.env.WAGER_REPORT_MS || '60000', 10); // wait this long for every report
// Texas Hold'em: the relay deals (each player only ever gets their own cards), runs the betting and
// splits the pots. Each player buys in from their wallet and gets their stack back when they leave.
const HOLDEM_BUYIN = 1000;
const HOLDEM_SB = 5, HOLDEM_BB = 10;
const HOLDEM_TURN_MS = parseInt(process.env.HOLDEM_TURN_MS || '30000', 10);
const HOLDEM_NEXT_MS = parseInt(process.env.HOLDEM_NEXT_MS || '5000', 10);
const HOLDEM_HANDS = ['High card', 'Pair', 'Two pair', 'Three of a kind', 'Straight', 'Flush', 'Full house', 'Four of a kind', 'Straight flush'];
// Hi-Lo: guess whether the next card (from a fresh deck each time, ace high) is higher or the same, or
// lower or the same. A right guess multiplies the fair odds by 1 / chance, and the payout is the fair odds
// plus 2% (applied once, not per guess); cash out any time.
const HILO_EDGE = 1.02;
const HILO_MAX_MULT = 10_000;
const HILO_MAX_BET = 100_000;
const HILO_STALE_MS = 60 * 60_000;
// Prize Wheel: 20 wedges. One free spin a day; a paid spin costs WHEEL_COST. WHEEL_POT (-1) is the lottery
// wedge: it wins the whole lottery pot, and only 1 spin in LOTTERY_GRAND_ODDS lands on it. Every other spin
// lands on one of the other 19 at random (about 102% back, not counting the pot).
const WHEEL_POT = -1;
const WHEEL = [75, 100, 75, 200, 75, 250, 75, 100, 500, WHEEL_POT, 100, 75, 200, 75, 250, 75, 100, 1000, 75, 2500];
const WHEEL_POT_INDEX = WHEEL.indexOf(WHEEL_POT);
const WHEEL_PLAIN = WHEEL.map((p, i) => i).filter(i => i !== WHEEL_POT_INDEX);
const WHEEL_COST = 300;
const WHEEL_FREE_MS = parseInt(process.env.WHEEL_FREE_MS || String(24 * 60 * 60_000), 10);
// Trio Poker (our three card poker): Ante, optional Pair Plus, then Play (another Ante) or Fold. The dealer
// needs Queen high to qualify. Ranks: 0 high card, 1 pair, 2 flush, 3 straight, 4 three of a kind, 5 straight flush.
const TRIO_HANDS = ['High card', 'Pair', 'Flush', 'Straight', 'Three of a kind', 'Straight flush'];
const TRIO_ANTE_BONUS = [0, 0, 0, 2, 8, 10];
const TRIO_PAIR_PLUS = [0, 1, 4, 7, 35, 40];
const TRIO_MAX_BET = 100_000;
const TRIO_STALE_MS = 60 * 60_000;
// Lottery pot: 1% of the profit on casino and friend wager wins over TAX_OVER goes into a shared pot, and the
// Prize Wheel's pot wedge wins all of it (1 spin in LOTTERY_GRAND_ODDS). It starts again from LOTTERY_SEED.
const TAX_RATE = 0.01;
const TAX_OVER = 200;                // only wins with more profit than this are taxed
const LOTTERY_SEED = 10_000;
const LOTTERY_GRAND_ODDS = parseInt(process.env.LOTTERY_GRAND_ODDS || '10000', 10);
// Chip shop: cosmetics bought with chips. Name colours show in chat, titles on profiles and beside chat
// names, card backs on every card game. value: the colour (RGB), the title text or the card back id.
const SHOP = [
  { id: 'color_red', kind: 'color', name: 'Red name', price: 2500, value: 0xFF5C5C },
  { id: 'color_orange', kind: 'color', name: 'Orange name', price: 2500, value: 0xFF9F43 },
  { id: 'color_green', kind: 'color', name: 'Green name', price: 2500, value: 0x3DDC97 },
  { id: 'color_aqua', kind: 'color', name: 'Aqua name', price: 2500, value: 0x4FD1C5 },
  { id: 'color_blue', kind: 'color', name: 'Blue name', price: 2500, value: 0x5CA8FF },
  { id: 'color_purple', kind: 'color', name: 'Purple name', price: 2500, value: 0xB388FF },
  { id: 'color_pink', kind: 'color', name: 'Pink name', price: 2500, value: 0xFF6FB5 },
  { id: 'color_gold', kind: 'color', name: 'Gold name', price: 15000, value: 0xFFD770 },
  { id: 'color_rainbow', kind: 'color', name: 'Rainbow name', price: 75000, value: -1 },
  { id: 'title_lucky', kind: 'title', name: 'Lucky', price: 2500, value: 'Lucky' },
  { id: 'title_degen', kind: 'title', name: 'Degenerate', price: 5000, value: 'Degenerate' },
  { id: 'title_shark', kind: 'title', name: 'Card Shark', price: 10000, value: 'Card Shark' },
  { id: 'title_roller', kind: 'title', name: 'High Roller', price: 25000, value: 'High Roller' },
  { id: 'title_whale', kind: 'title', name: 'Whale', price: 100000, value: 'Whale' },
  { id: 'title_legend', kind: 'title', name: 'Gamblin Legend', price: 500000, value: 'Gamblin Legend' },
  { id: 'back_blue', kind: 'cardback', name: 'Blue card backs', price: 2500, value: 'blue' },
  { id: 'back_green', kind: 'cardback', name: 'Green card backs', price: 2500, value: 'green' },
  { id: 'back_purple', kind: 'cardback', name: 'Purple card backs', price: 5000, value: 'purple' },
  { id: 'back_black', kind: 'cardback', name: 'Black card backs', price: 10000, value: 'black' },
  { id: 'back_gold', kind: 'cardback', name: 'Gold card backs', price: 50000, value: 'gold' },
];
const SHOP_BY_ID = new Map(SHOP.map(i => [i.id, i]));
const SHOP_KINDS = new Set(['color', 'title', 'cardback']);
const LEDGER_FAST_GAIN = Number(process.env.LEDGER_FAST_GAIN) || 20000;
const CASINO_FILE = process.env.CASINO_FILE || fileConfig.casinoFile || path.join(__dirname, 'casino.json');
/** Every chip change per player (the chip history), and lifetime totals per game. */
const LEDGER_FILE = process.env.LEDGER_FILE || fileConfig.ledgerFile || path.join(__dirname, 'ledger.json');
const LEADERBOARD_FILE = process.env.LEADERBOARD_FILE || fileConfig.leaderboardFile || path.join(__dirname, 'leaderboard.json');
const NAME_RE = /^[A-Za-z0-9_]{1,16}$/;
const GAME_RE = /^[a-z0-9_]{1,32}$/;

// ---------- state ----------
/** name (lower case) -> client */
const players = new Map();
/** inviteId -> {id, from, to, game, created} */
const invites = new Map();
/** sessionId -> {id, game, group, players: [client, ...], names, first, started, spectators: Set, log, logBytes} */
const sessions = new Map();
/** lobbyId -> {id, host, game, created, members: Map<client, 'host'|'waiting'|'accepted'|'declined'>} */
const lobbies = new Map();

// ---------- solo high scores ----------
// game -> Map(name lower case -> {name, score, at}); each player's best only. Saved to LEADERBOARD_FILE.
const boards = new Map();
let saveTimer = null;

function loadBoards() {
  try {
    const data = JSON.parse(fs.readFileSync(LEADERBOARD_FILE, 'utf8'));
    for (const [game, entries] of Object.entries(data)) {
      if (!GAME_RE.test(game) || !Array.isArray(entries)) continue;
      const m = new Map();
      for (const e of entries) {
        if (e && typeof e.name === 'string' && NAME_RE.test(e.name) && Number.isInteger(e.score)) {
          // chips held on a wager when the relay stopped go back to their owner
          const held = game === CHIPS_BOARD && Number.isInteger(e.held) && e.held > 0 ? e.held : 0;
          const entry = { name: e.name, score: e.score + held, at: Number(e.at) || 0 };
          m.set(e.name.toLowerCase(), game === CHIPS_BOARD ? trackWallet(entry) : entry);
        }
      }
      boards.set(game, m);
    }
    log(`Loaded high scores for ${boards.size} game(s) from ${LEADERBOARD_FILE}`);
  } catch (e) {
    if (e.code !== 'ENOENT') log(`Could not read ${LEADERBOARD_FILE}: ${e.message}`);
  }
}

function saveBoardsSoon() {
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    const tmp = LEADERBOARD_FILE + '.tmp';
    try {
      fs.writeFileSync(tmp, boardsJson());
      fs.renameSync(tmp, LEADERBOARD_FILE);
    } catch (e) {
      log(`Could not save ${LEADERBOARD_FILE}: ${e.message}`);
    }
  }, 2000);
}

function boardsJson() {
  const out = {};
  for (const game of boards.keys()) out[game] = ranked(game);
  return JSON.stringify(out, null, 1);
}

/** All entries for a game, best first (earlier score wins a tie). */
function ranked(game) {
  const m = boards.get(game);
  if (!m) return [];
  return [...m.values()].sort((a, b) => b.score - a.score || a.at - b.at);
}

/** Adds to a running total (wins, seconds played). */
function addToBoard(board, name, amount) {
  let m = boards.get(board);
  if (!m) boards.set(board, m = new Map());
  const key = name.toLowerCase();
  const e = m.get(key) || { name, score: 0, at: 0 };
  e.name = name;
  e.score += amount;
  e.at = Date.now();
  m.set(key, e);
  saveBoardsSoon();
}

/** wins_all: every wins_* board added up per player. */
function allWins() {
  const sum = new Map();
  for (const [board, m] of boards) {
    if (!board.startsWith('wins_') || board === 'wins_all') continue;
    for (const [key, e] of m) {
      const t = sum.get(key) || { name: e.name, score: 0, at: 0 };
      t.score += e.score;
      t.at = Math.max(t.at, e.at);
      sum.set(key, t);
    }
  }
  return [...sum.values()].sort((a, b) => b.score - a.score || a.at - b.at);
}

function leaderboardFor(game, name) {
  const all = game === 'wins_all' ? allWins() : ranked(game);
  const i = all.findIndex(e => e.name.toLowerCase() === name.toLowerCase());
  const size = game === CHIPS_BOARD ? CASINO_TOP : LEADERBOARD_SIZE;
  return {
    t: 'leaderboard', game,
    entries: all.slice(0, size).map((e, k) => ({ rank: k + 1, name: e.name, score: e.score, at: e.at })),
    you: i >= 0 ? { rank: i + 1, score: all[i].score } : null,
    total: all.length,
    kind: game === CHIPS_BOARD ? 'chips' : game === 'james_time' ? 'seconds' : game.startsWith('wins_') ? 'total' : 'best',
  };
}

// ---------- casino chips ----------
/** A player's wallet entry, made with the starting chips the first time. */
function wallet(name) {
  let m = boards.get(CHIPS_BOARD);
  if (!m) boards.set(CHIPS_BOARD, m = new Map());
  const key = name.toLowerCase();
  let e = m.get(key);
  if (!e) {
    e = trackWallet({ name, score: CHIPS_START, at: Date.now() });
    m.set(key, e);
    saveBoardsSoon();
  }
  e.name = name;
  return e;
}

/** Tops a broke wallet (can't make the minimum bet) back up. Only call when no chips are on a table. */
function refillIfBroke(e) {
  if (e.score >= CHIPS_MIN_BET) return false;
  withLedger('refill', null, () => { e.score = CHIPS_REFILL; });
  e.at = Date.now();
  saveBoardsSoon();
  return true;
}

function chipsMsg(e, refilled, extra) {
  return { t: 'chips', chips: e.score, refilled: !!refilled, refill: CHIPS_REFILL, ...extra };
}

// ---------- chip history ----------
// Every wallet entry's score is watched: each change is written down for that player with the game it came
// from (the message being handled, or a label set around timers), merged per message, so a spin shows as one
// line with its bet and its win. The last LEDGER_KEEP lines per player are kept, plus lifetime totals per game.
const LEDGER_KEEP = 300;
/** name lower case -> [{t, g, bet, win, bal, who?}] oldest first */
let ledger = {};
/** name lower case -> {game: {bet, win, n}} */
let ledgerTotals = {};
let ledgerCtx = null;
let ledgerSeq = 0;
let ledgerSaveTimer = null;
/** The last line written per player, and the message it belongs to (merging bet and win). */
const ledgerLast = new Map();

/** The game label for a message type. */
function ledgerGame(t) {
  if (t === 'chips_add') return 'blackjack';
  if (t === 'chips_send') return 'gift';
  if (t === 'admin_act') return 'staff';
  if (t === 'chips') return 'refill';
  if (t === 'accept' || t === 'outcome' || t === 'wager_round' || t.startsWith('group_') || t === 'leave') return 'wager';
  const g = t.split('_')[0];
  return /^[a-z]{2,12}$/.test(g) ? g : 'other';
}

/** Runs fn with chip changes labelled g (who: the player whose action it was). */
function withLedger(g, who, fn) {
  const prev = ledgerCtx;
  ledgerCtx = { g, who: who === undefined ? (prev && prev.who) : who, seq: ++ledgerSeq };
  try {
    return fn();
  } finally {
    ledgerCtx = prev;
  }
}

/** Starts watching a chips-board entry's score. */
function trackWallet(e) {
  let v = e.score;
  Object.defineProperty(e, 'score', {
    enumerable: true, configurable: true,
    get() { return v; },
    set(n) {
      const d = n - v;
      v = n;
      if (d) ledgerNote(e.name, d, n);
    },
  });
  return e;
}

function ledgerNote(name, d, bal) {
  const ctx = ledgerCtx || { g: 'other', who: null, seq: ++ledgerSeq };
  const key = name.toLowerCase();
  const list = ledger[key] || (ledger[key] = []);
  const last = ledgerLast.get(key);
  let line;
  if (last && last.seq === ctx.seq && list[list.length - 1] === last.line) {
    line = last.line;
  } else {
    line = { t: Date.now(), g: ctx.g, bet: 0, win: 0, bal };
    if (ctx.who && ctx.who.toLowerCase() !== key) line.who = ctx.who;
    list.push(line);
    if (list.length > LEDGER_KEEP) list.splice(0, list.length - LEDGER_KEEP);
    ledgerLast.set(key, { seq: ctx.seq, line });
  }
  if (d < 0) line.bet += -d;
  else line.win += d;
  line.bal = bal;
  const totals = ledgerTotals[key] || (ledgerTotals[key] = {});
  const tg = totals[line.g] || (totals[line.g] = { bet: 0, win: 0, n: 0 });
  if (d < 0) tg.bet += -d;
  else tg.win += d;
  if (line.bet + line.win === Math.abs(d)) tg.n++; // first change on this line
  saveLedgerSoon();
}

function loadLedger() {
  try {
    const data = JSON.parse(fs.readFileSync(LEDGER_FILE, 'utf8'));
    if (data.lines && typeof data.lines === 'object') ledger = data.lines;
    if (data.totals && typeof data.totals === 'object') ledgerTotals = data.totals;
  } catch (e) {
    if (e.code !== 'ENOENT') log(`Could not read ${LEDGER_FILE}: ${e.message}`);
  }
}

function saveLedgerSoon() {
  if (ledgerSaveTimer) return;
  ledgerSaveTimer = setTimeout(() => {
    ledgerSaveTimer = null;
    try {
      fs.writeFileSync(LEDGER_FILE + '.tmp', JSON.stringify({ lines: ledger, totals: ledgerTotals }));
      fs.renameSync(LEDGER_FILE + '.tmp', LEDGER_FILE);
    } catch (e) {
      log(`Could not save ${LEDGER_FILE}: ${e.message}`);
    }
  }, 5000);
}

/** Things worth a look in someone's history: fast gains, chips from others, chips from staff. */
function ledgerFlags(key) {
  const list = ledger[key] || [];
  const flags = [];
  // the biggest gain inside any 10 minutes
  let best = 0, bestAt = 0, sum = 0, j = 0;
  for (let i = 0; i < list.length; i++) {
    sum += list[i].win - list[i].bet;
    while (list[i].t - list[j].t > 10 * 60_000) {
      sum -= list[j].win - list[j].bet;
      j++;
    }
    if (sum > best) {
      best = sum;
      bestAt = list[i].t;
    }
  }
  if (best >= LEDGER_FAST_GAIN) flags.push({ kind: 'fast', text: `Up ${best} chips within 10 minutes`, at: bestAt });
  const totals = ledgerTotals[key] || {};
  const gifts = totals.gift ? totals.gift.win : 0;
  if (gifts > 0) flags.push({ kind: 'gift', text: `Got ${gifts} chips sent by other players` });
  const staff = totals.staff ? totals.staff.win - totals.staff.bet : 0;
  if (staff !== 0) flags.push({ kind: 'staff', text: `Staff ${staff > 0 ? 'gave' : 'took'} ${Math.abs(staff)} chips` });
  // one game making most of the winnings
  let net = 0, top = null;
  for (const [g, t] of Object.entries(totals)) {
    const n = t.win - t.bet;
    if (g === 'gift' || g === 'staff' || g === 'refill') continue;
    if (n > 0) net += n;
    if (n > 0 && (!top || n > top.n)) top = { g, n };
  }
  if (top && top.n >= LEDGER_FAST_GAIN && top.n >= net * 0.6) {
    flags.push({ kind: 'game', text: `${GAME_NAMES[top.g] || top.g} made ${Math.round(100 * top.n / net)}% of their winnings (+${top.n})` });
  }
  return flags;
}

function chipHistoryMsg(name) {
  const key = name.toLowerCase();
  const m = boards.get(CHIPS_BOARD);
  const e = m && m.get(key);
  const list = ledger[key] || [];
  return {
    t: 'chip_history', name: e ? e.name : name, chips: e ? e.score : null,
    lines: list.slice(-200).reverse(),
    totals: ledgerTotals[key] || {},
    flags: ledgerFlags(key),
  };
}

// ---------- mines ----------
/** name (lower case) -> {id, bet, count, mines: Set, picked: [], state, hit, at} */
const minesGames = new Map();

/** The payout multiplier after `safe` safe picks with `count` mines, rounded down to 2 decimals. */
function minesMult(count, safe) {
  let m = MINES_HOUSE;
  for (let i = 0; i < safe; i++) m *= (MINES_TILES - i) / (MINES_TILES - count - i);
  return Math.floor(m * 100 + 1e-9) / 100;
}

function minesMsg(g) {
  const over = g.state !== 'playing';
  const safe = g.picked.length;
  return {
    t: 'mines', id: g.id, bet: g.bet, count: g.count, picked: g.picked, state: g.state,
    mult: safe ? minesMult(g.count, safe) : 1,
    next: safe < MINES_TILES - g.count ? minesMult(g.count, safe + 1) : null,
    payout: g.payout || 0,
    ...(over ? { mines: [...g.mines], hit: g.hit ?? null } : {}),
  };
}

function minesCashOut(client, g) {
  g.state = 'cashed';
  g.payout = taxed(g.bet, Math.floor(g.bet * minesMult(g.count, g.picked.length)));
  const e = wallet(client.name);
  e.score = Math.min(2_000_000_000, e.score + g.payout);
  e.at = Date.now();
  saveBoardsSoon();
  minesGames.delete(client.name.toLowerCase());
  send(client, minesMsg(g));
  send(client, chipsMsg(e, refillIfBroke(e)));
}

// ---------- slots ----------
let jackpot = JACKPOT_SEED;
let lotteryPot = LOTTERY_SEED;
/** name (lower case) -> {owned: [item ids], color, title, cardback (equipped item ids)} */
let shopData = {};
let casinoSaveTimer = null;

function loadCasino() {
  try {
    const data = JSON.parse(fs.readFileSync(CASINO_FILE, 'utf8'));
    if (Number.isFinite(data.jackpot) && data.jackpot >= JACKPOT_SEED) jackpot = data.jackpot;
    if (data.wheelFree && typeof data.wheelFree === 'object') wheelFree = data.wheelFree;
    if (Number.isFinite(data.lotteryPot) && data.lotteryPot >= 0) lotteryPot = data.lotteryPot;
    if (data.shop && typeof data.shop === 'object') shopData = data.shop;
  } catch (e) {
    if (e.code !== 'ENOENT') log(`Could not read ${CASINO_FILE}: ${e.message}`);
  }
}

function saveCasinoSoon() {
  if (casinoSaveTimer) return;
  casinoSaveTimer = setTimeout(() => {
    casinoSaveTimer = null;
    try {
      fs.writeFileSync(CASINO_FILE + '.tmp', JSON.stringify({ jackpot, wheelFree, lotteryPot, shop: shopData }));
      fs.renameSync(CASINO_FILE + '.tmp', CASINO_FILE);
    } catch (e) {
      log(`Could not save ${CASINO_FILE}: ${e.message}`);
    }
  }, 2000);
}

/** One spin: reel stops, the 3x3 grid (grid[reel][row]), and which lines paid. */
function slotsSpin(bet) {
  const n = SLOTS_REEL.length;
  const stops = [0, 1, 2].map(() => crypto.randomInt(n));
  const grid = stops.map(st => [0, 1, 2].map(r => SLOTS_REEL[(st + r) % n]));
  const lines = [];
  let units = 0;
  let jackpotLine = false;
  SLOTS_LINES.forEach((L, i) => {
    const a = grid[0][L[0]], b = grid[1][L[1]], c = grid[2][L[2]];
    if (a === b && b === c) {
      if (a === 5) {
        jackpotLine = true;
        lines.push({ line: i, symbol: a, count: 3, pay: 0, jackpot: true });
      } else {
        units += SLOTS_PAY3[a];
        lines.push({ line: i, symbol: a, count: 3, pay: Math.floor(bet * SLOTS_PAY3[a] / 5) });
      }
    } else if (a === 0 && b === 0) {
      units += SLOTS_PAY2_BERRY;
      lines.push({ line: i, symbol: 0, count: 2, pay: Math.floor(bet * SLOTS_PAY2_BERRY / 5) });
    }
  });
  return { stops, grid, lines, payout: Math.floor(bet * units / 5), jackpotLine };
}

/** Prints one ticket: {grid: 9 symbols, win: symbol or -1, cells: the winning 3, mult}. */
function scratchTicket() {
  let roll = crypto.randomInt(1_000_000);
  let prize = null;
  for (const p of SCRATCH_PRIZES) {
    if (roll < p.per) { prize = p; break; }
    roll -= p.per;
  }
  const grid = new Array(9).fill(-1);
  const counts = new Array(SCRATCH_SYMBOLS).fill(0);
  let cells = [];
  if (prize) {
    const order = shuffle([0, 1, 2, 3, 4, 5, 6, 7, 8]);
    cells = order.slice(0, 3).sort((a, b) => a - b);
    for (const c of cells) grid[c] = prize.symbol;
    counts[prize.symbol] = 3;
  }
  // every other cell: a symbol that has fewer than 2 so far (and never the winning one again)
  for (let i = 0; i < 9; i++) {
    if (grid[i] >= 0) continue;
    const open = [];
    for (let s = 0; s < SCRATCH_SYMBOLS; s++) if (counts[s] < 2) open.push(s);
    const s = open[crypto.randomInt(open.length)];
    grid[i] = s;
    counts[s]++;
  }
  return { grid, win: prize ? prize.symbol : -1, cells, mult: prize ? prize.mult : 0 };
}

/** A win after the lottery tax: 1% of the profit (payout over stake) goes into the lottery pot. */
function taxed(stake, payout) {
  const profit = payout - stake;
  if (profit <= TAX_OVER) return payout;
  const tax = Math.floor(profit * TAX_RATE);
  if (tax <= 0) return payout;
  lotteryPot = Math.min(2_000_000_000, lotteryPot + tax);
  saveCasinoSoon();
  return payout - tax;
}

/** The lottery pot, for the Prize Wheel (and older mods' Lottery card). */
function lotteryInfo() {
  return { t: 'lottery', pot: Math.floor(lotteryPot), odds: LOTTERY_GRAND_ODDS, onWheel: true };
}

function shopOf(name) {
  const key = name.toLowerCase();
  let d = shopData[key];
  if (!d) d = shopData[key] = { owned: [] };
  if (!Array.isArray(d.owned)) d.owned = [];
  return d;
}

/** What a player shows off: {color, title, cardback} values of what they have on (missing when nothing). */
function looksOf(name) {
  const d = shopData[name.toLowerCase()];
  const out = {};
  if (!d) return out;
  for (const kind of SHOP_KINDS) {
    const item = d[kind] && SHOP_BY_ID.get(d[kind]);
    if (item && d.owned.includes(item.id)) out[kind] = item.value;
  }
  return out;
}

function shopMsg(name) {
  const d = shopOf(name);
  return { t: 'shop', items: SHOP, owned: d.owned, equipped: { color: d.color || null, title: d.title || null, cardback: d.cardback || null } };
}

/** Adds a player's name colour and title to a chat line. */
function withLooks(out, name) {
  const l = looksOf(name);
  if (l.color !== undefined) out.color = l.color;
  if (l.title !== undefined) out.title = l.title;
  return out;
}

/** Posts a win line in everyone's chat. */
function announceWin(client, text) {
  const out = { t: 'chat', id: newId(), from: client.name, at: Date.now(), text, kind: 'win' };
  chatLog.push(out);
  if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
  saveChatSoon();
  for (const c of players.values()) send(c, out);
  log(text);
}

/** Adds chips to a wallet (never above the cap) and saves soon. */
function credit(e, n) {
  e.score = Math.max(0, Math.min(2_000_000_000, e.score + n));
  e.at = Date.now();
  saveBoardsSoon();
}

// ---------- hi-lo ----------
/** name (lower case) -> {id, bet, cards, mult, state, payout, at} */
const hiloGames = new Map();

/** Card ranks 0..12 are 2..ace. Chance that the next card is higher or the same / lower or the same. */
function hiloChance(card, guess) {
  const r = card % 13;
  return guess === 'hi' ? (13 - r) / 13 : (r + 1) / 13;
}

function hiloNext(g, guess) {
  const p = hiloChance(g.cards[g.cards.length - 1], guess);
  return p >= 1 ? null : Math.floor((g.fair || 1) / p * HILO_EDGE * 100 + 1e-9) / 100;
}

function hiloMsg(g) {
  return {
    t: 'hilo', id: g.id, bet: g.bet, cards: g.cards, mult: Math.floor(g.mult * 100 + 1e-9) / 100, wins: g.wins, state: g.state,
    hi: g.state === 'playing' ? hiloNext(g, 'hi') : null, lo: g.state === 'playing' ? hiloNext(g, 'lo') : null, payout: g.payout || 0,
  };
}

function hiloCashOut(client, g) {
  g.state = 'cashed';
  g.payout = taxed(g.bet, Math.floor(g.bet * Math.floor(g.mult * 100 + 1e-9) / 100));
  const e = wallet(client.name);
  credit(e, g.payout);
  hiloGames.delete(client.name.toLowerCase());
  send(client, hiloMsg(g));
  send(client, chipsMsg(e, refillIfBroke(e)));
  if (g.payout >= g.bet * 50 && g.payout >= 5000) announceWin(client, `${client.name} won ${g.payout} chips on Hi-Lo!`);
}

// ---------- prize wheel ----------
/** name (lower case) -> when the last free spin was */
let wheelFree = {};

function wheelInfo(name) {
  return { t: 'wheel_info', wedges: WHEEL, cost: WHEEL_COST, wait: wheelWait(name), pot: Math.floor(lotteryPot), odds: LOTTERY_GRAND_ODDS };
}

function wheelWait(name) {
  const last = wheelFree[name.toLowerCase()] || 0;
  return Math.max(0, last + WHEEL_FREE_MS - Date.now());
}

// ---------- trio poker ----------
/** name (lower case) -> {id, ante, pair, deck, player, dealer, state, at} */
const trioGames = new Map();

/** [rank class, tiebreak values high to low]; card ranks 0..12 are 2..ace, and A-2-3 is the lowest straight. */
function trioRank(cards) {
  const r = cards.map(c => c % 13).sort((a, b) => b - a);
  const flush = cards.every(c => Math.floor(c / 13) === Math.floor(cards[0] / 13));
  const wheel = r[0] === 12 && r[1] === 1 && r[2] === 0;
  const straight = (r[0] - r[1] === 1 && r[1] - r[2] === 1) || wheel;
  const high = wheel ? [1, 0, -1] : r;
  if (straight && flush) return [5, high];
  if (r[0] === r[1] && r[1] === r[2]) return [4, r];
  if (straight) return [3, high];
  if (flush) return [2, r];
  if (r[0] === r[1]) return [1, [r[0], r[2]]];
  if (r[1] === r[2]) return [1, [r[1], r[0]]];
  return [0, r];
}

function trioCompare(a, b) {
  if (a[0] !== b[0]) return a[0] - b[0];
  for (let i = 0; i < a[1].length; i++) if (a[1][i] !== b[1][i]) return a[1][i] - b[1][i];
  return 0;
}

function trioMsg(g) {
  const done = g.state !== 'deciding';
  const out = { t: 'trio', id: g.id, ante: g.ante, pair: g.pair, cards: g.player, hand: TRIO_HANDS[trioRank(g.player)[0]], state: g.state };
  if (done) Object.assign(out, g.result, { dealer: g.dealer, dealerHand: TRIO_HANDS[trioRank(g.dealer)[0]] });
  return out;
}

// ---------- roulette ----------
const roulette = { round: 0, phase: 'idle', endsAt: 0, bets: [], last: [], number: null, payouts: [], timer: null, seats: new Set() };

/** What a bet returns (stake included) per chip for the number spun, or 0. */
function rouletteMult(kind, value, n) {
  const red = ROULETTE_RED.has(n);
  switch (kind) {
    case 'number': return n === value ? 36 : 0;
    case 'red': return n > 0 && red ? 2 : 0;
    case 'black': return n > 0 && !red ? 2 : 0;
    case 'odd': return n > 0 && n % 2 === 1 ? 2 : 0;
    case 'even': return n > 0 && n % 2 === 0 ? 2 : 0;
    case 'low': return n >= 1 && n <= 18 ? 2 : 0;
    case 'high': return n >= 19 ? 2 : 0;
    case 'dozen': return n > 0 && Math.floor((n - 1) / 12) === value ? 3 : 0;
    case 'column': return n > 0 && (n - 1) % 3 === value ? 3 : 0;
    default: return 0;
  }
}

function rouletteBetValid(kind, value) {
  if (kind === 'number') return Number.isInteger(value) && value >= 0 && value <= 36;
  if (kind === 'dozen' || kind === 'column') return Number.isInteger(value) && value >= 0 && value <= 2;
  return ['red', 'black', 'odd', 'even', 'low', 'high'].includes(kind);
}

function rouletteState() {
  return {
    t: 'roulette', round: roulette.round, phase: roulette.phase, left: Math.max(0, roulette.endsAt - Date.now()),
    bets: roulette.bets.map(b => ({ name: b.name, kind: b.kind, value: b.value, amount: b.amount })),
    players: [...roulette.seats].map(c => c.name), last: roulette.last,
    ...(roulette.phase === 'spin' ? { number: roulette.number, payouts: roulette.payouts } : {}),
  };
}

function broadcastRoulette() {
  const msg = rouletteState();
  for (const c of roulette.seats) send(c, msg);
}

function rouletteRound() {
  clearTimeout(roulette.timer);
  roulette.round++;
  roulette.phase = 'betting';
  roulette.bets = [];
  roulette.number = null;
  roulette.payouts = [];
  roulette.endsAt = Date.now() + ROULETTE_BET_MS;
  roulette.timer = setTimeout(rouletteSpin, ROULETTE_BET_MS);
  broadcastRoulette();
}

function rouletteIdle() {
  clearTimeout(roulette.timer);
  roulette.phase = 'idle';
  roulette.bets = [];
  roulette.endsAt = 0;
}

function rouletteSpin() {
  return withLedger('roulette', null, () => rouletteSpinNow());
}

function rouletteSpinNow() {
  if (!roulette.bets.length) {
    // nobody bet: keep the betting window open while anyone is at the table
    return roulette.seats.size ? rouletteRound() : rouletteIdle();
  }
  const n = crypto.randomInt(37);
  roulette.number = n;
  roulette.phase = 'spin';
  roulette.endsAt = Date.now() + ROULETTE_SPIN_MS;
  roulette.last = [n, ...roulette.last].slice(0, 12);
  const won = new Map(); // name lower case -> {name, payout}
  for (const b of roulette.bets) {
    const key = b.name.toLowerCase();
    const w = won.get(key) || { name: b.name, payout: 0, bet: 0 };
    w.payout += Math.floor(b.amount * rouletteMult(b.kind, b.value, n) * ROULETTE_BONUS);
    w.bet += b.amount;
    won.set(key, w);
  }
  for (const w of won.values()) w.payout = taxed(w.bet, w.payout);
  roulette.payouts = [...won.values()].map(w => ({ name: w.name, payout: w.payout, bet: w.bet }));
  for (const w of won.values()) {
    const e = wallet(w.name);
    e.score = Math.min(2_000_000_000, e.score + w.payout);
    e.at = Date.now();
    const refilled = refillIfBroke(e);
    const c = findPlayer(w.name);
    if (c) send(c, chipsMsg(e, refilled));
  }
  saveBoardsSoon();
  broadcastRoulette();
  roulette.timer = setTimeout(() => (roulette.seats.size ? rouletteRound() : rouletteIdle()), ROULETTE_SPIN_MS);
}

function rouletteLeave(client) {
  if (!roulette.seats.delete(client)) return;
  if (!roulette.seats.size && roulette.phase === 'betting' && !roulette.bets.length) rouletteIdle();
  broadcastRoulette();
}

// ---------- texas hold'em ----------
// Cards are 0-51: rank = c % 13 (0 = two ... 12 = ace), suit = floor(c / 13).

/** A 5-card hand as a sortable number: category, then the ranks that break ties. */
function score5(cards) {
  const ranks = cards.map(c => c % 13).sort((a, b) => b - a);
  const flush = cards.every(c => Math.floor(c / 13) === Math.floor(cards[0] / 13));
  const uniq = [...new Set(ranks)];
  let straightHigh = -1;
  if (uniq.length === 5) {
    if (uniq[0] - uniq[4] === 4) straightHigh = uniq[0];
    else if (uniq[0] === 12 && uniq[1] === 3) straightHigh = 3; // A-2-3-4-5
  }
  const counts = new Map();
  for (const r of ranks) counts.set(r, (counts.get(r) || 0) + 1);
  const groups = [...counts.entries()].sort((a, b) => b[1] - a[1] || b[0] - a[0]);
  const shape = groups.map(g => g[1]).join('');
  let cat;
  let order = groups.map(g => g[0]);
  if (straightHigh >= 0 && flush) { cat = 8; order = [straightHigh]; }
  else if (shape === '41') cat = 7;
  else if (shape === '32') cat = 6;
  else if (flush) { cat = 5; order = ranks; }
  else if (straightHigh >= 0) { cat = 4; order = [straightHigh]; }
  else if (shape === '311') cat = 3;
  else if (shape === '221') cat = 2;
  else if (shape === '2111') cat = 1;
  else { cat = 0; order = ranks; }
  let v = cat;
  for (let i = 0; i < 5; i++) v = v * 13 + (order[i] ?? 0);
  return v;
}

/** The best 5 of up to 7 cards: {score, cat}. */
function bestHand(cards) {
  let best = -1;
  const n = cards.length;
  for (let a = 0; a < n; a++) for (let b = a + 1; b < n; b++) {
    const five = cards.filter((_, i) => i !== a && i !== b);
    if (n === 7) { const sc = score5(five); if (sc > best) best = sc; }
  }
  if (n === 5) best = score5(cards);
  if (n === 6) for (let a = 0; a < 6; a++) { const sc = score5(cards.filter((_, i) => i !== a)); if (sc > best) best = sc; }
  return { score: best, cat: Math.floor(best / 13 ** 5) };
}

function holdemNew(session) {
  return withLedger('holdem', undefined, () => holdemNewNow(session));
}

function holdemNewNow(session) {
  const seats = session.players.map(p => {
    const e = wallet(p.name);
    const refilled = refillIfBroke(e);
    const stack = Math.min(e.score, HOLDEM_BUYIN);
    e.score -= stack;
    e.at = Date.now();
    send(p, chipsMsg(e, refilled));
    return { name: p.name, stack, hole: [], bet: 0, total: 0, folded: true, allin: false, acted: false, left: false, inHand: false, show: false };
  });
  saveBoardsSoon();
  session.holdem = {
    seats, button: crypto.randomInt(seats.length), hand: 0, phase: 'waiting', street: '', board: [], deck: [],
    currentBet: 0, minRaise: HOLDEM_BB, toAct: -1, turnEndsAt: 0, timer: null, result: null, startCount: seats.length,
  };
  session.holdem.timer = setTimeout(() => holdemDeal(session), 1500);
}

function holdemSeat(h, name) {
  return h.seats.find(s => s.name.toLowerCase() === name.toLowerCase());
}

function holdemNext(h, from, pred) {
  const n = h.seats.length;
  for (let k = 1; k <= n; k++) {
    const i = (from + k) % n;
    if (pred(h.seats[i])) return i;
  }
  return -1;
}

function holdemPut(s, amount) {
  const n = Math.max(0, Math.min(amount, s.stack));
  s.stack -= n;
  s.bet += n;
  s.total += n;
  if (s.stack === 0) s.allin = true;
}

function holdemDeal(session) {
  const h = session.holdem;
  if (!h || !sessions.has(session.id)) return;
  clearTimeout(h.timer);
  const able = h.seats.filter(s => !s.left && s.stack > 0);
  if (able.length < 2) return holdemFinish(session);
  h.hand++;
  h.deck = shuffle([...Array(52).keys()]);
  h.board = [];
  h.result = null;
  for (const s of h.seats) {
    s.inHand = !s.left && s.stack > 0;
    s.folded = !s.inHand;
    s.hole = s.inHand ? [h.deck.pop(), h.deck.pop()] : [];
    s.bet = 0; s.total = 0; s.allin = false; s.acted = false; s.show = false;
  }
  h.button = holdemNext(h, h.button, s => s.inHand);
  const headsUp = able.length === 2;
  const sb = headsUp ? h.button : holdemNext(h, h.button, s => s.inHand);
  const bb = holdemNext(h, sb, s => s.inHand);
  holdemPut(h.seats[sb], HOLDEM_SB);
  holdemPut(h.seats[bb], HOLDEM_BB);
  h.sb = sb; h.bb = bb;
  h.currentBet = HOLDEM_BB;
  h.minRaise = HOLDEM_BB;
  h.street = 'preflop';
  h.phase = 'betting';
  h.toAct = bb;
  holdemAdvance(session, true);
}

/** Moves the hand on after an action (or the blinds): next player, next street, or the showdown. */
function holdemAdvance(session, fromBlinds) {
  const h = session.holdem;
  clearTimeout(h.timer);
  const live = h.seats.filter(s => s.inHand && !s.folded);
  if (live.length === 1) return holdemEndHand(session, false);
  const canAct = live.filter(s => !s.allin);
  const roundDone = canAct.every(s => s.acted && s.bet === h.currentBet) || (canAct.length <= 1 && canAct.every(s => s.bet >= h.currentBet));
  if (!roundDone || fromBlinds && canAct.length > 1) {
    const next = holdemNext(h, h.toAct, s => s.inHand && !s.folded && !s.allin && (!s.acted || s.bet < h.currentBet));
    if (next >= 0) {
      h.toAct = next;
      h.turnEndsAt = Date.now() + HOLDEM_TURN_MS;
      h.timer = setTimeout(() => holdemTimeout(session, next), HOLDEM_TURN_MS);
      return holdemBroadcast(session);
    }
  }
  // the betting round is over: next street
  for (const s of h.seats) { s.bet = 0; s.acted = false; }
  h.currentBet = 0;
  h.minRaise = HOLDEM_BB;
  const deal = n => { for (let i = 0; i < n; i++) h.board.push(h.deck.pop()); };
  if (h.street === 'preflop') { h.street = 'flop'; deal(3); }
  else if (h.street === 'flop') { h.street = 'turn'; deal(1); }
  else if (h.street === 'turn') { h.street = 'river'; deal(1); }
  else return holdemEndHand(session, true);
  if (canAct.length <= 1) {
    // everyone (or all but one) is all in: run the board out
    h.toAct = -1;
    holdemBroadcast(session);
    h.timer = setTimeout(() => holdemAdvance(session, false), 1200);
    return;
  }
  h.toAct = h.button;
  const next = holdemNext(h, h.button, s => s.inHand && !s.folded && !s.allin);
  h.toAct = next;
  h.turnEndsAt = Date.now() + HOLDEM_TURN_MS;
  h.timer = setTimeout(() => holdemTimeout(session, next), HOLDEM_TURN_MS);
  holdemBroadcast(session);
}

function holdemTimeout(session, seat) {
  const h = session.holdem;
  if (!h || h.phase !== 'betting' || h.toAct !== seat) return;
  const s = h.seats[seat];
  if (s.bet >= h.currentBet) s.acted = true;
  else s.folded = true;
  holdemAdvance(session, false);
}

function holdemAct(session, client, msg) {
  const h = session.holdem;
  if (!h || h.phase !== 'betting') return fail(client, 'Wait for the next hand');
  const i = h.seats.findIndex(s => s.name.toLowerCase() === client.name.toLowerCase());
  if (i < 0 || i !== h.toAct) return fail(client, "It isn't your turn");
  const s = h.seats[i];
  const toCall = h.currentBet - s.bet;
  switch (msg.action) {
    case 'fold': s.folded = true; break;
    case 'check':
      if (toCall > 0) return fail(client, `You need to call ${toCall}`);
      break;
    case 'call': holdemPut(s, toCall); break;
    case 'raise': {
      // amount: what my bet on this street becomes
      const to = msg.amount;
      if (!Number.isInteger(to)) return fail(client, 'Bad raise');
      const max = s.bet + s.stack;
      if (to > max) return fail(client, "You don't have that many chips");
      if (to < h.currentBet + h.minRaise && to < max) return fail(client, `Raise to at least ${h.currentBet + h.minRaise}`);
      if (to <= h.currentBet) return fail(client, 'That is not a raise');
      const size = to - h.currentBet;
      holdemPut(s, to - s.bet);
      if (size >= h.minRaise) {
        h.minRaise = size;
        for (const o of h.seats) if (o !== s) o.acted = false;
      }
      h.currentBet = to;
      break;
    }
    case 'allin': {
      const to = s.bet + s.stack;
      holdemPut(s, s.stack);
      if (to > h.currentBet) {
        const size = to - h.currentBet;
        if (size >= h.minRaise) {
          h.minRaise = size;
          for (const o of h.seats) if (o !== s) o.acted = false;
        }
        h.currentBet = to;
      }
      break;
    }
    default: return fail(client, 'Bad action');
  }
  s.acted = true;
  holdemAdvance(session, false);
}

/** Pays the pots: side pots for all-ins, split ties evenly (odd chips to the first winner after the button). */
function holdemEndHand(session, showdown) {
  const h = session.holdem;
  clearTimeout(h.timer);
  for (const s of h.seats) s.bet = 0;
  const live = h.seats.filter(s => s.inHand && !s.folded);
  const won = new Map();
  const handOf = new Map();
  if (!showdown || live.length === 1) {
    const total = h.seats.reduce((a, s) => a + s.total, 0);
    live[0].stack += total;
    won.set(live[0].name, total);
  } else {
    for (const s of live) handOf.set(s, bestHand([...s.hole, ...h.board]));
    const levels = [...new Set(live.map(s => s.total))].sort((a, b) => a - b);
    // chips folded players put in above every live player's total go to the top level
    const most = Math.max(...h.seats.map(s => s.total));
    if (most > levels[levels.length - 1]) levels[levels.length - 1] = most;
    let prev = 0;
    for (const lvl of levels) {
      let pot = 0;
      for (const s of h.seats) pot += Math.max(0, Math.min(s.total, lvl) - prev);
      const eligible = live.filter(s => s.total >= Math.min(lvl, Math.max(...live.map(x => x.total))));
      prev = lvl;
      if (!pot || !eligible.length) continue;
      const top = Math.max(...eligible.map(s => handOf.get(s).score));
      const winners = eligible.filter(s => handOf.get(s).score === top);
      // order winners from the first seat after the button
      winners.sort((a, b) => ((h.seats.indexOf(a) - h.button - 1 + h.seats.length) % h.seats.length) - ((h.seats.indexOf(b) - h.button - 1 + h.seats.length) % h.seats.length));
      const share = Math.floor(pot / winners.length);
      let rest = pot - share * winners.length;
      for (const w of winners) {
        const amt = share + (rest-- > 0 ? 1 : 0);
        w.stack += amt;
        won.set(w.name, (won.get(w.name) || 0) + amt);
      }
    }
    for (const s of live) s.show = true;
  }
  // the lottery tax on each winner's profit (what they won over what they put in)
  for (const [name, amount] of won) {
    const s = holdemSeat(h, name);
    if (!s) continue;
    const kept = taxed(s.total, amount);
    s.stack -= amount - kept;
    won.set(name, kept);
  }
  h.phase = 'result';
  h.toAct = -1;
  h.result = {
    showdown: showdown && live.length > 1,
    winners: [...won.entries()].map(([name, amount]) => {
      const s = holdemSeat(h, name);
      const hd = handOf.get(s);
      return { name, amount, hand: hd ? HOLDEM_HANDS[hd.cat] : null };
    }),
  };
  holdemBroadcast(session);
  h.timer = setTimeout(() => holdemDeal(session), HOLDEM_NEXT_MS);
}

/** Cashes a seat's stack out to its wallet. */
function holdemCashOut(s) {
  return withLedger('holdem', undefined, () => holdemCashOutNow(s));
}

function holdemCashOutNow(s) {
  if (s.stack <= 0) return;
  const e = wallet(s.name);
  e.score = Math.min(2_000_000_000, e.score + s.stack);
  e.at = Date.now();
  s.stack = 0;
  saveBoardsSoon();
  const c = findPlayer(s.name);
  if (c) send(c, chipsMsg(e, false));
}

/** The table is over (one player has every chip, or everyone left): everyone cashes out. */
function holdemFinish(session) {
  const h = session.holdem;
  if (!h || h.phase === 'over') return;
  clearTimeout(h.timer);
  const winner = h.seats.filter(s => !s.left && s.stack > 0);
  h.phase = 'over';
  h.toAct = -1;
  h.result = { ...(h.result || {}), tableWinner: winner.length === 1 ? winner[0].name : null };
  holdemBroadcast(session);
  for (const s of h.seats) holdemCashOut(s);
  if (winner.length === 1 && h.startCount >= 2) {
    const out = { t: 'chat', id: newId(), from: winner[0].name, at: Date.now(), text: `${winner[0].name} won a Texas Hold'em table`, kind: 'win' };
    chatLog.push(out);
    if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
    saveChatSoon();
    for (const c of players.values()) send(c, out);
  }
}

/** A player leaves: they fold any hand they're in and take their stack back to their wallet. */
function holdemLeave(session, client) {
  const h = session.holdem;
  if (!h) return;
  const s = holdemSeat(h, client.name);
  if (!s || s.left) return;
  s.left = true;
  const wasTurn = h.phase === 'betting' && h.seats[h.toAct] === s;
  if (h.phase === 'betting' && s.inHand && !s.folded) s.folded = true;
  holdemCashOut(s);
  if (h.phase === 'over') return;
  const able = h.seats.filter(x => !x.left && (x.stack > 0 || x.inHand && !x.folded));
  if (h.phase === 'betting' && (wasTurn || h.seats.filter(x => x.inHand && !x.folded).length <= 1)) holdemAdvance(session, false);
  else holdemBroadcast(session);
  if (able.length < 2 && h.phase !== 'betting') holdemFinish(session);
}

function holdemPublic(session, forName) {
  const h = session.holdem;
  const me = forName ? holdemSeat(h, forName) : null;
  const out = {
    t: 'holdem', id: session.id, hand: h.hand, phase: h.phase, street: h.street, board: h.board,
    pot: h.phase === 'betting' ? h.seats.reduce((a, s) => a + s.total, 0) : 0, currentBet: h.currentBet, minRaise: h.minRaise,
    toAct: h.toAct >= 0 ? h.seats[h.toAct].name : null, turnLeft: h.toAct >= 0 ? Math.max(0, h.turnEndsAt - Date.now()) : 0,
    button: h.seats[h.button] ? h.seats[h.button].name : null, sb: HOLDEM_SB, bb: HOLDEM_BB,
    seats: h.seats.map(s => ({
      name: s.name, stack: s.stack, bet: s.bet, total: s.total, folded: s.folded, allin: s.allin, left: s.left, inHand: s.inHand,
      cards: s.show || (me === s) ? s.hole : s.hole.length ? [-1, -1] : [],
    })),
    result: h.result,
  };
  if (me && h.phase === 'betting') {
    out.you = { toCall: Math.max(0, Math.min(h.currentBet - me.bet, me.stack)), minRaiseTo: h.currentBet + h.minRaise, maxRaiseTo: me.bet + me.stack };
  }
  return out;
}

function holdemBroadcast(session) {
  if (!session.holdem) return;
  for (const p of session.players) send(p, holdemPublic(session, p.name));
  const pub = holdemPublic(session, null);
  for (const sp of session.spectators) send(sp, pub);
}

/** Starting chips for each player of a chip game (broke players get topped up first). */
function startChips(seated) {
  const out = {};
  for (const p of seated) {
    const e = wallet(p.name);
    if (refillIfBroke(e)) send(p, chipsMsg(e, true));
    out[p.name] = e.score;
  }
  return out;
}

// ---------- profiles ----------
/** Everything the relay knows about one player, for their profile card. */
function profileOf(name) {
  const key = name.toLowerCase();
  let display = name;
  let known = false;
  const wins = {}, bests = {}, plays = {};
  let chips = null, chipsRank = null, jamesTime = 0;
  for (const [board, m] of boards) {
    const e = m.get(key);
    if (!e) continue;
    known = true;
    display = e.name;
    if (board === CHIPS_BOARD) {
      chips = e.score;
      chipsRank = ranked(board).findIndex(x => x.name.toLowerCase() === key) + 1;
    } else if (board.startsWith('wins_')) {
      if (board !== 'wins_all') wins[board.slice(5)] = e.score;
    } else if (board.startsWith('plays_')) {
      plays[board.slice(6)] = e.score;
    } else if (board === 'james_time') {
      jamesTime = e.score;
    } else {
      bests[board] = e.score;
    }
  }
  const top = obj => Object.entries(obj).sort((a, b) => b[1] - a[1])[0];
  const fav = top(plays) || top(wins);
  const online = findPlayer(name);
  let playing = null;
  if (online) {
    for (const id of online.sessions) {
      const sn = sessions.get(id);
      if (sn && !sn.ai) { playing = sn.game; break; }
    }
  }
  const totalWins = Object.values(wins).reduce((a, b) => a + b, 0);
  return {
    t: 'profile', name: online ? online.name : display, known: known || !!online, online: !!online, playing,
    chips, chipsRank, wins, totalWins, bests, plays, favourite: fav ? fav[0].replace(/_team$/, '') : null, jamesTime,
    ...looksOf(online ? online.name : display),
  };
}

/** Counts a match started, per player and game (for "favourite game" on profiles). */
function countPlays(session) {
  for (const n of session.names) addToBoard('plays_' + session.game, n, 1);
}

// ---------- friend wagers ----------
/** A wager from an invite: a whole number of chips (at least the minimum bet), or 'all'. null: none. */
function parseWager(v) {
  if (v === undefined || v === null || v === 0) return null;
  if (v === 'all') return { all: true, amount: 0 };
  if (Number.isInteger(v) && v >= CHIPS_MIN_BET && v <= CHIPS_MAX_DELTA) return { all: false, amount: v };
  return undefined; // bad
}

/** What the wager comes to for these players right now (all in: the most every one of them can cover). */
function wagerAmount(w, clients) {
  if (!w.all) return w.amount;
  return Math.min(...clients.map(c => wallet(c.name).score));
}

/** The first of these players who can't cover the amount, or null. */
function cantCover(amount, clients) {
  return clients.find(c => wallet(c.name).score < amount) || null;
}

function holdStake(name, amount) {
  const e = wallet(name);
  withLedger('wager', undefined, () => { e.score -= amount; });
  e.held = (e.held || 0) + amount;
  e.at = Date.now();
  saveBoardsSoon();
}

/** Lets go of a held stake; give: how many chips the player gets (their stake back, a share of the pot, or 0). */
function releaseStake(name, amount, give) {
  const e = wallet(name);
  e.held = Math.max(0, (e.held || 0) - amount);
  if (!e.held) delete e.held;
  withLedger('wager', undefined, () => { e.score = Math.min(2_000_000_000, e.score + give); });
  e.at = Date.now();
  saveBoardsSoon();
  return e;
}

/** Holds every player's stake for the next round of a wagered match. */
function wagerEscrow(session) {
  const w = session.wager;
  w.round++;
  w.state = 'live';
  w.stakes = new Map();
  w.reports = new Map();
  w.out = new Set();
  w.ready = new Set();
  w.pending = null;
  clearTimeout(w.timer);
  w.timer = null;
  for (const p of session.players) {
    holdStake(p.name, w.amount);
    w.stakes.set(p.name, w.amount);
    send(p, chipsMsg(wallet(p.name), false));
  }
  wagerBroadcast(session);
}

function wagerView(session, extra) {
  const w = session.wager;
  let pot = 0;
  for (const a of w.stakes.values()) pot += a;
  return { t: 'wager', id: session.id, round: w.round, amount: w.amount, pot, state: w.state, ...(extra || {}) };
}

function wagerBroadcast(session, extra) {
  const msg = wagerView(session, extra);
  for (const p of session.players) send(p, msg);
  for (const sp of session.spectators) send(sp, msg);
}

/** Names of players still in the round (not forfeited by leaving), as the session knows them. */
function wagerInPlay(session) {
  const w = session.wager;
  return [...w.stakes.keys()].filter(n => !w.out.has(n));
}

/** A player's view of who won this round: their names in the match, sorted, or null if it's not valid. */
function wagerWinners(session, list) {
  if (!Array.isArray(list) || list.length > 4) return null;
  const out = [];
  for (const n of list) {
    const name = typeof n === 'string' && session.names.find(x => x.toLowerCase() === n.toLowerCase());
    if (!name) return null;
    if (!out.includes(name)) out.push(name);
  }
  return out.sort();
}

function onOutcome(session, client, list) {
  const w = session.wager;
  if (!w || w.state !== 'live') return;
  const me = session.names.find(n => n.toLowerCase() === client.name.toLowerCase());
  if (!me || !w.stakes.has(me) || w.out.has(me) || w.reports.has(me)) return;
  const winners = wagerWinners(session, list);
  if (!winners) return fail(client, 'Bad result');
  w.reports.set(me, winners);
  const waiting = wagerInPlay(session).filter(n => !w.reports.has(n));
  if (!waiting.length) return wagerSettle(session);
  if (!w.timer) w.timer = setTimeout(() => wagerSettle(session), WAGER_REPORT_MS);
}

/**
 * Pays out a live round. Every report must agree (a player who never reported can't block it); a draw or a
 * disagreement gives each player their own stake back. Forfeited stakes stay in the pot for the winners.
 */
function wagerSettle(session, forcedWinner) {
  const w = session.wager;
  if (!w || w.state !== 'live') return;
  clearTimeout(w.timer);
  w.timer = null;
  const reports = [...w.reports.values()].map(r => r.join(','));
  let winners = null;
  let reason = '';
  if (forcedWinner) {
    winners = [forcedWinner];
    reason = 'forfeit';
  } else if (reports.length && reports.every(r => r === reports[0])) {
    // winners must still be in the round
    winners = w.reports.values().next().value.filter(n => !w.out.has(n));
    if (!winners.length) {
      winners = null;
      reason = 'draw';
    }
  } else {
    reason = reports.length ? 'disagree' : 'no_result';
  }
  let pot = 0;
  for (const a of w.stakes.values()) pot += a;
  const payouts = {};
  if (winners) {
    const share = Math.floor(pot / winners.length);
    let rest = pot - share * winners.length;
    for (const [name, stake] of w.stakes) {
      let give = 0;
      if (winners.includes(name)) {
        give = taxed(stake, share + (rest > 0 ? rest : 0));
        rest = 0;
      }
      payouts[name] = give;
      const e = releaseStake(name, stake, give);
      refillIfBroke(e);
      const c = findPlayer(name);
      if (c) send(c, chipsMsg(e, false));
    }
  } else {
    // a draw: everyone still in gets their stake back, and forfeited stakes are shared among them.
    // A disagreement (or no result at all): everyone gets their own stake back.
    const inPlay = wagerInPlay(session);
    let spare = 0;
    if (reason === 'draw') for (const n of w.out) spare += w.stakes.get(n) || 0;
    const extra = inPlay.length ? Math.floor(spare / inPlay.length) : 0;
    for (const [name, stake] of w.stakes) {
      const forfeited = reason === 'draw' && w.out.has(name) && inPlay.length > 0;
      const give = forfeited ? 0 : stake + (reason === 'draw' ? extra : 0);
      payouts[name] = give;
      const e = releaseStake(name, stake, give);
      refillIfBroke(e);
      const c = findPlayer(name);
      if (c) send(c, chipsMsg(e, false));
    }
  }
  w.state = 'settled';
  w.settledAt = Date.now();
  w.announcedWin = false;
  w.ready = new Set();
  wagerBroadcast(session, { winners: winners || [], payouts, reason });
  w.lastPot = pot;
  log(`session ${session.id} wager round ${w.round}: pot ${pot} -> ${winners ? winners.join(', ') : reason}`);
  // the chat line, once per round, now with the chips
  if (winners && winners.length && reason !== 'forfeit') {
    const pend = w.pending || {};
    const others = session.names.filter(n => !winners.includes(n));
    const line = others.length ? resultLine(session.game, winners, others, pend.score || null, pend.points ?? null) : null;
    if (line) {
      const each = winners.length > 1 ? ` and won ${Math.floor(pot / winners.length)} chips each` : ` and won ${pot} chips`;
      postWinLine(winners[0], line + each);
      w.announcedWin = true;
    }
  } else if (w.pending && w.pending.text) {
    postWinLine(w.pending.from, w.pending.text);
  }
  w.pending = null;
}

function postWinLine(from, text) {
  const out = { t: 'chat', id: newId(), from, at: Date.now(), text, kind: 'win' };
  chatLog.push(out);
  if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
  saveChatSoon();
  for (const c of players.values()) send(c, out);
}

/** A player leaves a wagered match: mid-round (before saying who won) that's a loss. */
function wagerLeave(session, client) {
  const w = session.wager;
  if (!w) return;
  const me = [...w.stakes.keys()].find(n => n.toLowerCase() === client.name.toLowerCase());
  if (w.state === 'live' && me && !w.reports.has(me) && !w.out.has(me)) {
    w.out.add(me);
    const left = wagerInPlay(session);
    if (left.length === 1) return wagerSettle(session, left[0]); // last one standing takes the pot
    if (left.length === 0) return wagerSettle(session);
    if (left.every(n => w.reports.has(n))) return wagerSettle(session);
    wagerBroadcast(session);
  } else if (w.state === 'settled' && me) {
    w.ready.delete(me);
  }
}

// ---------- chat ----------
let chatLog = [];
let chatSaveTimer = null;

function loadChat() {
  try {
    const data = JSON.parse(fs.readFileSync(CHAT_FILE, 'utf8'));
    if (Array.isArray(data)) chatLog = data.filter(m => m && (typeof m.text === 'string' || m.gif || m.item || m.image)).slice(-CHAT_HISTORY);
  } catch (e) {
    if (e.code !== 'ENOENT') log(`Could not read ${CHAT_FILE}: ${e.message}`);
  }
}

function saveChatSoon() {
  if (chatSaveTimer) return;
  chatSaveTimer = setTimeout(saveChatNow, 2000);
}

function saveChatNow() {
  clearTimeout(chatSaveTimer);
  chatSaveTimer = null;
  try {
    fs.writeFileSync(CHAT_FILE + '.tmp', JSON.stringify(chatLog));
    fs.renameSync(CHAT_FILE + '.tmp', CHAT_FILE);
  } catch (e) {
    log(`Could not save ${CHAT_FILE}: ${e.message}`);
  }
}

/** Strips control and Minecraft formatting characters, trims and caps the length. */
// pictures players can link in chat: direct https links on these big image hosts only, so a link
// can't be used to collect players' IP addresses
const IMAGE_HOSTS = ['i.imgur.com', 'cdn.discordapp.com', 'media.discordapp.net'];
const IMAGE_HOST_SUFFIXES = ['.tenor.com', '.giphy.com', '.klipy.com'];
function imageLink(url) {
  if (typeof url !== 'string' || url.length > 600) return null;
  let u;
  try { u = new URL(url); } catch { return null; }
  if (u.protocol !== 'https:' || u.username || u.password || (u.port && u.port !== '443')) return null;
  const host = u.hostname.toLowerCase();
  if (!IMAGE_HOSTS.includes(host) && !IMAGE_HOST_SUFFIXES.some(s => host.endsWith(s))) return null;
  if (!/\.(gif|png|jpe?g)$/i.test(u.pathname)) return null;
  return u.toString();
}

function cleanChat(text) {
  if (typeof text !== 'string') return '';
  // eslint-disable-next-line no-control-regex
  const t = text.replace(/[\u0000-\u001f\u007f-\u009f\u00a7\u2028\u2029\u202a-\u202e\u2066-\u2069]/g, '').replace(/\s+/g, ' ').trim();
  return [...t].slice(0, CHAT_MAX_LEN).join('');
}

/** Token bucket: CHAT_BURST at once, refilling one per second. */
function chatAllowed(client) {
  const now = Date.now();
  client.chatTokens = Math.min(CHAT_BURST, client.chatTokens + (now - client.chatRefill) / 1000);
  client.chatRefill = now;
  if (client.chatTokens < 1) return false;
  client.chatTokens -= 1;
  return true;
}

/**
 * An item shown off in chat, as plain data only (never raw NBT/components):
 * {id:'minecraft:diamond_sword', name, count, lines:[tooltip lines], damage, maxDamage, rarity, glint}.
 * Returns null when it isn't valid.
 */
function cleanItem(item) {
  if (!item || typeof item !== 'object') return null;
  const id = typeof item.id === 'string' ? item.id : '';
  if (!/^[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,64}$/.test(id)) return null;
  const out = { id, name: cleanChat(item.name).slice(0, 64) || id };
  const int = (v, lo, hi) => (Number.isInteger(v) && v >= lo && v <= hi ? v : undefined);
  out.count = int(item.count, 1, 999) ?? 1;
  const lines = Array.isArray(item.lines) ? item.lines.slice(0, 16).map(l => cleanChat(l).slice(0, 80)).filter(Boolean) : [];
  if (lines.length) out.lines = lines;
  const maxDamage = int(item.maxDamage, 1, 100000);
  const damage = int(item.damage, 0, 100000);
  if (maxDamage !== undefined && damage !== undefined && damage <= maxDamage) {
    out.maxDamage = maxDamage;
    out.damage = damage;
  }
  if (['common', 'uncommon', 'rare', 'epic'].includes(item.rarity)) out.rarity = item.rarity;
  if (item.glint === true) out.glint = true;
  return out;
}

// ---------- GIFs (KLIPY) ----------
/** gif id -> {id, title, preview:{url,w,h}, full:{url,w,h}}, for ids the relay has handed out. */
const gifMedia = new Map();
/** 'search:q:page' -> {at, items} */
const gifCache = new Map();

function pickMedia(sizes, order) {
  for (const size of order) {
    const m = sizes && sizes[size] && sizes[size].gif;
    if (m && typeof m.url === 'string' && safeMediaUrl(m.url)) {
      return { url: m.url, w: Number(m.width) || 0, h: Number(m.height) || 0, bytes: Number(m.size) || 0 };
    }
  }
  return null;
}

/** Only https links on KLIPY's own hosts are passed to players. */
function safeMediaUrl(url) {
  try {
    const u = new URL(url);
    return u.protocol === 'https:' && (u.hostname === 'klipy.com' || u.hostname.endsWith('.klipy.com'));
  } catch (_) {
    return false;
  }
}

function rememberGif(item) {
  gifMedia.delete(item.id);
  gifMedia.set(item.id, item);
  while (gifMedia.size > GIF_MEDIA_MAX) gifMedia.delete(gifMedia.keys().next().value);
}

/** Calls KLIPY and returns trimmed items: [{id, title, preview, full}]. */
async function klipyFetch(kind, q, page, customer) {
  const params = new URLSearchParams({ page: String(page), per_page: '24', customer_id: customer, content_filter: KLIPY_FILTER, format_filter: 'gif' });
  if (kind === 'search') params.set('q', q);
  const url = `${KLIPY_BASE}/${encodeURIComponent(KLIPY_KEY)}/gifs/${kind === 'search' ? 'search' : 'trending'}?${params}`;
  const res = await fetch(url, { signal: AbortSignal.timeout(8000), headers: { accept: 'application/json' } });
  if (!res.ok) throw new Error(`KLIPY answered ${res.status}`);
  const body = await res.json();
  const list = body && body.data && Array.isArray(body.data.data) ? body.data.data : [];
  const items = [];
  for (const g of list) {
    if (!g || (typeof g.id !== 'number' && typeof g.id !== 'string') || !g.file) continue;
    const preview = pickMedia(g.file, ['xs', 'sm', 'md']);
    const full = pickMedia(g.file, ['sm', 'md', 'xs']);
    if (!preview || !full) continue;
    const item = { id: String(g.id).slice(0, 64), title: cleanChat(String(g.title || '')).slice(0, 80), preview, full };
    rememberGif(item);
    items.push(item);
  }
  return { items, more: !!(body && body.data && body.data.has_next) };
}

function gifSearchAllowed(client) {
  const now = Date.now();
  client.gifTimes = client.gifTimes.filter(t => now - t < 60_000);
  if (client.gifTimes.length >= GIF_SEARCHES_PER_MIN) return false;
  client.gifTimes.push(now);
  return true;
}

async function handleGifSearch(client, msg) {
  const kind = msg.t === 'gif_trending' ? 'trending' : 'search';
  const q = kind === 'search' ? cleanChat(msg.q).slice(0, 60) : '';
  const page = Number.isInteger(msg.page) && msg.page >= 1 && msg.page <= 20 ? msg.page : 1;
  const reply = { t: 'gif_results', kind, q, page, req: typeof msg.req === 'number' ? msg.req : undefined };
  if (!KLIPY_KEY) return send(client, { ...reply, items: [], error: 'GIFs are off on this relay (no KLIPY key)' });
  if (kind === 'search' && !q) return send(client, { ...reply, items: [] });
  if (!gifSearchAllowed(client)) return send(client, { ...reply, items: [], error: 'Slow down a little' });
  const cacheKey = `${kind}:${q.toLowerCase()}:${page}`;
  const hit = gifCache.get(cacheKey);
  if (hit && Date.now() - hit.at < GIF_CACHE_MS) {
    for (const it of hit.items) rememberGif(it);
    return send(client, { ...reply, items: hit.items, more: hit.more });
  }
  // KLIPY wants a stable id per user; send a hash, never the player's name
  const customer = crypto.createHash('sha256').update('minigames:' + client.name.toLowerCase()).digest('hex').slice(0, 32);
  try {
    const { items, more } = await klipyFetch(kind, q, page, customer);
    gifCache.set(cacheKey, { at: Date.now(), items, more });
    if (gifCache.size > 500) gifCache.delete(gifCache.keys().next().value);
    send(client, { ...reply, items, more });
  } catch (e) {
    log(`GIF ${kind} failed: ${e.message}`);
    send(client, { ...reply, items: [], error: "Couldn't reach KLIPY, try again" });
  }
}

function log(...args) {
  console.log(new Date().toISOString(), ...args);
}

function newId() {
  return crypto.randomBytes(6).toString('hex');
}

function send(client, obj) {
  if (!client || client.socket.destroyed) return;
  client.socket.write(JSON.stringify(obj) + '\n');
}

function onlineList() {
  return [...players.values()].map(c => ({ name: c.name, uuid: c.uuid }));
}

function broadcastOnline() {
  const msg = { t: 'online', players: onlineList() };
  for (const c of players.values()) send(c, msg);
}

function findPlayer(name) {
  return typeof name === 'string' ? players.get(name.toLowerCase()) : undefined;
}

/** Ended matches, kept a little while so late win reports still count: id -> session. */
const recentSessions = new Map();

function endSession(session, reason, leaver) {
  if (!sessions.delete(session.id)) return;
  if (session.wager && session.wager.state === 'live') {
    // reports already in can still settle it (the timer runs on); with none, everyone gets their stake back
    if (!session.wager.reports.size) wagerSettle(session);
    else if (!session.wager.timer) session.wager.timer = setTimeout(() => wagerSettle(session), WAGER_REPORT_MS);
  }
  if (session.holdem) {
    // whoever is still seated takes their stack home
    clearTimeout(session.holdem.timer);
    session.holdem.phase = 'over';
    for (const s of session.holdem.seats) holdemCashOut(s);
  }
  session.endedAt = Date.now();
  recentSessions.set(session.id, session);
  for (const p of session.players) {
    p.sessions.delete(session.id);
    if (p !== leaver) send(p, { t: 'ended', id: session.id, reason, name: leaver ? leaver.name : undefined });
  }
  if (leaver) leaver.sessions.delete(session.id);
  for (const sp of session.spectators) {
    sp.watching.delete(session.id);
    send(sp, { t: 'ended', id: session.id, reason, name: leaver ? leaver.name : undefined, spectating: true });
  }
  session.spectators.clear();
  log(`session ${session.id} (${session.game}) ended: ${reason}`);
}

/** A player leaves a session: group matches go on while 2 or more remain. */
function leaveSession(session, client, reason) {
  holdemLeave(session, client);
  wagerLeave(session, client);
  if (session.group && session.players.length > 2) {
    session.players = session.players.filter(p => p !== client);
    client.sessions.delete(session.id);
    const msg = { t: 'member_left', id: session.id, name: client.name, reason };
    for (const p of session.players) send(p, msg);
    for (const sp of session.spectators) send(sp, msg);
    record(session, msg);
    log(`session ${session.id}: ${client.name} ${reason}, ${session.players.length} remain`);
  } else {
    endSession(session, reason, client);
  }
}

// ---------- matches and spectators ----------
function newSession(id, game, players, first, group) {
  return {
    id, game, group: !!group, players, names: players.map(p => p.name), first,
    started: Date.now(), spectators: new Set(), log: [], logBytes: 0, logFull: false,
    counted: new Set(), announced: new Set(),
  };
}

/** Keeps a copy of match traffic so a spectator who joins late can catch up. */
function record(session, msg) {
  if (session.logFull) return;
  const size = JSON.stringify(msg).length;
  if (session.log.length >= MAX_LOG_ENTRIES || session.logBytes + size > MAX_LOG_BYTES) {
    session.logFull = true;
    session.log = [];
    return;
  }
  session.log.push(msg);
  session.logBytes += size;
}

function sendSpectators(session) {
  const names = [...session.spectators].map(c => c.name);
  for (const p of session.players) send(p, { t: 'spectators', id: session.id, names });
  for (const sp of session.spectators) send(sp, { t: 'spectators', id: session.id, names });
}

function gamesList() {
  return [...sessions.values()].map(s => ({
    id: s.id, game: s.game, group: s.group, players: s.ai ? s.names : s.players.map(p => p.name), ai: !!s.ai,
    spectators: s.spectators.size, started: s.started, watchable: !s.logFull,
  }));
}

function stopSpectating(client, id) {
  const session = sessions.get(id);
  client.watching.delete(id);
  if (session && session.spectators.delete(client)) sendSpectators(session);
}

// ---------- group lobbies ----------
function lobbyView(lobby) {
  return {
    t: 'lobby', id: lobby.id, game: lobby.game, host: lobby.host.name,
    players: [...lobby.members].map(([c, state]) => ({ name: c.name, state })),
    ...(lobby.wager ? { wager: wagerAmount(lobby.wager, [...lobby.members].filter(([, st]) => st !== 'declined').map(([c]) => c)), allIn: lobby.wager.all } : {}),
  };
}

/** Sends the lobby's state to the host and to every invitee still in it. */
function sendLobby(lobby) {
  const view = lobbyView(lobby);
  for (const [c, state] of lobby.members) {
    if (state !== 'declined') send(c, view);
  }
}

function closeLobby(lobby, reason) {
  if (!lobbies.delete(lobby.id)) return;
  for (const [c, state] of lobby.members) {
    if (state !== 'declined') send(c, { t: 'lobby_gone', id: lobby.id, reason });
  }
  log(`lobby ${lobby.id} closed: ${reason}`);
}

/** Marks an invitee as out; closes the lobby when nobody is left to play with the host. */
function dropFromLobby(lobby, client) {
  lobby.members.set(client, 'declined');
  const open = [...lobby.members.values()].some(s => s === 'waiting' || s === 'accepted');
  if (!open) closeLobby(lobby, 'declined');
  else sendLobby(lobby);
}

function hostedLobby(client) {
  for (const l of lobbies.values()) if (l.host === client) return l;
  return undefined;
}

function shuffle(list) {
  for (let i = list.length - 1; i > 0; i--) {
    const j = crypto.randomInt(i + 1);
    [list[i], list[j]] = [list[j], list[i]];
  }
  return list;
}

function dropInvitesFor(client) {
  for (const inv of invites.values()) {
    if (inv.from === client || inv.to === client) {
      invites.delete(inv.id);
      const other = inv.from === client ? inv.to : inv.from;
      send(other, { t: 'invite_gone', id: inv.id, reason: 'offline' });
    }
  }
  for (const lobby of [...lobbies.values()]) {
    if (lobby.host === client) closeLobby(lobby, 'offline');
    else if (lobby.members.has(client) && lobby.members.get(client) !== 'declined') dropFromLobby(lobby, client);
  }
}

// ---------- match results in chat ----------
const GAME_NAMES = {
  tictactoe: 'Tic Tac Toe', connect4: 'Connect 4', rps: 'Rock Paper Scissors', battleship: 'Battleship',
  chess: 'Chess', wordweave: 'Wordweave', colorburst: 'Colorburst',
};

/** "A, B and C" */
function nameList(names) {
  return names.length < 2 ? names.join('') : names.slice(0, -1).join(', ') + ' and ' + names[names.length - 1];
}

/** The chat line for a won match, or null for games that don't get one (Blackjack is against the house). */
function resultLine(game, team, others, score, points) {
  const name = GAME_NAMES[game];
  if (!name) return null;
  if (team.length > 1) return `${nameList(team)} have beaten ${nameList(others)} in 2v2 ${name}`;
  const w = team[0];
  if (game === 'rps') return `${w} has won ${name}${score ? ' ' + score : ''} against ${nameList(others)}`;
  if (game === 'wordweave') return `${w} just won ${name}${points !== null ? ' with ' + points + ' points' : ''}`;
  return `${w} has beaten ${nameList(others)} in ${name}`;
}


// ---------- admins and moderation ----------
/** bans/mutes: name lower case -> {name, until (0 = for good), reason, by}; disabled: game ids; log: newest last */
let moderation = { bans: {}, mutes: {}, disabled: [], log: [], staff: [] };
let modSaveTimer = null;
const ADMIN_LOG_MAX = 500;
// pranks any player can buy for chips (price, and how long a timed one lasts)
const PRANK_SHOP = {
  sound: { price: 1000 },
  james: { price: 5000, seconds: 5 },
  hotbar: { price: 5000, seconds: 5 },
  potato: { price: 5000, seconds: 5 },
  timeout: { price: 25000 },
};
const PRANK_SHOP_COOLDOWN_MS = Number(process.env.PRANK_SHOP_COOLDOWN_MS) || 20_000;
const PRANKS = new Set(['james', 'james_worse', 'notice', 'sound', 'dinnerbone', 'hotbar', 'potato', 'herobrine', 'jumpscare', 'all', 'timeout', 'stop']);
// a Minecraft sound id such as minecraft:entity.creeper.primed (any namespace, so modpack sounds work too)
const SOUND_ID = /^([a-z0-9_.-]{1,40}:)?[a-z0-9_./-]{1,100}$/;
// Admins may do everything. Mods only get the permissions an admin ticks for them; each action needs one.
const PERM_OF = {
  chips_set: 'chips', chips_give: 'chips', wallet_reset: 'chips', jackpot_set: 'chips',
  mute: 'chat', unmute: 'chat', chat_delete: 'chat', announce: 'chat',
  kick: 'kick', ban: 'ban', unban: 'ban', match_end: 'matches',
  board_remove: 'scores', board_reset: 'scores', game_toggle: 'games', prank: 'pranks',
};
const ALL_PERMS = ['chat', 'kick', 'ban', 'chips', 'pranks', 'matches', 'games', 'scores'];
const DEFAULT_MOD_PERMS = ['chat', 'kick'];
// actions a mod can't aim at an admin, whatever their permissions
const NOT_ON_ADMINS = new Set(['kick', 'ban', 'mute', 'prank', 'chips_set', 'chips_give', 'wallet_reset']);

function cleanPerms(list) {
  return Array.isArray(list) ? ALL_PERMS.filter(p => list.includes(p)) : [...DEFAULT_MOD_PERMS];
}

/** A Minecraft UUID as 32 lower-case hex digits, or '' if it isn't one. */
function normUuid(u) {
  const t = typeof u === 'string' ? u.replace(/-/g, '').toLowerCase() : '';
  return /^[0-9a-f]{32}$/.test(t) ? t : '';
}

/** Does this staff entry (added in the Staff tab) mean this connected player? */
function staffMatches(entry, c) {
  if (!c || !c.name) return false;
  return (!!entry.uuid && normUuid(c.uuid) === entry.uuid) || (!!entry.name && entry.name.toLowerCase() === c.name.toLowerCase());
}

/** Signs a player in with a role, and tells their mod what they may do. */
function grantRole(c, role, perms, staffId) {
  c.role = role;
  c.perms = role === 'mod' ? new Set(cleanPerms(perms)) : null;
  c.staffId = staffId || null;
  send(c, { t: 'admin', ok: true, role, perms: role === 'mod' ? [...c.perms] : ALL_PERMS });
}

/** A staff entry's key goes to that player's mod, which saves it and signs in. */
function deliverStaffKey(entry, c, by) {
  send(c, { t: 'admin_key', key: entry.key, role: entry.role, by: by || entry.by || '' });
  entry.delivered = true;
  saveModerationSoon();
}

/** On connect: hand over keys for staff added while this player was away. */
function deliverPendingStaff(c) {
  for (const e of moderation.staff) if (!e.delivered && staffMatches(e, c)) deliverStaffKey(e, c);
}

/** The Staff tab: add, change or remove admins and mods. Full admins only. */
function staffAct(client, msg, act) {
  const by = client.name;
  if (act === 'staff_add') {
    const name = typeof msg.name === 'string' ? msg.name.trim() : '';
    let uuid = normUuid(msg.uuid);
    if (msg.uuid && !uuid) return "That isn't a UUID";
    if (name && !NAME_RE.test(name)) return "That isn't a Minecraft name";
    let who = name;
    const online = name ? findPlayer(name) : [...players.values()].find(c => uuid && normUuid(c.uuid) === uuid);
    if (!uuid && online) uuid = normUuid(online.uuid);
    if (!who && online) who = online.name;
    if (!who && !uuid) return 'Type a name or a UUID';
    const role = msg.role === 'mod' ? 'mod' : 'admin';
    if (who && ADMINS.some(a => a.name && a.name.toLowerCase() === who.toLowerCase())) return `${who} is already an admin in config.json`;
    const probe = { name: who, uuid };
    if (moderation.staff.some(e => (e.uuid && e.uuid === uuid) || (e.name && who && e.name.toLowerCase() === who.toLowerCase()))) return `${who || uuid} is already staff: change them in the list`;
    if (moderation.staff.length >= 100) return 'That is a lot of staff';
    const entry = { id: newId(), name: who, uuid, role, perms: role === 'mod' ? [...DEFAULT_MOD_PERMS] : [], key: crypto.randomBytes(9).toString('base64url'), by, at: Date.now(), delivered: false };
    moderation.staff.push(entry);
    saveModerationSoon();
    const target = [...players.values()].find(c => staffMatches(probe, c));
    if (target) deliverStaffKey(entry, target, by);
    send(client, { t: 'staff_key', id: entry.id, who: who || uuid, key: entry.key, delivered: !!target });
    adminLog(by, role === 'mod' ? 'added mod' : 'added admin', who || uuid, uuid && who ? uuid : '');
    return null;
  }
  const entry = moderation.staff.find(e => e.id === String(msg.id || ''));
  if (!entry) return 'They were already removed';
  const who = entry.name || entry.uuid;
  const signedIn = [...players.values()].filter(c => c.staffId === entry.id);
  if (act === 'staff_update') {
    if (msg.role === 'mod' || msg.role === 'admin') entry.role = msg.role;
    if (Array.isArray(msg.perms)) entry.perms = cleanPerms(msg.perms);
    if (entry.role === 'mod' && !entry.perms.length && !Array.isArray(msg.perms)) entry.perms = [...DEFAULT_MOD_PERMS];
    saveModerationSoon();
    for (const c of signedIn) grantRole(c, entry.role, entry.perms, entry.id);
    adminLog(by, 'changed staff', who, entry.role === 'mod' ? `mod: ${entry.perms.join(', ') || 'nothing'}` : 'admin');
    return null;
  }
  if (act === 'staff_remove') {
    moderation.staff = moderation.staff.filter(e => e !== entry);
    saveModerationSoon();
    for (const c of signedIn) {
      c.role = null;
      c.perms = null;
      c.staffId = null;
      send(c, { t: 'admin', ok: false, removed: true });
    }
    adminLog(by, 'removed staff', who);
    return null;
  }
  return 'Unknown admin action';
}

function loadModeration() {
  try {
    const d = JSON.parse(fs.readFileSync(MOD_FILE, 'utf8'));
    moderation = {
      bans: d.bans && typeof d.bans === 'object' ? d.bans : {},
      mutes: d.mutes && typeof d.mutes === 'object' ? d.mutes : {},
      disabled: Array.isArray(d.disabled) ? d.disabled.filter(g => typeof g === 'string' && GAME_RE.test(g)) : [],
      log: Array.isArray(d.log) ? d.log.slice(-ADMIN_LOG_MAX) : [],
      staff: Array.isArray(d.staff) ? d.staff.filter(e => e && typeof e.id === 'string' && typeof e.key === 'string' && (e.name || e.uuid))
        .map(e => ({ ...e, role: e.role === 'mod' ? 'mod' : 'admin', perms: cleanPerms(e.perms), uuid: normUuid(e.uuid) })) : [],
    };
  } catch (e) {
    if (e.code !== 'ENOENT') log(`Could not read ${MOD_FILE}: ${e.message}`);
  }
}

function saveModerationSoon() {
  if (modSaveTimer) return;
  modSaveTimer = setTimeout(saveModerationNow, 1000);
}

function saveModerationNow() {
  clearTimeout(modSaveTimer);
  modSaveTimer = null;
  try {
    fs.writeFileSync(MOD_FILE + '.tmp', JSON.stringify(moderation, null, 1));
    fs.renameSync(MOD_FILE + '.tmp', MOD_FILE);
  } catch (e) {
    log(`Could not save ${MOD_FILE}: ${e.message}`);
  }
}

function adminLog(by, act, target, detail) {
  const entry = { at: Date.now(), by, act, target: target || '', detail: detail || '' };
  moderation.log.push(entry);
  if (moderation.log.length > ADMIN_LOG_MAX) moderation.log = moderation.log.slice(-ADMIN_LOG_MAX);
  saveModerationSoon();
  log(`admin ${by}: ${act} ${target || ''} ${detail || ''}`.trim());
  // admins online see it live
  for (const c of players.values()) if (c.role) send(c, { t: 'admin_log_add', entry });
}

/** The active ban or mute for a name (expired ones are dropped), or null. */
function activeMark(table, name) {
  const key = String(name).toLowerCase();
  const m = moderation[table][key];
  if (!m) return null;
  if (m.until && m.until <= Date.now()) {
    delete moderation[table][key];
    saveModerationSoon();
    return null;
  }
  return m;
}

function untilText(until) {
  if (!until) return 'for good';
  const mins = Math.max(1, Math.round((until - Date.now()) / 60000));
  return mins < 120 ? `for ${mins} more minute${mins === 1 ? '' : 's'}` : mins < 2880 ? `for ${Math.round(mins / 60)} more hours` : `for ${Math.round(mins / 1440)} more days`;
}

function gameDisabled(game) {
  return moderation.disabled.includes(game);
}

/** The game a casino or match message is for, so switched-off games can be refused in one place. */
function gameOfMsg(msg) {
  switch (msg.t) {
    case 'invite': case 'group_invite': return typeof msg.game === 'string' ? msg.game : null;
    case 'mines_start': return 'mines';
    case 'plinko_drop': return 'plinko';
    case 'coinflip_flip': return 'coinflip';
    case 'slots_spin': return 'slots';
    case 'roulette_join': case 'roulette_bet': return 'roulette';
    case 'scratch_buy': return 'scratch';
    case 'hilo_start': return 'hilo';
    case 'wheel_spin': return 'wheel';
    case 'trio_deal': return 'trio';
    default: return null;
  }
}

function sameKey(a, b) {
  const x = Buffer.from(String(a)), y = Buffer.from(String(b));
  return x.length === y.length && crypto.timingSafeEqual(x, y);
}

function adminState(forClient) {
  const now = Date.now();
  const playing = new Map();
  for (const s of sessions.values()) for (const p of s.players) {
    const k = p.name.toLowerCase();
    playing.set(k, [...(playing.get(k) || []), s.game]);
  }
  const list = [...players.values()].map(c => ({
    name: c.name,
    chips: wallet(c.name).score,
    muted: activeMark('mutes', c.name) ? (moderation.mutes[c.name.toLowerCase()].until || 0) : null,
    playing: playing.get(c.name.toLowerCase()) || [],
    role: c.role || '',
  }));
  const matches = [...sessions.values()].map(s => ({
    id: s.id, game: s.game, players: s.names || s.players.map(p => p.name),
    pot: s.wager && s.wager.state === 'live' ? [...s.wager.stakes.values()].reduce((a, b) => a + b, 0) : 0,
    age: Math.round((now - (s.started || now)) / 1000),
    vsAi: !!s.ai,
  }));
  const bans = Object.values(moderation.bans).filter(b => activeMark('bans', b.name)).map(b => ({ name: b.name, until: b.until || 0, reason: b.reason || '' }));
  const mutes = Object.values(moderation.mutes).filter(m => activeMark('mutes', m.name)).map(m => ({ name: m.name, until: m.until || 0 }));
  const out = { t: 'admin_state', players: list, matches, bans, mutes, disabled: moderation.disabled, jackpot, boards: [...boards.keys()].sort() };
  if (forClient && forClient.role === 'admin') {
    // keys stay on the relay: the adder sees a new key once, in 'staff_key'
    out.staff = moderation.staff.map(e => ({ id: e.id, name: e.name, uuid: e.uuid, role: e.role, perms: e.perms, by: e.by, at: e.at,
      delivered: !!e.delivered, online: [...players.values()].some(c => c.staffId === e.id) }));
    out.owners = ADMINS.map(a => ({ name: a.name, role: a.role }));
  }
  return out;
}

function int(v, min, max) {
  return Number.isInteger(v) && v >= min && v <= max ? v : null;
}

/** One admin action. Returns an error text, or null when it worked. */
function adminAct(client, msg) {
  const act = String(msg.act || '');
  if (act.startsWith('staff_')) return client.role === 'admin' ? staffAct(client, msg, act) : 'Only admins can change staff';
  if (client.role !== 'admin' && !(client.perms && client.perms.has(PERM_OF[act]))) return "Mods can't do that";
  const name = typeof msg.name === 'string' ? msg.name.slice(0, 16) : '';
  const target = findPlayer(name);
  if (client.role !== 'admin' && NOT_ON_ADMINS.has(act) && (target ? target.role === 'admin' : ADMINS.concat(moderation.staff).some(a => a.role === 'admin' && a.name && a.name.toLowerCase() === name.toLowerCase()))) return "Mods can't do that to an admin";
  const by = client.name;
  switch (act) {
    case 'chips_set':
    case 'chips_give': {
      if (!NAME_RE.test(name)) return 'Pick a player';
      const amount = int(msg.amount, act === 'chips_set' ? 0 : -CHIPS_MAX_DELTA, CHIPS_MAX_DELTA);
      if (amount === null) return 'Bad amount';
      const e = wallet(name);
      const before = e.score;
      e.score = Math.max(0, Math.min(CHIPS_MAX_DELTA, act === 'chips_set' ? amount : e.score + amount));
      e.at = Date.now();
      saveBoardsSoon();
      if (target) send(target, chipsMsg(e, false));
      adminLog(by, act === 'chips_set' ? 'set chips' : amount >= 0 ? 'gave chips' : 'took chips', e.name, `${before} -> ${e.score}`);
      return null;
    }
    case 'wallet_reset': {
      if (!NAME_RE.test(name)) return 'Pick a player';
      const e = wallet(name);
      const before = e.score;
      e.score = CHIPS_START;
      e.at = Date.now();
      saveBoardsSoon();
      if (target) send(target, chipsMsg(e, false));
      adminLog(by, 'reset wallet', e.name, `${before} -> ${CHIPS_START}`);
      return null;
    }
    case 'jackpot_set': {
      const amount = int(msg.amount, JACKPOT_SEED, CHIPS_MAX_DELTA);
      if (amount === null) return `The jackpot can't go under ${JACKPOT_SEED}`;
      const before = jackpot;
      jackpot = amount;
      saveCasinoSoon();
      adminLog(by, 'set jackpot', '', `${before} -> ${amount}`);
      return null;
    }
    case 'mute': {
      if (!NAME_RE.test(name)) return 'Pick a player';
      const mins = int(msg.minutes, 0, 525600);
      if (mins === null) return 'Bad time';
      moderation.mutes[name.toLowerCase()] = { name: target ? target.name : name, until: mins ? Date.now() + mins * 60000 : 0, by };
      saveModerationSoon();
      if (target) send(target, { t: 'moderation', kind: 'muted', text: `An admin muted you in Minigames chat ${untilText(moderation.mutes[name.toLowerCase()].until)}` });
      adminLog(by, 'muted', name, mins ? `${mins} min` : 'for good');
      return null;
    }
    case 'unmute': {
      if (!moderation.mutes[name.toLowerCase()]) return `${name} isn't muted`;
      delete moderation.mutes[name.toLowerCase()];
      saveModerationSoon();
      if (target) send(target, { t: 'moderation', kind: 'unmuted', text: 'You can chat in Minigames again' });
      adminLog(by, 'unmuted', name);
      return null;
    }
    case 'kick': {
      if (!target) return `${name} isn't online`;
      if (target.role && client.role !== 'admin') return "Mods can't kick admins";
      adminLog(by, 'kicked', target.name);
      send(target, { t: 'error', msg: 'An admin disconnected you from Minigames', fatal: true, kicked: true });
      target.socket.end();
      setTimeout(() => target.socket.destroy(), 500).unref();
      return null;
    }
    case 'ban': {
      if (!NAME_RE.test(name)) return 'Pick a player';
      if (name.toLowerCase() === by.toLowerCase()) return "You can't ban yourself";
      const mins = int(msg.minutes, 0, 5256000);
      if (mins === null) return 'Bad time';
      const reason = cleanChat(msg.reason || '').slice(0, 100);
      const ban = { name: target ? target.name : name, until: mins ? Date.now() + mins * 60000 : 0, reason, by };
      moderation.bans[name.toLowerCase()] = ban;
      saveModerationSoon();
      adminLog(by, 'banned', ban.name, (mins ? `${mins} min` : 'for good') + (reason ? `: ${reason}` : ''));
      if (target) {
        send(target, { t: 'error', msg: `You're banned from Minigames ${untilText(ban.until)}${reason ? ': ' + reason : ''}`, fatal: true, banned: true });
        target.socket.end();
        setTimeout(() => target.socket.destroy(), 500).unref();
      }
      return null;
    }
    case 'unban': {
      if (!moderation.bans[name.toLowerCase()]) return `${name} isn't banned`;
      delete moderation.bans[name.toLowerCase()];
      saveModerationSoon();
      adminLog(by, 'unbanned', name);
      return null;
    }
    case 'match_end': {
      const session = sessions.get(String(msg.id || ''));
      if (!session) return 'That match already ended';
      const w = session.wager;
      let note = '';
      if (w && w.state === 'live') {
        // an admin ending it gives everyone their stake back
        w.reports.clear();
        wagerSettle(session);
        note = ', stakes returned';
      }
      adminLog(by, 'ended match', (session.names || []).join(' vs '), session.game + note);
      endSession(session, 'An admin ended this match');
      return null;
    }
    case 'chat_delete': {
      const id = String(msg.id || '');
      const i = chatLog.findIndex(m => m.id === id);
      if (i < 0) return 'That message is gone already';
      const [m] = chatLog.splice(i, 1);
      saveChatSoon();
      for (const c of players.values()) send(c, { t: 'chat_delete', id });
      adminLog(by, 'deleted a message', m.from, (m.text || (m.gif ? '[GIF]' : '[item]')).slice(0, 60));
      return null;
    }
    case 'announce': {
      const text = cleanChat(msg.text || '').slice(0, 160);
      if (!text) return 'Type an announcement';
      for (const c of players.values()) send(c, { t: 'announce', text, from: by });
      adminLog(by, 'announced', '', text);
      return null;
    }
    case 'board_remove': {
      if (!NAME_RE.test(name)) return 'Pick a player';
      const which = typeof msg.board === 'string' ? msg.board : 'all';
      let n = 0;
      for (const [board, m] of boards) {
        if (board === CHIPS_BOARD) continue; // chips have their own tools
        if (which !== 'all' && board !== which) continue;
        if (m.delete(name.toLowerCase())) n++;
      }
      saveBoardsSoon();
      adminLog(by, 'removed from leaderboards', name, which === 'all' ? `${n} board(s)` : which);
      return null;
    }
    case 'board_reset': {
      const board = typeof msg.board === 'string' ? msg.board : '';
      if (!boards.has(board) || board === CHIPS_BOARD) return 'Pick a leaderboard';
      boards.get(board).clear();
      saveBoardsSoon();
      adminLog(by, 'reset leaderboard', '', board);
      return null;
    }
    case 'game_toggle': {
      const game = typeof msg.game === 'string' && GAME_RE.test(msg.game) ? msg.game : '';
      if (!game) return 'Pick a game';
      const off = !!msg.off;
      moderation.disabled = moderation.disabled.filter(g => g !== game);
      if (off) moderation.disabled.push(game);
      saveModerationSoon();
      adminLog(by, off ? 'switched off' : 'switched on', '', game);
      return null;
    }
    case 'prank': {
      if (!target) return `${name} isn't online`;
      const effect = String(msg.effect || '');
      if (!PRANKS.has(effect)) return 'Unknown prank';
      // forever: runs until "Stop pranks". Older mods ignore the flag and get the longest timer instead.
      const forever = msg.forever === true;
      const seconds = forever ? 600 : int(msg.seconds, 3, 600) ?? 30;
      const out = { t: 'prank', effect, seconds };
      if (forever) out.forever = true;
      if (effect === 'notice') {
        out.title = cleanChat(msg.title || '').slice(0, 40) || 'Minigames';
        out.text = cleanChat(msg.text || '').slice(0, 80);
      }
      if (effect === 'sound' && msg.sound != null) {
        const id = String(msg.sound).toLowerCase();
        if (!SOUND_ID.test(id)) return 'That isn\'t a sound id';
        out.sound = id;
        out.behind = msg.behind === true;
        out.pitch = Math.max(0.5, Math.min(2, Number(msg.pitch) || 1));
      }
      send(target, out);
      const what = effect === 'sound' && out.sound ? `sound ${out.sound}${out.behind ? ' (behind them)' : ''}` : effect;
      adminLog(by, effect === 'stop' ? 'stopped pranks on' : 'pranked', target.name, effect === 'stop' ? '' : `${what}${['notice', 'sound', 'timeout', 'jumpscare'].includes(effect) ? '' : forever ? ', until stopped' : `, ${seconds}s`}`);
      return null;
    }
    default:
      return 'Unknown admin action';
  }
}


// ---------- shared schematics (Litematica) ----------
// A player shares a Litematica placement: schem_share {name, size, sha, placement, dim, world, to} gets an
// upload token back, the mod PUTs the file (base64) to /schem/<token> on this port, and the relay offers it
// to each player in `to` (now, or when they next join, for SCHEM_OFFER_MS). They download it with
// GET /schem/<id>.litematic and their own mod places it. Files are kept for SCHEM_KEEP_MS.
const SCHEM_MAX = parseInt(process.env.SCHEM_MAX || String(10 * 1024 * 1024), 10);
const SCHEM_DIR = process.env.SCHEM_DIR || fileConfig.schemDir || path.join(__dirname, 'schem-cache');
const SCHEM_KEEP_MS = 7 * 24 * 60 * 60_000;
const SCHEM_OFFER_MS = 24 * 60 * 60_000;
const SCHEM_STORE_MAX = 300 * 1024 * 1024; // oldest files go first past this
const SCHEM_COOLDOWN_MS = parseInt(process.env.SCHEM_COOLDOWN_MS || '10000', 10);
const SCHEM_UPLOAD_MS = 5 * 60_000;         // an upload token is good for this long
const SCHEM_MAX_TARGETS = 30;
const SCHEM_ID_RE = /^[0-9a-f]{24}$/;
/** token -> {id, from, name, size, sha, placement, dim, world, to: [names], at} */
const schemUploads = new Map();
/** name (lower case) -> [offer msgs] */
const schemOffers = new Map();
/** name (lower case) -> when they last shared */
const schemLast = new Map();

function schemFile(id) {
  return path.join(SCHEM_DIR, id + '.litematic');
}

/** A file name that's safe on every system: letters, digits, space, - _ . ( ), ending in .litematic. */
function schemName(raw) {
  let n = String(raw || '').replace(/\.litematic$/i, '').replace(/[^A-Za-z0-9 _\-.()]/g, '_').replace(/^[.\s]+/, '').trim().slice(0, 48);
  if (!n) n = 'schematic';
  return n + '.litematic';
}

/** Offers still waiting for this player (old ones dropped). */
function schemOffersFor(name) {
  const key = name.toLowerCase();
  const list = (schemOffers.get(key) || []).filter(o => Date.now() - o.at < SCHEM_OFFER_MS && fs.existsSync(schemFile(o.id)));
  if (list.length) schemOffers.set(key, list); else schemOffers.delete(key);
  return list;
}

function schemDeliverPending(client) {
  for (const o of schemOffersFor(client.name)) send(client, o);
}

/** Files older than SCHEM_KEEP_MS go, then the oldest until the folder is under SCHEM_STORE_MAX. */
function schemCleanup() {
  try {
    if (!fs.existsSync(SCHEM_DIR)) return;
    const files = fs.readdirSync(SCHEM_DIR).filter(f => /^[0-9a-f]{24}\.litematic$/.test(f))
      .map(f => { const st = fs.statSync(path.join(SCHEM_DIR, f)); return { f, at: st.mtimeMs, size: st.size }; })
      .sort((a, b) => a.at - b.at);
    let total = files.reduce((t, x) => t + x.size, 0);
    for (const x of files) {
      if (Date.now() - x.at < SCHEM_KEEP_MS && total <= SCHEM_STORE_MAX) continue;
      fs.unlinkSync(path.join(SCHEM_DIR, x.f));
      total -= x.size;
    }
  } catch (e) {
    log(`Schematic cleanup failed: ${e.message}`);
  }
  for (const [t, u] of schemUploads) if (Date.now() - u.at > SCHEM_UPLOAD_MS) schemUploads.delete(t);
}
setInterval(schemCleanup, 60 * 60_000).unref();
schemCleanup();

/** schem_share: checks it and hands back an upload token. */
function schemShare(client, msg) {
  const key = client.name.toLowerCase();
  if (!Number.isInteger(msg.size) || msg.size <= 0) return fail(client, 'That schematic is empty');
  if (msg.size > SCHEM_MAX) return fail(client, `Schematics can be up to ${Math.floor(SCHEM_MAX / 1024 / 1024)} MB`);
  if (typeof msg.sha !== 'string' || !/^[0-9a-f]{64}$/.test(msg.sha)) return fail(client, 'Bad schematic');
  if (!msg.placement || typeof msg.placement !== 'object' || Array.isArray(msg.placement)) return fail(client, 'Bad placement');
  const placementText = JSON.stringify(msg.placement);
  if (placementText.length > 12_000) return fail(client, 'That placement is too big to share');
  let to;
  if (msg.to === 'all') {
    to = [...players.values()].filter(c => c !== client && c.name).map(c => c.name);
    if (!to.length) return fail(client, 'Nobody else is online');
  } else if (Array.isArray(msg.to)) {
    to = [...new Set(msg.to.filter(n => typeof n === 'string' && NAME_RE.test(n) && n.toLowerCase() !== key))].slice(0, SCHEM_MAX_TARGETS);
    if (!to.length) return fail(client, 'Pick who to share it with');
  } else {
    return fail(client, 'Pick who to share it with');
  }
  const last = schemLast.get(key) || 0;
  if (Date.now() - last < SCHEM_COOLDOWN_MS) return fail(client, 'Wait a few seconds before sharing again');
  schemLast.set(key, Date.now());
  const token = crypto.randomBytes(12).toString('hex');
  schemUploads.set(token, {
    id: crypto.randomBytes(12).toString('hex'), from: client.name, name: schemName(msg.name), size: msg.size, sha: msg.sha,
    placement: JSON.parse(placementText),
    dim: typeof msg.dim === 'string' ? msg.dim.slice(0, 80) : '', world: typeof msg.world === 'string' ? msg.world.slice(0, 120) : '',
    to, at: Date.now(), seq: Number.isInteger(msg.seq) ? msg.seq : 0,
  });
  send(client, { t: 'schem_upload', seq: Number.isInteger(msg.seq) ? msg.seq : 0, token, max: SCHEM_MAX });
}

/** The upload arrived whole: store it and offer it to everyone it's for. Returns an error text or null. */
function schemStore(u, base64) {
  let buf;
  try {
    buf = Buffer.from(base64.replace(/\s+/g, ''), 'base64');
  } catch (_) {
    return 'Bad data';
  }
  if (buf.length !== u.size) return 'Size does not match';
  if (crypto.createHash('sha256').update(buf).digest('hex') !== u.sha) return 'Checksum does not match';
  try {
    fs.mkdirSync(SCHEM_DIR, { recursive: true });
    fs.writeFileSync(schemFile(u.id), buf);
  } catch (e) {
    log(`Could not save a schematic: ${e.message}`);
    return 'The relay could not save it';
  }
  const offer = { t: 'schem_offer', id: u.id, from: u.from, name: u.name, size: u.size, sha: u.sha, placement: u.placement, dim: u.dim, world: u.world, at: Date.now() };
  let online = 0;
  for (const n of u.to) {
    const k = n.toLowerCase();
    const list = schemOffersFor(n).filter(o => !(o.from === u.from && o.name === u.name && JSON.stringify(o.placement) === JSON.stringify(u.placement)));
    list.push(offer);
    schemOffers.set(k, list.slice(-20));
    const c = findPlayer(n);
    if (c) {
      send(c, offer);
      online++;
    }
  }
  const sender = findPlayer(u.from);
  if (sender) send(sender, { t: 'schem_sent', seq: u.seq, id: u.id, name: u.name, to: u.to, online });
  log(`${u.from} shared ${u.name} (${u.size} bytes) with ${u.to.length} player(s)`);
  return null;
}

const SCHEM_GET_RE = /^\/schem\/([0-9a-f]{24})\.litematic(?:\?.*)?$/;
const SCHEM_PUT_RE = /^\/schem\/([0-9a-f]{24})(?:\?.*)?$/;

/** HTTP for schematics: GET /schem/<id>.litematic, PUT /schem/<token> (body: the file in base64). */
function schemHttp(client, method, target, head, reply, rest) {
  const socket = client.socket;
  if (method === 'GET') {
    const m = target.match(SCHEM_GET_RE);
    if (!m || !fs.existsSync(schemFile(m[1]))) return reply(404, 'Not found');
    const size = fs.statSync(schemFile(m[1])).size;
    socket.setTimeout(60_000);
    socket.write(`HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${size}\r\nConnection: close\r\n\r\n`);
    const stream = fs.createReadStream(schemFile(m[1]));
    stream.on('error', () => socket.destroy());
    socket.on('close', () => stream.destroy());
    stream.pipe(socket);
    return;
  }
  const m = target.match(SCHEM_PUT_RE);
  const u = m ? schemUploads.get(m[1]) : null;
  if (!u || Date.now() - u.at > SCHEM_UPLOAD_MS) return reply(404, 'Upload not found');
  const lenHead = head.find(h => /^content-length:/i.test(h));
  const len = lenHead ? parseInt(lenHead.split(':')[1], 10) : NaN;
  if (!Number.isInteger(len) || len <= 0 || len > Math.ceil(SCHEM_MAX * 4 / 3) + 64) return reply(413, 'Too big');
  schemUploads.delete(m[1]);
  socket.setTimeout(120_000);
  client.httpBody = { need: len, data: rest || '', done: body => {
    const err = schemStore(u, body);
    reply(err ? 400 : 200, err || 'OK');
  } };
  client.buf = '';
  schemBody(client);
}

/** Collects a PUT body; base64 is plain ASCII, so string length = bytes. */
function schemBody(client) {
  const b = client.httpBody;
  if (!b) return;
  if (client.buf) {
    b.data += client.buf;
    client.buf = '';
  }
  if (b.data.length > b.need) return client.socket.destroy();
  if (b.data.length === b.need) {
    client.httpBody = null;
    b.done(b.data);
  }
}

// ---------- message handling ----------
function handle(client, msg) {
  if (!client.name) {
    if (msg.t !== 'hello') return fail(client, 'Say hello first', true);
    if (msg.ver !== PROTOCOL_VERSION) {
      return fail(client, `Relay speaks protocol ${PROTOCOL_VERSION}, mod sent ${msg.ver}. Update the mod or relay.`, true);
    }
    if (RELAY_KEY && msg.key !== RELAY_KEY) return fail(client, 'Wrong relay key. Check config/minigames.json.', true);
    if (typeof msg.name !== 'string' || !NAME_RE.test(msg.name)) return fail(client, 'Bad player name', true);
    const ban = activeMark('bans', msg.name);
    if (ban) return fail(client, `You're banned from Minigames ${untilText(ban.until)}${ban.reason ? ': ' + ban.reason : ''}`, true);
    const existing = findPlayer(msg.name);
    if (existing) {
      // Same player reconnecting (e.g. relaunch): replace the old connection.
      send(existing, { t: 'error', msg: 'Signed in from another place', fatal: true });
      existing.socket.destroy();
      cleanup(existing);
    }
    clearTimeout(client.helloTimer);
    client.name = msg.name;
    client.uuid = typeof msg.uuid === 'string' ? msg.uuid.slice(0, 40) : '';
    players.set(client.name.toLowerCase(), client);
    log(`+ ${client.name} (${client.socket.remoteAddress}) - ${players.size} online`);
    send(client, { t: 'welcome', name: client.name, ver: PROTOCOL_VERSION, gifs: !!KLIPY_KEY });
    send(client, { t: 'chat_history', messages: chatLog });
    send(client, musicView());
    deliverPendingStaff(client);
    schemDeliverPending(client);
    broadcastOnline();
    return;
  }

  const offGame = gameOfMsg(msg);
  if (offGame && gameDisabled(offGame)) {
    return fail(client, `${GAME_NAMES[offGame] || offGame.charAt(0).toUpperCase() + offGame.slice(1)} is switched off by an admin for now`);
  }

  switch (msg.t) {
    case 'admin_login': {
      client.adminTries = (client.adminTries || 0) + 1;
      if (client.adminTries > 5) return fail(client, 'Too many tries');
      const a = ADMINS.find(x => sameKey(x.key, msg.key) && (!x.name || x.name.toLowerCase() === client.name.toLowerCase()));
      const st = a ? null : moderation.staff.find(x => sameKey(x.key, msg.key) && staffMatches(x, client));
      if (!a && !st) {
        log(`admin login failed for ${client.name}`);
        return send(client, { t: 'admin', ok: false });
      }
      const role = (a || st).role;
      grantRole(client, role, (a || st).perms, st ? st.id : null);
      log(`${client.name} signed in as ${role}`);
      break;
    }

    case 'admin_state':
      if (client.role) send(client, adminState(client));
      break;

    case 'schem_share':
      schemShare(client, msg);
      break;

    case 'schem_done': {
      // the player loaded or dismissed an offer: stop offering it
      if (typeof msg.id !== 'string' || !SCHEM_ID_RE.test(msg.id)) return;
      const key = client.name.toLowerCase();
      const list = (schemOffers.get(key) || []).filter(o => o.id !== msg.id);
      if (list.length) schemOffers.set(key, list); else schemOffers.delete(key);
      break;
    }

    case 'admin_log':
      if (client.role) send(client, { t: 'admin_log', entries: moderation.log.slice(-200) });
      break;

    case 'admin_act': {
      if (!client.role) break; // not an admin: say nothing, like an old relay
      const err = adminAct(client, msg);
      send(client, { t: 'admin_done', act: String(msg.act || ''), ok: !err, msg: err || '' });
      if (!err) send(client, adminState(client));
      break;
    }

    case 'chat': {
      // {text}, {gif: id} or {item: {...}} (any mix), optionally {to: name} for a direct message
      // (not kept in history)
      const text = cleanChat(msg.text);
      let item = null;
      if (msg.item !== undefined) {
        item = cleanItem(msg.item);
        if (!item) return fail(client, "That item couldn't be shared");
      }
      let gif = null;
      if (msg.gif !== undefined) {
        gif = gifMedia.get(String(msg.gif));
        if (!gif) return fail(client, 'That GIF expired, pick it again');
      }
      let image = null;
      if (msg.image !== undefined) {
        image = imageLink(msg.image);
        if (!image) return fail(client, 'Image links work from Imgur, Discord, Tenor, Giphy or Klipy (a direct link to the picture)');
      }
      if (!text && !gif && !item && !image) return;
      const mute = activeMark('mutes', client.name);
      if (mute) return fail(client, `You're muted in Minigames chat ${untilText(mute.until)}`);
      if (!chatAllowed(client)) return fail(client, "You're sending messages too fast");
      const out = withLooks({ t: 'chat', id: newId(), from: client.name, at: Date.now() }, client.name);
      if (text) out.text = text;
      else if (image && [...image].length <= CHAT_MAX_LEN) out.text = image; // older mods show the link
      if (gif) out.gif = gif;
      if (image) out.image = image;
      if (item) out.item = item;
      if (msg.to !== undefined) {
        const target = findPlayer(msg.to);
        if (!target) return fail(client, `${typeof msg.to === 'string' ? msg.to.slice(0, 16) : 'They'} isn't online`);
        out.to = target.name;
        send(target, out);
        if (target !== client) send(client, out);
        break;
      }
      chatLog.push(out);
      if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
      saveChatSoon();
      for (const c of players.values()) send(c, out);
      break;
    }

    case 'gif_search':
    case 'gif_trending':
      handleGifSearch(client, msg).catch(e => log(`GIF error: ${e.message}`));
      break;

    case 'ping':
      send(client, { t: 'pong' });
      break;

    case 'music_state':
    case 'music_request':
    case 'music_skip':
    case 'music_remove':
    case 'music_listen':
      handleMusic(client, msg);
      break;

    case 'list':
      send(client, { t: 'online', players: onlineList() });
      break;

    case 'invite': {
      const target = findPlayer(msg.to);
      if (typeof msg.game !== 'string' || !GAME_RE.test(msg.game)) return fail(client, 'Unknown game');
      if (!target) return fail(client, `${msg.to} isn't online with the mod`);
      if (target === client) return fail(client, "You can't invite yourself");
      for (const inv of invites.values()) {
        if (inv.from === client && inv.to === target) return fail(client, `You already invited ${target.name}`);
      }
      const wager = parseWager(msg.wager);
      if (wager === undefined) return fail(client, 'Bad wager');
      let wagerMsg = {};
      if (wager) {
        if (NO_WAGER_GAMES.has(msg.game)) return fail(client, 'That game is already played with chips');
        const amount = wagerAmount(wager, [client, target]);
        if (amount < CHIPS_MIN_BET) return fail(client, wager.all ? `One of you has under ${CHIPS_MIN_BET} chips` : 'Bad wager');
        if (!wager.all && wallet(client.name).score < amount) return fail(client, "You don't have that many chips");
        wagerMsg = { wager: amount, allIn: wager.all };
      }
      const inv = { id: newId(), from: client, to: target, game: msg.game, created: Date.now(), wager };
      invites.set(inv.id, inv);
      send(target, { t: 'invite', id: inv.id, from: client.name, game: inv.game, ...wagerMsg });
      send(client, { t: 'invite_sent', id: inv.id, to: target.name, game: inv.game, ...wagerMsg });
      log(`invite ${inv.id}: ${client.name} -> ${target.name} (${inv.game})`);
      break;
    }

    case 'accept': {
      const inv = invites.get(msg.id);
      if (!inv || inv.to !== client) return fail(client, 'That invite has expired');
      const pair = [inv.from, inv.to];
      let stake = 0;
      if (inv.wager) {
        stake = wagerAmount(inv.wager, pair);
        const short = stake < CHIPS_MIN_BET ? pair.find(c => wallet(c.name).score < CHIPS_MIN_BET) : cantCover(stake, pair);
        if (short) {
          invites.delete(inv.id);
          const why = `${short.name} doesn't have the ${stake >= CHIPS_MIN_BET ? stake : CHIPS_MIN_BET} chips for this wager any more`;
          fail(client, why);
          send(inv.from, { t: 'invite_gone', id: inv.id, reason: 'chips', by: short.name });
          return;
        }
      }
      invites.delete(inv.id);
      const id = newId();
      // Random first player, decided by the relay so both sides agree.
      const first = pair[crypto.randomInt(2)].name;
      const session = newSession(id, inv.game, pair, first, false);
      countPlays(session);
      if (CHIP_GAMES.has(inv.game)) session.chips = startChips(pair);
      sessions.set(id, session);
      pair.forEach(p => p.sessions.add(id));
      for (const p of pair) {
        const opp = p === pair[0] ? pair[1] : pair[0];
        send(p, { t: 'start', id, game: inv.game, opponent: opp.name, first, ...(session.chips ? { chips: session.chips } : {}),
          ...(stake ? { wager: stake } : {}) });
      }
      if (stake) {
        session.wager = { amount: stake, round: 0, state: 'idle', stakes: new Map(), reports: new Map(), out: new Set(), ready: new Set() };
        wagerEscrow(session);
      }
      if (inv.game === 'holdem') holdemNew(session);
      log(`session ${id} (${inv.game}) started: ${pair[0].name} vs ${pair[1].name}`);
      break;
    }

    case 'decline':
    case 'cancel': {
      const inv = invites.get(msg.id);
      if (!inv || (inv.to !== client && inv.from !== client)) return;
      invites.delete(inv.id);
      const other = inv.from === client ? inv.to : inv.from;
      send(other, { t: 'invite_gone', id: inv.id, reason: msg.t === 'decline' ? 'declined' : 'cancelled', by: client.name });
      break;
    }

    case 'group_invite': {
      // Wordweave-style group match: the host invites 1-3 players into a lobby.
      if (typeof msg.game !== 'string' || !GAME_RE.test(msg.game)) return fail(client, 'Unknown game');
      if (!Array.isArray(msg.to) || msg.to.length < 1 || msg.to.length > MAX_GROUP - 1) {
        return fail(client, `Invite 1 to ${MAX_GROUP - 1} players`);
      }
      if (hostedLobby(client)) return fail(client, 'Cancel your open lobby first');
      const targets = [];
      for (const name of msg.to) {
        const target = findPlayer(name);
        if (!target) return fail(client, `${name} isn't online with the mod`);
        if (target === client) return fail(client, "You can't invite yourself");
        if (targets.includes(target)) continue;
        targets.push(target);
      }
      const wager = parseWager(msg.wager);
      if (wager === undefined) return fail(client, 'Bad wager');
      if (wager) {
        if (NO_WAGER_GAMES.has(msg.game)) return fail(client, 'That game is already played with chips');
        const amount = wagerAmount(wager, [client, ...targets]);
        if (amount < CHIPS_MIN_BET) return fail(client, wager.all ? `Someone has under ${CHIPS_MIN_BET} chips` : 'Bad wager');
        if (!wager.all && wallet(client.name).score < amount) return fail(client, "You don't have that many chips");
      }
      const lobby = { id: newId(), host: client, game: msg.game, created: Date.now(), members: new Map([[client, 'host']]), wager };
      targets.forEach(t => lobby.members.set(t, 'waiting'));
      lobbies.set(lobby.id, lobby);
      const names = [client.name, ...targets.map(t => t.name)];
      const wagerMsg = wager ? { wager: wagerAmount(wager, [client, ...targets]), allIn: wager.all } : {};
      for (const t of targets) send(t, { t: 'group_invite', id: lobby.id, from: client.name, game: lobby.game, players: names, ...wagerMsg });
      sendLobby(lobby);
      log(`lobby ${lobby.id}: ${names.join(', ')} (${lobby.game})`);
      break;
    }

    case 'group_accept': {
      const lobby = lobbies.get(msg.id);
      if (!lobby || lobby.members.get(client) !== 'waiting') return fail(client, 'That invite has expired');
      lobby.members.set(client, 'accepted');
      sendLobby(lobby);
      break;
    }

    case 'group_decline': {
      const lobby = lobbies.get(msg.id);
      if (!lobby || lobby.host === client || !lobby.members.has(client) || lobby.members.get(client) === 'declined') return;
      send(client, { t: 'lobby_gone', id: lobby.id, reason: 'you_left' });
      dropFromLobby(lobby, client);
      break;
    }

    case 'group_cancel': {
      const lobby = lobbies.get(msg.id);
      if (lobby && lobby.host === client) closeLobby(lobby, 'cancelled');
      break;
    }

    case 'group_start': {
      const lobby = lobbies.get(msg.id);
      if (!lobby || lobby.host !== client) return fail(client, 'That lobby has closed');
      const joined = [...lobby.members].filter(([, s]) => s === 'accepted').map(([c]) => c);
      if (joined.length < 1) return fail(client, 'Nobody has accepted yet');
      let stake = 0;
      if (lobby.wager) {
        const table = [client, ...joined];
        stake = wagerAmount(lobby.wager, table);
        const short = stake < CHIPS_MIN_BET ? table.find(c => wallet(c.name).score < CHIPS_MIN_BET) : cantCover(stake, table);
        if (short) return fail(client, `${short.name} doesn't have the chips for this wager any more`);
      }
      lobbies.delete(lobby.id);
      for (const [c, s] of lobby.members) {
        if (s === 'waiting') send(c, { t: 'lobby_gone', id: lobby.id, reason: 'started' });
      }
      // Random seat order, decided by the relay so everyone agrees on it.
      const seated = shuffle([client, ...joined]);
      const id = newId();
      const names = seated.map(p => p.name);
      const session = newSession(id, lobby.game, seated, names[0], true);
      countPlays(session);
      if (CHIP_GAMES.has(lobby.game)) session.chips = startChips(seated);
      sessions.set(id, session);
      for (const p of seated) {
        p.sessions.add(id);
        send(p, { t: 'start', id, game: lobby.game, players: names, first: names[0], opponent: null, lobby: lobby.id,
          ...(session.chips ? { chips: session.chips } : {}), ...(stake ? { wager: stake } : {}) });
      }
      if (stake) {
        session.wager = { amount: stake, round: 0, state: 'idle', stakes: new Map(), reports: new Map(), out: new Set(), ready: new Set() };
        wagerEscrow(session);
      }
      if (lobby.game === 'holdem') holdemNew(session);
      log(`session ${id} (${lobby.game}) started: ${names.join(', ')}`);
      break;
    }

    case 'game': {
      // Opaque game data: forwarded to everyone else in the session, saying who sent it.
      const session = sessions.get(msg.id);
      if (!session || !session.players.includes(client)) return;
      const out = { t: 'game', id: session.id, from: client.name, data: msg.data };
      for (const p of session.players) {
        if (p !== client) send(p, out);
      }
      for (const sp of session.spectators) send(sp, out);
      record(session, out);
      break;
    }

    case 'ai_watch': {
      // A game against the computer, played on the player's own client, mirrored here so friends can
      // watch it from the Watch tab. msg.id is the client's own id for it; spectators get a relay id.
      if (typeof msg.id !== 'string' || !AI_ID_RE.test(msg.id)) return;
      if (typeof msg.game !== 'string' || !GAME_RE.test(msg.game)) return;
      if (!Array.isArray(msg.players) || msg.players.length !== 2) return;
      const bot = msg.players[1];
      if (typeof bot !== 'string' || !/^[A-Za-z0-9 ]{1,20} AI$/.test(bot)) return;
      if (!client.ai) client.ai = new Map();
      if (client.ai.has(msg.id)) return;
      if (client.ai.size >= MAX_AI_MIRRORS) {
        // drop the oldest mirror rather than refuse the new one
        const [oldId, old] = client.ai.entries().next().value;
        client.ai.delete(oldId);
        endSession(old, 'ended', client);
      }
      const id = newId();
      const session = newSession(id, msg.game, [client], client.name, false);
      session.ai = true;
      session.names = [client.name, bot];
      sessions.set(id, session);
      client.sessions.add(id);
      client.ai.set(msg.id, session);
      log(`session ${id} (${msg.game}) started: ${client.name} vs ${bot} (watchable)`);
      break;
    }

    case 'ai_game':
    case 'ai_spec': {
      // one move (or spectator-only data) from either side of a mirrored game against the computer
      const session = client.ai && client.ai.get(msg.id);
      if (!session || !sessions.has(session.id)) return;
      if (typeof msg.from !== 'string' || !session.names.includes(msg.from)) return;
      const out = { t: msg.t === 'ai_game' ? 'game' : 'spec', id: session.id, from: msg.from, data: msg.data };
      for (const sp of session.spectators) send(sp, out);
      record(session, out);
      break;
    }

    case 'ai_end': {
      const session = client.ai && client.ai.get(msg.id);
      if (!session) return;
      client.ai.delete(msg.id);
      endSession(session, 'ended', client);
      break;
    }

    case 'spec': {
      // Extra data for spectators only (for example hidden ships or racks).
      const session = sessions.get(msg.id);
      if (!session || !session.players.includes(client)) return;
      const out = { t: 'spec', id: session.id, from: client.name, data: msg.data };
      for (const sp of session.spectators) send(sp, out);
      record(session, out);
      break;
    }

    case 'score': {
      // a finished solo run; the relay keeps each player's best. Friends-only relay, so scores are trusted.
      if (typeof msg.game !== 'string' || !GAME_RE.test(msg.game)) return fail(client, 'Bad game');
      if (!Number.isInteger(msg.score) || msg.score < 0 || msg.score > MAX_SCORE) return fail(client, 'Bad score');
      if (msg.game.startsWith('wins_') || STAT_BOARDS.has(msg.game) || msg.game === CHIPS_BOARD) return fail(client, 'Bad game');
      let m = boards.get(msg.game);
      if (!m) boards.set(msg.game, m = new Map());
      const key = client.name.toLowerCase();
      const old = m.get(key);
      const best = !old || msg.score > old.score;
      if (best) {
        m.set(key, { name: client.name, score: msg.score, at: Date.now() });
        saveBoardsSoon();
      }
      const board = leaderboardFor(msg.game, client.name);
      send(client, { ...board, newBest: best && msg.score > 0, previous: old ? old.score : null });
      if (best && msg.score > 0 && board.you && board.you.rank <= 10) {
        const note = { t: 'high_score', game: msg.game, name: client.name, score: msg.score, rank: board.you.rank };
        for (const c of players.values()) if (c !== client) send(c, note);
      }
      break;
    }

    case 'win': {
      // the winner of a relay match reports it; counted once per player per match (and per round for
      // games with rounds, like Blackjack). Friends-only relay, so reports are trusted.
      const session = sessions.get(msg.id) || recentSessions.get(msg.id);
      if (!session) return fail(client, 'That match is too old to count');
      if (session.ai) return; // games against the computer never count
      if (!session.names.some(n => n.toLowerCase() === client.name.toLowerCase())) return fail(client, "You weren't in that match");
      if (msg.mode !== undefined && (typeof msg.mode !== 'string' || !/^[a-z0-9]{1,12}$/.test(msg.mode))) return fail(client, 'Bad mode');
      const round = msg.round === undefined ? 0 : msg.round;
      if (!Number.isInteger(round) || round < 0 || round > 10_000) return fail(client, 'Bad round');
      const key = client.name.toLowerCase() + ':' + round;
      if (session.counted.has(key) || session.counted.size >= 2000) return;
      session.counted.add(key);
      const board = 'wins_' + session.game + (msg.mode ? '_' + msg.mode : '');
      if (!GAME_RE.test(board)) return fail(client, 'Bad game');
      addToBoard(board, client.name, 1);
      break;
    }

    case 'result': {
      // the winner of a relay match asks for a "Name has beaten Name in Game" line in the shared chat.
      // The relay writes the line itself from what it knows about the match, once per match round.
      const session = sessions.get(msg.id) || recentSessions.get(msg.id);
      if (!session || session.ai) return;
      const me = session.names.find(n => n.toLowerCase() === client.name.toLowerCase());
      if (!me) return;
      const round = msg.round === undefined ? 0 : msg.round;
      if (!Number.isInteger(round) || round < 0 || round > 10_000) return;
      if (session.announced.has(round) || session.announced.size >= 500) return;
      // teammates who won with me (2v2 Battleship): only players from this match
      const team = [me];
      if (Array.isArray(msg.team)) {
        for (const t of msg.team.slice(0, 3)) {
          const n = typeof t === 'string' && session.names.find(x => x.toLowerCase() === t.toLowerCase());
          if (n && !team.includes(n)) team.push(n);
        }
      }
      const others = session.names.filter(n => !team.includes(n));
      if (!others.length) return;
      const score = typeof msg.score === 'string' && /^\d{1,2}-\d{1,2}$/.test(msg.score) ? msg.score : null;
      const points = Number.isInteger(msg.points) && msg.points >= 0 && msg.points <= 100000 ? msg.points : null;
      const text = resultLine(session.game, team, others, score, points);
      if (!text) return;
      const w = session.wager;
      if (w && w.state === 'live') {
        // wagered round: the line goes out when the pot is paid, with the chips in it
        if (!w.pending) w.pending = { from: me, text, score, points };
        session.announced.add(round);
        return;
      }
      if (w && w.state === 'settled' && w.announcedWin && Date.now() - w.settledAt < 15000) {
        // the pot was just paid and its line already went out (the reports beat this request here)
        session.announced.add(round);
        return;
      }
      session.announced.add(round);
      const out = { t: 'chat', id: newId(), from: me, at: Date.now(), text, kind: 'win' };
      chatLog.push(out);
      if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
      saveChatSoon();
      for (const c of players.values()) send(c, out);
      break;
    }

    case 'stat_add': {
      // running totals such as seconds played in James Mode. A client can't add more time than has
      // passed since its last report (plus a little slack).
      if (!STAT_BOARDS.has(msg.board)) return fail(client, 'Bad stat');
      if (!Number.isInteger(msg.amount) || msg.amount <= 0) return fail(client, 'Bad amount');
      const now = Date.now();
      const last = client.statClock.get(msg.board) ?? client.connectedAt;
      const amount = Math.min(msg.amount, Math.floor((now - last) / 1000) + 5);
      client.statClock.set(msg.board, now);
      if (amount > 0) addToBoard(msg.board, client.name, amount);
      break;
    }

    case 'chips_send': {
      // a gift to a friend who's online. The sender keeps at least the refill amount, so a broke player's
      // free top-ups can't be passed on (and farmed with a second account).
      const target = findPlayer(msg.to);
      if (!target) return fail(client, `${msg.to} isn't online with the mod`);
      if (target === client) return fail(client, "You can't send chips to yourself");
      if (!Number.isInteger(msg.amount) || msg.amount < 1) return fail(client, 'Pick how many chips to send');
      const from = wallet(client.name);
      const most = Math.max(0, from.score - CHIPS_REFILL);
      if (msg.amount > most) return fail(client, most > 0 ? `You can send up to ${most} (you keep ${CHIPS_REFILL})` : `You need over ${CHIPS_REFILL} chips to send any`);
      const to = wallet(target.name);
      withLedger('gift', target.name, () => { from.score -= msg.amount; });
      to.score = Math.min(2_000_000_000, to.score + msg.amount);
      from.at = to.at = Date.now();
      saveBoardsSoon();
      send(client, chipsMsg(from, false));
      send(target, chipsMsg(to, false));
      send(client, { t: 'chips_sent', to: target.name, amount: msg.amount });
      send(target, { t: 'chips_gift', from: client.name, amount: msg.amount });
      log(`${client.name} sent ${msg.amount} chips to ${target.name}`);
      break;
    }

    case 'prank_buy': {
      // anyone can pay chips to prank another player who's online. The chips are spent (nobody gets them),
      // and each player can only be hit by a bought prank once every PRANK_SHOP_COOLDOWN_MS.
      const item = Object.hasOwn(PRANK_SHOP, String(msg.effect)) ? PRANK_SHOP[msg.effect] : null;
      if (!item) return fail(client, 'Pick a prank');
      const target = findPlayer(msg.to);
      if (!target) return fail(client, `${msg.to} isn't online with the mod`);
      if (target === client) return fail(client, "You can't prank yourself");
      const now = Date.now();
      const wait = (target.prankedAt || 0) + PRANK_SHOP_COOLDOWN_MS - now;
      if (wait > 0) return fail(client, `${target.name} was just pranked. Try again in ${Math.ceil(wait / 1000)}s`);
      const e = wallet(client.name);
      if (e.score < item.price) return fail(client, `That prank costs ${item.price} chips`);
      e.score -= item.price;
      e.at = now;
      target.prankedAt = now;
      saveBoardsSoon();
      send(client, chipsMsg(e, false));
      send(target, { t: 'prank', effect: msg.effect, seconds: item.seconds || 5, from: client.name });
      send(client, { t: 'prank_bought', to: target.name, effect: msg.effect, price: item.price });
      log(`${client.name} paid ${item.price} to prank ${target.name} (${msg.effect})`);
      break;
    }

    case 'chip_history': {
      // your own chip history; someone else's needs an admin, or a mod allowed to manage chips
      const who = typeof msg.name === 'string' && NAME_RE.test(msg.name) ? msg.name : client.name;
      const own = who.toLowerCase() === client.name.toLowerCase();
      if (!own && client.role !== 'admin' && !(client.perms && client.perms.has('chips'))) return fail(client, "You can only see your own chip history");
      const out = chipHistoryMsg(who);
      if (own && !client.role) {
        // a player's own view: no warning flags, and chips from staff don't say who sent them
        out.flags = [];
        out.lines = out.lines.map(l => (l.g === 'staff' ? { ...l, g: 'bonus', who: undefined } : l));
        out.totals = { ...out.totals };
        if (out.totals.staff) { out.totals.bonus = out.totals.staff; delete out.totals.staff; }
      }
      send(client, out);
      break;
    }

    case 'chips': {
      // my wallet; a broke wallet is topped back up here (the player isn't mid-hand when asking)
      const e = wallet(client.name);
      send(client, chipsMsg(e, refillIfBroke(e)));
      break;
    }

    case 'holdem_act': {
      const session = sessions.get(msg.id);
      if (!session || !session.holdem || !session.players.includes(client)) return fail(client, 'That table has closed');
      holdemAct(session, client, msg);
      break;
    }

    case 'roulette_join':
      roulette.seats.add(client);
      if (roulette.phase === 'idle') rouletteRound();
      else broadcastRoulette();
      break;

    case 'roulette_leave':
      rouletteLeave(client);
      break;

    case 'roulette_bet': {
      if (!roulette.seats.has(client)) return fail(client, 'Open the roulette table first');
      if (roulette.phase !== 'betting' || msg.round !== roulette.round) return fail(client, 'Bets are closed for this spin');
      if (typeof msg.kind !== 'string' || !rouletteBetValid(msg.kind, msg.value)) return fail(client, 'Bad bet');
      const e = wallet(client.name);
      if (!Number.isInteger(msg.amount) || msg.amount < CHIPS_MIN_BET || msg.amount > PLINKO_MAX_BET) return fail(client, `The minimum bet is ${CHIPS_MIN_BET}`);
      if (msg.amount > e.score) return fail(client, "You don't have that many chips");
      const mine = roulette.bets.filter(b => b.name.toLowerCase() === client.name.toLowerCase());
      if (mine.length >= ROULETTE_MAX_BETS) return fail(client, 'That is a lot of bets: clear some first');
      e.score -= msg.amount;
      e.at = Date.now();
      saveBoardsSoon();
      const value = msg.kind === 'number' || msg.kind === 'dozen' || msg.kind === 'column' ? msg.value : null;
      // the same spot again adds to that bet
      const same = mine.find(b => b.kind === msg.kind && b.value === value);
      if (same) same.amount += msg.amount;
      else roulette.bets.push({ name: client.name, kind: msg.kind, value, amount: msg.amount });
      send(client, chipsMsg(e, false));
      broadcastRoulette();
      break;
    }

    case 'roulette_clear': {
      // take back my bets while the window is open
      if (roulette.phase !== 'betting') return;
      const key = client.name.toLowerCase();
      const back = roulette.bets.filter(b => b.name.toLowerCase() === key).reduce((a, b) => a + b.amount, 0);
      if (!back) return;
      roulette.bets = roulette.bets.filter(b => b.name.toLowerCase() !== key);
      const e = wallet(client.name);
      e.score += back;
      e.at = Date.now();
      saveBoardsSoon();
      send(client, chipsMsg(e, false));
      broadcastRoulette();
      break;
    }

    case 'slots_spin': {
      const e = wallet(client.name);
      if (!Number.isInteger(msg.bet) || msg.bet < CHIPS_MIN_BET || msg.bet > PLINKO_MAX_BET) return fail(client, `The minimum bet is ${CHIPS_MIN_BET}`);
      if (msg.bet > e.score) return fail(client, "You don't have that many chips");
      jackpot += msg.bet * JACKPOT_SHARE;
      const spin = slotsSpin(msg.bet);
      let won = 0;
      if (spin.jackpotLine) {
        won = Math.floor(jackpot);
        jackpot = JACKPOT_SEED;
        const out = { t: 'chat', id: newId(), from: client.name, at: Date.now(), text: `${client.name} hit the Slots jackpot: ${won} chips!`, kind: 'win' };
        chatLog.push(out);
        if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
        saveChatSoon();
        for (const c of players.values()) send(c, out);
        log(`${client.name} won the slots jackpot (${won})`);
      }
      saveCasinoSoon();
      const payout = taxed(msg.bet, spin.payout + won);
      e.score -= msg.bet; // two steps so the chip history shows the bet and the win
      e.score = Math.min(2_000_000_000, e.score + payout);
      e.at = Date.now();
      saveBoardsSoon();
      send(client, { t: 'slots', bet: msg.bet, stops: spin.stops, grid: spin.grid, lines: spin.lines, payout, jackpotWon: won, jackpot: Math.floor(jackpot) });
      send(client, chipsMsg(e, refillIfBroke(e)));
      break;
    }

    case 'slots_info':
      send(client, { t: 'slots_info', jackpot: Math.floor(jackpot) });
      break;

    case 'shop_info':
      send(client, shopMsg(client.name));
      break;

    case 'shop_buy': {
      const item = typeof msg.id === 'string' && SHOP_BY_ID.get(msg.id);
      if (!item) return fail(client, 'That item is not in the shop');
      const d = shopOf(client.name);
      if (d.owned.includes(item.id)) return fail(client, 'You already have that');
      const e = wallet(client.name);
      if (e.score < item.price) return fail(client, "You don't have that many chips");
      credit(e, -item.price);
      d.owned.push(item.id);
      d[item.kind] = item.id; // put it on straight away
      saveCasinoSoon();
      send(client, shopMsg(client.name));
      send(client, chipsMsg(e, refillIfBroke(e)));
      log(`${client.name} bought ${item.id} for ${item.price}`);
      break;
    }

    case 'shop_equip': {
      if (!SHOP_KINDS.has(msg.kind)) return fail(client, 'Bad item');
      const d = shopOf(client.name);
      if (msg.id === null || msg.id === undefined || msg.id === '') {
        delete d[msg.kind];
      } else {
        const item = typeof msg.id === 'string' && SHOP_BY_ID.get(msg.id);
        if (!item || item.kind !== msg.kind || !d.owned.includes(item.id)) return fail(client, "You don't own that");
        d[msg.kind] = item.id;
      }
      saveCasinoSoon();
      send(client, shopMsg(client.name));
      break;
    }

    case 'lottery_info':
      send(client, lotteryInfo());
      break;

    case 'lottery_buy':
      // tickets are gone: the pot is won on the Prize Wheel now
      return fail(client, 'The lottery pot is on the Prize Wheel now: update the mod');

    case 'hilo_start': {
      const key = client.name.toLowerCase();
      const old = hiloGames.get(key);
      if (old && Date.now() - old.at < HILO_STALE_MS) return send(client, hiloMsg(old)); // finish that one first
      hiloGames.delete(key);
      const e = wallet(client.name);
      if (!Number.isInteger(msg.bet) || msg.bet < CHIPS_MIN_BET || msg.bet > HILO_MAX_BET) return fail(client, `The minimum bet is ${CHIPS_MIN_BET}`);
      if (msg.bet > e.score) return fail(client, "You don't have that many chips");
      credit(e, -msg.bet);
      const g = { id: newId(), bet: msg.bet, cards: [crypto.randomInt(52)], mult: 1, wins: 0, state: 'playing', at: Date.now() };
      hiloGames.set(key, g);
      send(client, hiloMsg(g));
      send(client, chipsMsg(e, false));
      break;
    }

    case 'hilo_guess': {
      const g = hiloGames.get(client.name.toLowerCase());
      if (!g || g.id !== msg.id) return fail(client, 'That Hi-Lo game is over');
      if (msg.guess !== 'hi' && msg.guess !== 'lo' && msg.guess !== 'skip') return;
      g.at = Date.now();
      const cur = g.cards[g.cards.length - 1];
      const next = crypto.randomInt(52);
      g.cards.push(next);
      if (g.cards.length > 60) g.cards = g.cards.slice(-60);
      if (msg.guess === 'skip') return send(client, hiloMsg(g));
      const p = hiloChance(cur, msg.guess);
      if (p >= 1) {
        g.cards.pop();
        return fail(client, 'That guess always wins: pick the other one or skip');
      }
      const right = msg.guess === 'hi' ? next % 13 >= cur % 13 : next % 13 <= cur % 13;
      if (!right) {
        g.state = 'lost';
        hiloGames.delete(client.name.toLowerCase());
        const e = wallet(client.name);
        send(client, hiloMsg(g));
        send(client, chipsMsg(e, refillIfBroke(e)));
        return;
      }
      g.fair = (g.fair || 1) / p;
      g.mult = g.fair * HILO_EDGE;
      g.wins++;
      if (g.mult >= HILO_MAX_MULT) {
        g.mult = HILO_MAX_MULT;
        return hiloCashOut(client, g);
      }
      send(client, hiloMsg(g));
      break;
    }

    case 'hilo_cash': {
      const g = hiloGames.get(client.name.toLowerCase());
      if (!g || g.id !== msg.id) return fail(client, 'That Hi-Lo game is over');
      if (!g.wins) return fail(client, 'Make a guess first');
      hiloCashOut(client, g);
      break;
    }

    case 'hilo_resume': {
      const g = hiloGames.get(client.name.toLowerCase());
      if (g && Date.now() - g.at < HILO_STALE_MS) send(client, hiloMsg(g));
      break;
    }

    case 'wheel_info':
      send(client, wheelInfo(client.name));
      break;

    case 'wheel_spin': {
      const free = msg.free === true;
      const e = wallet(client.name);
      if (free) {
        const wait = wheelWait(client.name);
        if (wait > 0) return send(client, wheelInfo(client.name));
        wheelFree[client.name.toLowerCase()] = Date.now();
        saveCasinoSoon();
      } else if (e.score < WHEEL_COST) {
        return fail(client, "You don't have that many chips");
      }
      // the pot wedge only comes up 1 spin in LOTTERY_GRAND_ODDS; otherwise one of the other wedges
      const grand = WHEEL_POT_INDEX >= 0 && crypto.randomInt(LOTTERY_GRAND_ODDS) === 0;
      const wedge = grand ? WHEEL_POT_INDEX : WHEEL_PLAIN[crypto.randomInt(WHEEL_PLAIN.length)];
      let prize = WHEEL[wedge];
      if (grand) {
        prize = Math.floor(lotteryPot);
        lotteryPot = LOTTERY_SEED;
        saveCasinoSoon();
      }
      credit(e, prize - (free ? 0 : WHEEL_COST));
      const seq = Number.isInteger(msg.seq) ? msg.seq : 0;
      send(client, { ...wheelInfo(client.name), t: 'wheel', seq, wedge, prize, free, grand });
      send(client, chipsMsg(e, refillIfBroke(e)));
      if (grand) announceWin(client, `${client.name} won the LOTTERY on the Prize Wheel: ${prize} chips!`);
      else if (prize === Math.max(...WHEEL)) announceWin(client, `${client.name} hit ${prize} chips on the Prize Wheel!`);
      break;
    }

    case 'trio_deal': {
      const key = client.name.toLowerCase();
      const old = trioGames.get(key);
      if (old && Date.now() - old.at < TRIO_STALE_MS) return send(client, trioMsg(old));
      trioGames.delete(key);
      const e = wallet(client.name);
      const pair = msg.pair === undefined ? 0 : msg.pair;
      if (!Number.isInteger(msg.ante) || msg.ante < CHIPS_MIN_BET || msg.ante > TRIO_MAX_BET) return fail(client, `The minimum ante is ${CHIPS_MIN_BET}`);
      if (!Number.isInteger(pair) || (pair !== 0 && pair < CHIPS_MIN_BET) || pair > TRIO_MAX_BET) return fail(client, `The minimum Pair Plus bet is ${CHIPS_MIN_BET}`);
      if (msg.ante * 2 + pair > e.score) return fail(client, 'You need chips for the Ante twice (to Play) plus Pair Plus');
      credit(e, -(msg.ante + pair));
      const deck = shuffle([...Array(52).keys()]);
      const g = { id: newId(), ante: msg.ante, pair, player: deck.slice(0, 3), dealer: deck.slice(3, 6), state: 'deciding', at: Date.now() };
      trioGames.set(key, g);
      send(client, trioMsg(g));
      send(client, chipsMsg(e, false));
      break;
    }

    case 'trio_act': {
      const key = client.name.toLowerCase();
      const g = trioGames.get(key);
      if (!g || g.id !== msg.id || g.state !== 'deciding') return fail(client, 'That hand is over');
      const e = wallet(client.name);
      const play = msg.play === true;
      if (play && e.score < g.ante) return fail(client, "You don't have the chips to Play");
      trioGames.delete(key);
      const me = trioRank(g.player), dealer = trioRank(g.dealer);
      const qualifies = dealer[0] > 0 || dealer[1][0] >= 10; // Queen high or better
      let ante = 0, playWin = 0, bonus = 0, pairWin = 0, outcome;
      if (!play) {
        outcome = 'fold';
      } else {
        credit(e, -g.ante);
        bonus = g.ante * TRIO_ANTE_BONUS[me[0]];
        const cmp = trioCompare(me, dealer);
        if (!qualifies) {
          outcome = 'noqualify';
          ante = g.ante * 2; // ante wins 1:1, play comes back
          playWin = g.ante;
        } else if (cmp > 0) {
          outcome = 'win';
          ante = g.ante * 2;
          playWin = g.ante * 2;
        } else if (cmp === 0) {
          outcome = 'push';
          ante = g.ante;
          playWin = g.ante;
        } else {
          outcome = 'lose';
        }
        if (g.pair > 0 && me[0] > 0) pairWin = g.pair * (TRIO_PAIR_PLUS[me[0]] + 1);
      }
      const payout = taxed(g.ante + g.pair + (play ? g.ante : 0), ante + playWin + bonus + pairWin);
      credit(e, payout);
      g.state = 'done';
      g.result = { played: play, outcome, qualifies, payout, bonus, pairWin, staked: g.ante + g.pair + (play ? g.ante : 0) };
      send(client, trioMsg(g));
      send(client, chipsMsg(e, refillIfBroke(e)));
      if (play && me[0] >= 5 && payout >= 1000) announceWin(client, `${client.name} won ${payout} chips with a straight flush in Trio Poker!`);
      break;
    }

    case 'trio_resume': {
      const g = trioGames.get(client.name.toLowerCase());
      if (g && Date.now() - g.at < TRIO_STALE_MS) send(client, trioMsg(g));
      break;
    }

    case 'scratch_buy': {
      // one ticket: paid for, printed and paid out at once; the client reveals it as it's scratched
      if (!SCRATCH_PRICES.includes(msg.price)) return fail(client, 'Pick a ticket');
      const e = wallet(client.name);
      if (msg.price > e.score) return fail(client, "You don't have that many chips");
      const ticket = scratchTicket();
      const payout = taxed(msg.price, msg.price * ticket.mult);
      e.score -= msg.price; // two steps so the chip history shows the bet and the win
      e.score = Math.min(2_000_000_000, e.score + payout);
      e.at = Date.now();
      saveBoardsSoon();
      const seq = Number.isInteger(msg.seq) ? msg.seq : 0;
      send(client, { t: 'scratch', seq, price: msg.price, grid: ticket.grid, win: ticket.win, cells: ticket.cells, mult: ticket.mult, payout });
      send(client, chipsMsg(e, refillIfBroke(e)));
      if (ticket.mult >= SCRATCH_ANNOUNCE) {
        const out = { t: 'chat', id: newId(), from: client.name, at: Date.now(), text: `${client.name} won ${payout} chips on a Scratch-off!`, kind: 'win' };
        chatLog.push(out);
        if (chatLog.length > CHAT_HISTORY) chatLog = chatLog.slice(-CHAT_HISTORY);
        saveChatSoon();
        for (const c of players.values()) send(c, out);
        log(`${client.name} won ${payout} on a scratch-off`);
      }
      break;
    }

    case 'coinflip_flip': {
      // a solo flip against the house: the relay tosses the coin and pays a correct call
      if (msg.side !== 'heads' && msg.side !== 'tails') return fail(client, 'Pick heads or tails');
      const e = wallet(client.name);
      if (!Number.isInteger(msg.bet) || msg.bet < CHIPS_MIN_BET || msg.bet > COINFLIP_MAX_BET) return fail(client, `The minimum bet is ${CHIPS_MIN_BET}`);
      if (msg.bet > e.score) return fail(client, "You don't have that many chips");
      const result = crypto.randomInt(2) ? 'heads' : 'tails';
      const payout = taxed(msg.bet, result === msg.side ? Math.floor(msg.bet * COINFLIP_PAYOUT / 100) : 0);
      e.score -= msg.bet; // two steps so the chip history shows the bet and the win
      e.score = Math.min(2_000_000_000, e.score + payout);
      e.at = Date.now();
      saveBoardsSoon();
      const seq = Number.isInteger(msg.seq) ? msg.seq : 0;
      send(client, { t: 'coinflip', seq, bet: msg.bet, side: msg.side, result, payout });
      send(client, chipsMsg(e, refillIfBroke(e)));
      break;
    }

    case 'plinko_drop': {
      // one ball: the relay picks every bounce, pays out and sends the path so the client can animate it
      const table = PLINKO_TABLES[msg.risk];
      if (!table) return fail(client, 'Pick Low, Medium or High');
      const e = wallet(client.name);
      if (!Number.isInteger(msg.bet) || msg.bet < CHIPS_MIN_BET || msg.bet > PLINKO_MAX_BET) return fail(client, `The minimum bet is ${CHIPS_MIN_BET}`);
      if (msg.bet > e.score) return fail(client, "You don't have that many chips");
      const path = [];
      for (let i = 0; i < PLINKO_ROWS; i++) path.push(crypto.randomInt(2));
      const slot = path.reduce((a, b) => a + b, 0);
      const payout = taxed(msg.bet, Math.floor(msg.bet * table[slot] / 10));
      e.score -= msg.bet; // two steps so the chip history shows the bet and the win
      e.score = Math.min(2_000_000_000, e.score + payout);
      e.at = Date.now();
      saveBoardsSoon();
      const seq = Number.isInteger(msg.seq) ? msg.seq : 0;
      send(client, { t: 'plinko', seq, bet: msg.bet, risk: msg.risk, path, slot, mult: table[slot] / 10, payout });
      send(client, chipsMsg(e, refillIfBroke(e)));
      break;
    }

    case 'mines_start': {
      const key = client.name.toLowerCase();
      const old = minesGames.get(key);
      if (old && Date.now() - old.at < MINES_STALE_MS) return send(client, minesMsg(old)); // finish that one first
      minesGames.delete(key);
      if (!Number.isInteger(msg.count) || msg.count < 1 || msg.count > MINES_TILES - 1) return fail(client, 'Pick 1 to 24 mines');
      const e = wallet(client.name);
      if (!Number.isInteger(msg.bet) || msg.bet < CHIPS_MIN_BET) return fail(client, `The minimum bet is ${CHIPS_MIN_BET}`);
      if (msg.bet > e.score) return fail(client, "You don't have that many chips");
      e.score -= msg.bet;
      e.at = Date.now();
      saveBoardsSoon();
      const tiles = shuffle([...Array(MINES_TILES).keys()]);
      const g = { id: newId(), bet: msg.bet, count: msg.count, mines: new Set(tiles.slice(0, msg.count)), picked: [], state: 'playing', at: Date.now() };
      minesGames.set(key, g);
      send(client, minesMsg(g));
      send(client, chipsMsg(e, false));
      break;
    }

    case 'mines_pick': {
      const g = minesGames.get(client.name.toLowerCase());
      if (!g || g.id !== msg.id) return fail(client, 'That Mines game is over');
      if (!Number.isInteger(msg.tile) || msg.tile < 0 || msg.tile >= MINES_TILES || g.picked.includes(msg.tile)) return;
      g.at = Date.now();
      if (g.mines.has(msg.tile)) {
        g.state = 'lost';
        g.hit = msg.tile;
        minesGames.delete(client.name.toLowerCase());
        const e = wallet(client.name);
        send(client, minesMsg(g));
        send(client, chipsMsg(e, refillIfBroke(e)));
        return;
      }
      g.picked.push(msg.tile);
      if (g.picked.length === MINES_TILES - g.count) return minesCashOut(client, g); // every safe tile found
      send(client, minesMsg(g));
      break;
    }

    case 'mines_cash': {
      const g = minesGames.get(client.name.toLowerCase());
      if (!g || g.id !== msg.id) return fail(client, 'That Mines game is over');
      if (!g.picked.length) return fail(client, 'Uncover a tile first');
      minesCashOut(client, g);
      break;
    }

    case 'mines_resume': {
      // after a reconnect: the game in progress, if any
      const g = minesGames.get(client.name.toLowerCase());
      if (g && Date.now() - g.at < MINES_STALE_MS) send(client, minesMsg(g));
      break;
    }

    case 'chips_add': {
      // chips won or lost at a table. settled: nothing of mine is left on the table, so a broke wallet
      // can be topped up. Friends-only relay, so the amounts are trusted, but a wallet never goes below 0.
      if (!Number.isInteger(msg.delta) || Math.abs(msg.delta) > CHIPS_MAX_DELTA) return fail(client, 'Bad chips');
      if (typeof msg.game !== 'string' || !CHIP_GAMES.has(msg.game)) return fail(client, 'Bad game');
      const e = wallet(client.name);
      // the table already took the lottery tax off a win (the same rule as taxed()); it goes in the pot
      if (Number.isInteger(msg.tax) && msg.tax > 0 && msg.delta > 0 && msg.tax <= Math.ceil(msg.delta * TAX_RATE) + 1) {
        lotteryPot = Math.min(2_000_000_000, lotteryPot + msg.tax);
        saveCasinoSoon();
      }
      e.score = Math.max(0, Math.min(2_000_000_000, e.score + msg.delta));
      e.at = Date.now();
      saveBoardsSoon();
      send(client, chipsMsg(e, msg.settled === true && refillIfBroke(e), { delta: msg.delta }));
      break;
    }

    case 'leaderboard': {
      if (typeof msg.game !== 'string' || !GAME_RE.test(msg.game)) return fail(client, 'Bad game');
      send(client, leaderboardFor(msg.game, client.name));
      break;
    }

    case 'list_games':
      send(client, { t: 'games', games: gamesList() });
      break;

    case 'spectate': {
      const session = sessions.get(msg.id);
      if (!session) return fail(client, 'That match has ended');
      if (session.players.includes(client)) return fail(client, "You're playing in that match");
      if (session.logFull) return fail(client, 'That match is too long to join as a spectator');
      if (session.spectators.has(client)) return;
      if (session.spectators.size >= MAX_SPECTATORS) return fail(client, 'Too many spectators');
      session.spectators.add(client);
      client.watching.add(session.id);
      send(client, {
        t: 'spectate_start', id: session.id, game: session.game, group: session.group,
        players: session.names, active: session.players.map(p => p.name), first: session.first,
        replayCount: session.log.length, ...(session.chips ? { chips: session.chips } : {}),
      });
      for (const m of session.log) send(client, { ...m, replay: true });
      send(client, { t: 'spectate_live', id: session.id });
      if (session.holdem) send(client, holdemPublic(session, null));
      sendSpectators(session);
      log(`${client.name} is watching ${session.id} (${session.game})`);
      break;
    }

    case 'unspectate':
      stopSpectating(client, msg.id);
      break;

    case 'profile': {
      if (typeof msg.name !== 'string' || !NAME_RE.test(msg.name)) return fail(client, 'Bad name');
      send(client, profileOf(msg.name));
      break;
    }

    case 'outcome': {
      // who won this round of a wagered match, as this player's game saw it
      const session = sessions.get(msg.id) || recentSessions.get(msg.id);
      if (!session || !session.wager) return;
      onOutcome(session, client, msg.winners);
      break;
    }

    case 'wager_round': {
      // this player started a rematch: once everyone at the table has, the next round is wagered too
      const session = sessions.get(msg.id);
      if (!session || !session.wager || !session.players.includes(client)) return;
      const w = session.wager;
      if (w.state !== 'settled') return;
      w.ready.add(client.name);
      if (!session.players.every(p => w.ready.has(p.name))) return;
      const short = cantCover(w.amount, session.players);
      if (short) {
        w.state = 'off';
        w.stakes = new Map();
        wagerBroadcast(session, { reason: 'chips', by: short.name });
        return;
      }
      wagerEscrow(session);
      break;
    }

    case 'leave': {
      const session = sessions.get(msg.id);
      if (session && session.players.includes(client)) leaveSession(session, client, 'left');
      break;
    }

    default:
      // Ignore unknown types so newer mods can talk to older relays.
      break;
  }
}

// ---------- shared music ----------
// One radio station for everyone online. Players request a song by link (YouTube, SoundCloud and most
// sites yt-dlp knows) or by name (searched on YouTube, then SoundCloud). Spotify links are read for the
// title and artist, then the same song is found on YouTube or SoundCloud (Spotify's own audio is locked).
// The relay downloads each song once with yt-dlp, turns it into Ogg Vorbis with ffmpeg, and serves the
// file over plain HTTP on this same port (GET /music/<id>.ogg). Everyone gets the same start time, so the
// mods play in step. yt-dlp and ffmpeg are downloaded into ./bin on first start if they aren't found.
// Messages: music_state, music_request {q}, music_skip, music_remove {id}, music_listen {on} -> 'music'.

const { spawn } = require('child_process');
const https = require('https');
const zlib = require('zlib');

const MUSIC_ON = (process.env.MUSIC ?? (fileConfig.music === false ? 'off' : 'on')) !== 'off';
const MUSIC_DIR = process.env.MUSIC_DIR || fileConfig.musicDir || path.join(__dirname, 'music-cache');
const BIN_DIR = path.join(__dirname, 'bin');
const MUSIC_MAX_SECONDS = parseInt(process.env.MUSIC_MAX_SECONDS || fileConfig.musicMaxSeconds || '600', 10);
const MUSIC_PER_PLAYER = parseInt(process.env.MUSIC_PER_PLAYER || fileConfig.musicPerPlayer || '10', 10);
const MUSIC_QUEUE_MAX = parseInt(process.env.MUSIC_QUEUE_MAX || fileConfig.musicQueueMax || '60', 10);
const MUSIC_COOLDOWN_MS = parseInt(process.env.MUSIC_COOLDOWN_MS || '8000', 10);
const MUSIC_LEAD_MS = 2500;           // a new song starts this long after it's announced, so mods can buffer
const MUSIC_PREFETCH = 2;             // songs downloaded ahead of time
const MUSIC_SKIP_SHARE = 0.5;         // half the listeners voting skips a song
const MUSIC_HTTP_MAX = 64;            // audio downloads at once
const MUSIC_RESOLVE_MS = 45_000;
const MUSIC_DOWNLOAD_MS = 5 * 60_000;
const YTDLP_URL = 'https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_linux';
const FFMPEG_URL = 'https://github.com/eugeneware/ffmpeg-static/releases/latest/download/ffmpeg-linux-x64.gz';

const music = {
  ready: false,
  status: MUSIC_ON ? 'Setting up the music player' : 'Music is switched off on this relay',
  ytdlp: null,
  ffmpeg: null,
  now: null,        // the song playing: track + startedAt
  queue: [],        // tracks waiting: {id, q, title, artist, dur, by, src, state, file, err}
  votes: new Set(), // lower-case names voting to skip the song playing
  timer: null,
  http: 0,
};

function trackView(t) {
  return { id: t.id, title: t.title, artist: t.artist, dur: t.dur, by: t.by, src: t.src, state: t.state };
}

function musicListeners() {
  let n = 0;
  for (const c of players.values()) if (c.musicOn !== false) n++;
  return n;
}

function musicSkipNeed() {
  return Math.max(1, Math.ceil(musicListeners() * MUSIC_SKIP_SHARE));
}

function musicView() {
  const out = {
    t: 'music', ok: music.ready, status: music.status, queue: music.queue.map(trackView),
    votes: music.votes.size, need: musicSkipNeed(), limit: MUSIC_PER_PLAYER, maxSeconds: MUSIC_MAX_SECONDS,
    listeners: musicListeners(),
  };
  if (music.now) out.now = Object.assign(trackView(music.now), { pos: Date.now() - music.now.startedAt });
  return out;
}

function musicBroadcast() {
  const v = musicView();
  for (const c of players.values()) send(c, v);
}

function musicNotice(name, text) {
  const c = findPlayer(name);
  if (c) send(c, { t: 'error', msg: text });
}

// ----- tools -----

function runTool(cmd, args, timeoutMs, input) {
  return new Promise((resolve, reject) => {
    let out = '', err = '';
    let p;
    try {
      p = spawn(cmd, args, { stdio: ['pipe', 'pipe', 'pipe'] });
    } catch (e) {
      return reject(e);
    }
    const timer = setTimeout(() => p.kill('SIGKILL'), timeoutMs);
    p.stdout.on('data', d => { if (out.length < 8 * 1024 * 1024) out += d; });
    p.stderr.on('data', d => { if (err.length < 64 * 1024) err += d; });
    p.on('error', e => { clearTimeout(timer); reject(e); });
    p.on('close', code => {
      clearTimeout(timer);
      if (code === 0) resolve(out);
      else reject(new Error(lastLine(err) || `${path.basename(cmd)} exited with ${code}`));
    });
    if (input) p.stdin.end(input); else p.stdin.end();
  });
}

function lastLine(text) {
  const lines = String(text).split('\n').map(s => s.trim()).filter(Boolean);
  return lines.length ? lines[lines.length - 1].replace(/^ERROR:\s*/, '').slice(0, 200) : '';
}

async function toolWorks(cmd, args) {
  try { await runTool(cmd, args, 20_000); return true; } catch (_) { return false; }
}

function download(url, dest, gunzip, hops = 0) {
  return new Promise((resolve, reject) => {
    if (hops > 5) return reject(new Error('too many redirects'));
    https.get(url, { headers: { 'user-agent': 'minigames-relay' } }, res => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        res.resume();
        return resolve(download(new URL(res.headers.location, url).toString(), dest, gunzip, hops + 1));
      }
      if (res.statusCode !== 200) { res.resume(); return reject(new Error(`download answered ${res.statusCode}`)); }
      const tmp = dest + '.part';
      const file = fs.createWriteStream(tmp, { mode: 0o755 });
      const src = gunzip ? res.pipe(zlib.createGunzip()) : res;
      src.on('error', reject);
      src.pipe(file);
      file.on('error', reject);
      file.on('finish', () => {
        try { fs.renameSync(tmp, dest); fs.chmodSync(dest, 0o755); resolve(); } catch (e) { reject(e); }
      });
    }).on('error', reject);
  });
}

/** Finds a tool: the configured path, then ./bin, then the PATH; downloads it into ./bin if none works. */
async function findTool(name, configured, versionArgs, url, gunzip) {
  const local = path.join(BIN_DIR, name);
  for (const c of [configured, local, name].filter(Boolean)) {
    if (await toolWorks(c, versionArgs)) return c;
  }
  if (process.platform !== 'linux' || process.env.MUSIC_AUTO_INSTALL === 'off') return null;
  log(`music: downloading ${name}`);
  fs.mkdirSync(BIN_DIR, { recursive: true });
  await download(url, local, gunzip);
  return (await toolWorks(local, versionArgs)) ? local : null;
}

async function musicSetup() {
  if (!MUSIC_ON) return;
  try {
    fs.mkdirSync(MUSIC_DIR, { recursive: true });
    for (const f of fs.readdirSync(MUSIC_DIR)) fs.rmSync(path.join(MUSIC_DIR, f), { force: true });
    music.ytdlp = await findTool('yt-dlp', process.env.YTDLP_PATH || fileConfig.ytdlpPath, ['--version'], YTDLP_URL, false);
    if (!music.ytdlp) throw new Error("yt-dlp isn't installed and couldn't be downloaded");
    music.ffmpeg = await findTool('ffmpeg', process.env.FFMPEG_PATH || fileConfig.ffmpegPath, ['-version'], FFMPEG_URL, true);
    if (!music.ffmpeg) throw new Error("ffmpeg isn't installed and couldn't be downloaded");
    music.ready = true;
    music.status = 'ready';
    log(`music: ready (yt-dlp ${music.ytdlp}, ffmpeg ${music.ffmpeg})`);
    musicUpdateTool();
    setInterval(musicUpdateTool, 24 * 3600_000).unref();
  } catch (e) {
    music.status = `The music player couldn't start: ${e.message}`;
    log(`music: ${music.status}`);
  }
  musicBroadcast();
}

/** YouTube changes often, so the downloaded yt-dlp keeps itself up to date (once a day). */
function musicUpdateTool() {
  if (!music.ytdlp || path.dirname(music.ytdlp) !== BIN_DIR) return;
  runTool(music.ytdlp, ['-U'], 120_000).then(out => log(`music: ${lastLine(out)}`)).catch(e => log(`music: yt-dlp update failed: ${e.message}`));
}

const YTDLP_COOKIES = process.env.YTDLP_COOKIES || fileConfig.ytdlpCookies || path.join(__dirname, 'cookies.txt');

function ytdlpBase() {
  // YouTube needs a JavaScript runtime now; this relay's own Node.js does the job
  const args = ['--no-warnings', '--no-playlist', '--js-runtimes', `node:${process.execPath}`];
  // a cookies.txt (Netscape format) next to server.js helps when YouTube asks the server to sign in
  if (fs.existsSync(YTDLP_COOKIES)) args.push('--cookies', YTDLP_COOKIES);
  return args;
}

// ----- finding a song -----

const SPOTIFY_RE = /^(?:https?:\/\/open\.spotify\.com\/(?:intl-[a-z-]+\/)?track\/|spotify:track:)([A-Za-z0-9]{10,40})/i;

function htmlDecode(s) {
  return String(s).replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#x27;|&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>');
}

/** Title and artist of a Spotify track, read from its public page (no Spotify audio is used). */
async function spotifyInfo(id) {
  const page = `https://open.spotify.com/track/${id}`;
  let title = '', artist = '';
  try {
    const res = await fetch(page, { signal: AbortSignal.timeout(8000), headers: { 'user-agent': 'Mozilla/5.0 (compatible; minigames-relay)', 'accept-language': 'en' } });
    if (res.ok) {
      const html = (await res.text()).slice(0, 600_000);
      const meta = name => {
        const m = html.match(new RegExp(`<meta[^>]+(?:property|name)="${name}"[^>]+content="([^"]*)"`, 'i'));
        return m ? htmlDecode(m[1]).trim() : '';
      };
      title = meta('og:title');
      // "Artist · Album · Song · 2019"
      const desc = meta('og:description');
      if (desc.includes('·')) artist = desc.split('·')[0].trim();
      const tm = html.match(/<title>([^<]*)<\/title>/i);
      const tt = tm ? htmlDecode(tm[1]) : '';
      // "Song - song and lyrics by Artist | Spotify"
      const by = tt.match(/^(.*?) - song(?: and lyrics)? by (.*?) \| Spotify/i);
      if (by) { title = title || by[1].trim(); artist = artist || by[2].trim(); }
    }
  } catch (_) { /* fall back to oEmbed */ }
  if (!title) {
    const res = await fetch(`https://open.spotify.com/oembed?url=${encodeURIComponent(page)}`, { signal: AbortSignal.timeout(8000) });
    if (res.ok) {
      const body = await res.json();
      title = String(body.title || '').trim();
    }
  }
  if (!title) throw new Error("Couldn't read that Spotify link");
  return { title, artist };
}

function isUrl(q) {
  try {
    const u = new URL(q);
    return u.protocol === 'https:' || u.protocol === 'http:';
  } catch (_) {
    return false;
  }
}

async function ytdlpInfo(target) {
  const out = await runTool(music.ytdlp, [...ytdlpBase(), '-J', '--playlist-items', '1', '--', target], MUSIC_RESOLVE_MS);
  let info = JSON.parse(out);
  if (info && info._type === 'playlist') info = Array.isArray(info.entries) ? info.entries.find(Boolean) : null;
  if (!info) throw new Error('Nothing found');
  return info;
}

/** Turns a request into a playable song: {title, artist, dur, src}. */
async function musicResolve(q) {
  let search = null, hintTitle = '', hintArtist = '';
  const sp = q.match(SPOTIFY_RE);
  if (sp) {
    const s = await spotifyInfo(sp[1]);
    hintTitle = s.title;
    hintArtist = s.artist;
    search = s.artist ? `${s.artist} - ${s.title}` : s.title;
  } else if (!isUrl(q)) {
    search = q;
  }
  let info = null, lastErr = null;
  const targets = search ? [`ytsearch1:${search}`, `scsearch1:${search}`] : [q];
  for (const target of targets) {
    try {
      info = await ytdlpInfo(target);
      break;
    } catch (e) {
      lastErr = e;
    }
  }
  if (!info) throw lastErr || new Error('Nothing found');
  if (info.is_live || info.live_status === 'is_live') throw new Error("Live streams can't be played");
  const dur = Math.round(Number(info.duration) || 0);
  if (dur > MUSIC_MAX_SECONDS) throw new Error(`That song is longer than ${Math.round(MUSIC_MAX_SECONDS / 60)} minutes`);
  const src = typeof info.webpage_url === 'string' ? info.webpage_url : (typeof info.url === 'string' ? info.url : q);
  if (!isUrl(src)) throw new Error('Nothing playable found');
  return {
    title: cleanChat(String(info.track || hintTitle || info.title || 'Unknown song')).slice(0, 100),
    artist: cleanChat(String(info.artist || info.creator || hintArtist || info.uploader || info.channel || '')).replace(/ - Topic$/, '').slice(0, 60),
    dur,
    src,
  };
}

// ----- downloading -----

/** Seconds of audio in an Ogg file: the last page's granule position at 44.1 kHz. */
function oggSeconds(file) {
  try {
    const size = fs.statSync(file).size;
    const len = Math.min(size, 128 * 1024);
    const buf = Buffer.alloc(len);
    const fd = fs.openSync(file, 'r');
    fs.readSync(fd, buf, 0, len, size - len);
    fs.closeSync(fd);
    const at = buf.lastIndexOf('OggS');
    if (at < 0 || at + 14 > len) return 0;
    return Number(buf.readBigInt64LE(at + 6)) / 44100;
  } catch (_) {
    return 0;
  }
}

function musicDownload(t) {
  t.state = 'downloading';
  const tmp = path.join(MUSIC_DIR, `${t.id}.part.ogg`);
  const file = path.join(MUSIC_DIR, `${t.id}.ogg`);
  const dl = spawn(music.ytdlp, [...ytdlpBase(), '-f', 'bestaudio/best', '-o', '-', '--', t.src], { stdio: ['ignore', 'pipe', 'pipe'] });
  const ff = spawn(music.ffmpeg, ['-hide_banner', '-loglevel', 'error', '-y', '-i', 'pipe:0', '-vn', '-map_metadata', '-1', '-ac', '2', '-ar', '44100',
    '-c:a', 'libvorbis', '-q:a', '3', '-t', String(MUSIC_MAX_SECONDS + 5), '-f', 'ogg', tmp], { stdio: ['pipe', 'ignore', 'pipe'] });
  t.procs = [dl, ff];
  let err = '';
  dl.stderr.on('data', d => { if (err.length < 32_000) err += d; });
  ff.stderr.on('data', d => { if (err.length < 32_000) err += d; });
  dl.stdout.pipe(ff.stdin);
  ff.stdin.on('error', () => {});
  dl.on('error', () => {});
  ff.on('error', () => {});
  const timer = setTimeout(() => { dl.kill('SIGKILL'); ff.kill('SIGKILL'); }, MUSIC_DOWNLOAD_MS);
  ff.on('close', code => {
    clearTimeout(timer);
    t.procs = null;
    if (t.dropped) { fs.rmSync(tmp, { force: true }); return; }
    const secs = code === 0 ? oggSeconds(tmp) : 0;
    if (secs < 1) {
      fs.rmSync(tmp, { force: true });
      t.state = 'failed';
      log(`music: download failed for ${t.src}: ${lastLine(err)}`);
      musicNotice(t.by, `Couldn't download "${t.title}"${lastLine(err) ? ': ' + lastLine(err).slice(0, 120) : ''}`);
      music.queue = music.queue.filter(x => x !== t);
    } else {
      fs.renameSync(tmp, file);
      t.file = file;
      t.dur = Math.round(secs);
      t.ms = Math.round(secs * 1000);
      t.state = 'ready';
    }
    musicPump();
    musicBroadcast();
  });
}

function musicDrop(t) {
  t.dropped = true;
  if (t.procs) for (const p of t.procs) p.kill('SIGKILL');
  if (t.file) {
    const f = t.file;
    // late downloads of a song that just ended still finish
    setTimeout(() => fs.rmSync(f, { force: true }), 60_000).unref();
  }
}

// ----- playing -----

function musicPump() {
  if (!music.ready) return;
  // download the next few songs
  let busy = 0;
  for (const t of music.queue.slice(0, MUSIC_PREFETCH)) {
    if (t.state === 'downloading') busy++;
  }
  for (const t of music.queue.slice(0, MUSIC_PREFETCH)) {
    if (t.state === 'resolved' && busy < MUSIC_PREFETCH) { musicDownload(t); busy++; }
  }
  if (!music.now && music.queue.length && music.queue[0].state === 'ready') musicStart(music.queue.shift());
}

function musicStart(t) {
  music.now = t;
  music.votes.clear();
  t.startedAt = Date.now() + MUSIC_LEAD_MS;
  clearTimeout(music.timer);
  music.timer = setTimeout(musicNext, MUSIC_LEAD_MS + t.ms + 1000);
  log(`music: playing "${t.title}" for ${t.by}`);
  musicPump();
}

function musicNext() {
  clearTimeout(music.timer);
  music.timer = null;
  if (music.now) musicDrop(music.now);
  music.now = null;
  music.votes.clear();
  musicPump();
  musicBroadcast();
}

function musicSkipCheck() {
  if (music.now && music.votes.size >= musicSkipNeed()) {
    log(`music: "${music.now.title}" skipped by vote`);
    musicNext();
    return true;
  }
  return false;
}

function musicRequest(client, msg) {
  if (!MUSIC_ON) return fail(client, 'Music is switched off on this relay');
  if (!music.ready) return fail(client, music.status);
  const q = cleanChat(msg.q).slice(0, 300);
  if (!q) return;
  if (q.startsWith('-')) return fail(client, 'Type a song name or paste a link');
  if (activeMark('mutes', client.name)) return fail(client, "You're muted, so you can't request songs right now");
  const now = Date.now();
  if (client.musicAt && now - client.musicAt < MUSIC_COOLDOWN_MS) return fail(client, 'Wait a few seconds before requesting another song');
  const mine = music.queue.filter(t => t.by.toLowerCase() === client.name.toLowerCase()).length;
  if (mine >= MUSIC_PER_PLAYER && !client.role) return fail(client, `You already have ${MUSIC_PER_PLAYER} songs waiting`);
  if (music.queue.length >= MUSIC_QUEUE_MAX) return fail(client, 'The queue is full, try again in a bit');
  client.musicAt = now;
  const t = { id: crypto.randomBytes(12).toString('hex'), q, title: q.length > 60 ? q.slice(0, 57) + '...' : q, artist: '', dur: 0, by: client.name, src: '', state: 'finding' };
  music.queue.push(t);
  musicBroadcast();
  musicResolve(q).then(r => {
    if (t.dropped) return;
    Object.assign(t, r, { state: 'resolved' });
    log(`music: ${client.name} requested "${t.title}" (${t.src})`);
  }).catch(e => {
    if (t.dropped) return;
    music.queue = music.queue.filter(x => x !== t);
    musicNotice(t.by, `Couldn't find "${t.title}": ${String(e.message || e).slice(0, 120)}`);
  }).finally(() => {
    musicPump();
    musicBroadcast();
  });
}

function handleMusic(client, msg) {
  switch (msg.t) {
    case 'music_state':
      send(client, musicView());
      break;
    case 'music_request':
      musicRequest(client, msg);
      break;
    case 'music_skip': {
      if (!music.now) break;
      // whoever asked for the song, and admins, skip straight away
      if (client.role || music.now.by.toLowerCase() === client.name.toLowerCase()) {
        musicNext();
        break;
      }
      const me = client.name.toLowerCase();
      if (music.votes.has(me)) music.votes.delete(me); else music.votes.add(me);
      if (!musicSkipCheck()) musicBroadcast();
      break;
    }
    case 'music_remove': {
      const t = music.queue.find(x => x.id === msg.id);
      if (!t) break;
      if (!client.role && t.by.toLowerCase() !== client.name.toLowerCase()) return fail(client, 'You can only remove your own requests');
      music.queue = music.queue.filter(x => x !== t);
      musicDrop(t);
      musicPump();
      musicBroadcast();
      break;
    }
    case 'music_listen': {
      const on = msg.on !== false;
      if (client.musicOn === on) break;
      client.musicOn = on;
      if (!on) music.votes.delete(client.name.toLowerCase());
      if (!musicSkipCheck()) musicBroadcast();
      break;
    }
  }
}

/** A player left: their skip vote goes, and fewer votes may now be enough. */
function musicLeft(client) {
  if (!client.name) return;
  music.votes.delete(client.name.toLowerCase());
  if (!musicSkipCheck() && (music.now || music.queue.length)) musicBroadcast();
}

// ----- serving the audio -----

const MUSIC_PATH_RE = /^\/music\/([0-9a-f]{24})\.ogg(?:\?.*)?$/;

/** Plain HTTP on the relay's port: GET /music/<id>.ogg for the song playing or one coming up. */
function musicHttp(client) {
  const socket = client.socket;
  if (client.httpDone) return; // one request per connection
  client.http = true;
  clearTimeout(client.helloTimer);
  const end = client.buf.indexOf('\r\n\r\n');
  if (end < 0) {
    if (client.buf.length > 8192) socket.destroy();
    return;
  }
  const head = client.buf.slice(0, end).split('\r\n');
  const rest = client.buf.slice(end + 4);
  client.buf = '';
  client.httpDone = true;
  const [method, target] = head[0].split(' ');
  const reply = (code, text) => {
    socket.end(`HTTP/1.1 ${code} ${text}\r\nContent-Type: text/plain\r\nContent-Length: ${Buffer.byteLength(text)}\r\nConnection: close\r\n\r\n${text}`);
  };
  if (typeof target === 'string' && target.startsWith('/schem/') && (method === 'GET' || method === 'PUT')) {
    return schemHttp(client, method, target, head, reply, rest);
  }
  const m = typeof target === 'string' ? target.match(MUSIC_PATH_RE) : null;
  if (method !== 'GET' || !m) return reply(404, 'Not found');
  const t = [music.now, ...music.queue].find(x => x && x.id === m[1] && x.state === 'ready' && x.file);
  if (!t || !fs.existsSync(t.file)) return reply(404, 'Not found');
  if (music.http >= MUSIC_HTTP_MAX) return reply(503, 'Busy');
  const size = fs.statSync(t.file).size;
  let start = 0;
  const range = head.find(h => /^range:/i.test(h));
  const rm = range ? range.match(/bytes=(\d+)-/i) : null;
  if (rm) start = Math.min(size, parseInt(rm[1], 10));
  music.http++;
  socket.setTimeout(60_000);
  socket.write(`HTTP/1.1 ${start ? '206 Partial Content' : '200 OK'}\r\nContent-Type: audio/ogg\r\nContent-Length: ${size - start}\r\n`
    + (start ? `Content-Range: bytes ${start}-${size - 1}/${size}\r\n` : '') + 'Accept-Ranges: bytes\r\nConnection: close\r\n\r\n');
  const stream = fs.createReadStream(t.file, { start });
  let done = false;
  const finish = () => { if (!done) { done = true; music.http--; } };
  stream.on('error', () => { finish(); socket.destroy(); });
  stream.on('end', finish);
  socket.on('close', () => { finish(); stream.destroy(); });
  stream.pipe(socket);
}

function fail(client, text, fatal = false) {
  send(client, { t: 'error', msg: text, fatal });
  if (fatal) client.socket.end();
}

function cleanup(client) {
  if (client.cleaned) return;
  client.cleaned = true;
  clearTimeout(client.helloTimer);
  if (client.name && players.get(client.name.toLowerCase()) === client) {
    players.delete(client.name.toLowerCase());
    log(`- ${client.name} - ${players.size} online`);
    broadcastOnline();
  }
  dropInvitesFor(client);
  rouletteLeave(client);
  musicLeft(client);
  for (const id of [...client.watching]) stopSpectating(client, id);
  for (const id of [...client.sessions]) {
    const s = sessions.get(id);
    if (s) leaveSession(s, client, 'disconnected');
  }
}

// ---------- server ----------
const server = net.createServer(socket => {
  socket.setEncoding('utf8');
  socket.setNoDelay(true);
  socket.setTimeout(IDLE_TIMEOUT_MS);

  const client = {
    socket, name: null, uuid: '', sessions: new Set(), watching: new Set(), buf: '',
    windowStart: Date.now(), count: 0, cleaned: false, connectedAt: Date.now(), statClock: new Map(),
    chatTokens: CHAT_BURST, chatRefill: Date.now(), gifTimes: [],
  };
  client.helloTimer = setTimeout(() => socket.destroy(), HELLO_TIMEOUT_MS);

  socket.on('data', chunk => {
    client.buf += chunk;
    // plain HTTP: the music player's audio (GET /music/<id>.ogg) and shared schematics (/schem/...)
    if (client.httpBody) return schemBody(client);
    if (client.http || (!client.name && (client.buf.startsWith('GET ') || client.buf.startsWith('PUT ')))) return musicHttp(client);
    if (client.buf.length > MAX_LINE * 4) return socket.destroy();
    let nl;
    while ((nl = client.buf.indexOf('\n')) >= 0) {
      const line = client.buf.slice(0, nl).trim();
      client.buf = client.buf.slice(nl + 1);
      if (!line) continue;
      if (line.length > MAX_LINE) return socket.destroy();

      const now = Date.now();
      if (now - client.windowStart > 1000) { client.windowStart = now; client.count = 0; }
      if (++client.count > MAX_MSGS_PER_SEC) return socket.destroy();

      let msg;
      try { msg = JSON.parse(line); } catch (_) { continue; }
      if (msg && typeof msg === 'object') {
        try {
          if (typeof msg.t === 'string' && client.name) withLedger(ledgerGame(msg.t), client.name, () => handle(client, msg));
          else handle(client, msg);
        } catch (e) { log('handler error', e); }
      }
    }
  });
  socket.on('timeout', () => socket.destroy());
  socket.on('error', () => {});
  socket.on('close', () => cleanup(client));
});

// Expire old invites.
setInterval(() => {
  const now = Date.now();
  for (const inv of invites.values()) {
    if (now - inv.created > INVITE_TTL_MS) {
      invites.delete(inv.id);
      send(inv.from, { t: 'invite_gone', id: inv.id, reason: 'expired' });
      send(inv.to, { t: 'invite_gone', id: inv.id, reason: 'expired' });
    }
  }
  for (const lobby of [...lobbies.values()]) {
    if (now - lobby.created > LOBBY_TTL_MS) closeLobby(lobby, 'expired');
  }
  for (const [id, s] of recentSessions) {
    if (now - s.endedAt > RECENT_SESSION_MS) recentSessions.delete(id);
  }
}, 5_000).unref();

loadBoards();
loadChat();
loadCasino();
loadLedger();
loadModeration();
musicSetup();
// write pending high scores before the panel stops the relay
for (const sig of ['SIGINT', 'SIGTERM']) {
  process.on(sig, () => {
    if (saveTimer) {
      clearTimeout(saveTimer);
      saveTimer = null;
      try { fs.writeFileSync(LEADERBOARD_FILE, boardsJson()); } catch (_) { /* nothing more to do */ }
    }
    if (chatSaveTimer) saveChatNow();
    if (modSaveTimer) saveModerationNow();
    process.exit(0);
  });
}

server.listen(PORT, HOST, () => {
  log(`Minigames relay listening on ${HOST}:${PORT}${RELAY_KEY ? ' (key required)' : ''}, GIFs ${KLIPY_KEY ? 'on' : 'off (no KLIPY key)'}`);
});

module.exports = { server };
