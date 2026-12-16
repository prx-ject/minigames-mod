# Gamblin Time (Fabric 26.3)

The mod was called Gamblin Time before 1.26.0. The jar, the mod id and the config files still use `minigames`.

Challenge a friend to live Tic Tac Toe from an in-game menu. The mod is **client-side only**: the
Minecraft server you play on doesn't need it. Moves go through a tiny relay server that you host
(for example on bloom.host). You can play while on any server, in single player, or even from the
title screen.

```
minigames-mod/     the Fabric mod (build it to get the .jar)
minigames-relay/   the relay server (Node.js, no dependencies)
```

## 1. Put the relay on bloom.host

The relay needs a Node.js server (an "egg") with one open port. A Minecraft server slot can't run
it at the same time as Minecraft, so use a separate Node.js / bot-hosting server. If your panel has
no Node.js option, ask Bloom support to set one up.

1. In the Pterodactyl panel, create or open your Node.js server.
2. Open **Files** and upload `server.js`, `package.json` and `config.json` from `minigames-relay`.
3. Open **Startup** and set the main file (often called `MAIN_FILE`, `JS_FILE` or "Bot JS file") to
   `server.js`. Node.js 18 or newer is fine.
4. Start the server. The console should say
   `Minigames relay listening on 0.0.0.0:<port>`.
5. Note the address and port shown at the top of the panel (for example
   `node1.bloom.host:25590`). That's your **relay address**.

The relay uses the port the panel gives it automatically (`SERVER_PORT`), so you don't have to
change anything in the code.

**Optional password:** to keep strangers off your relay, open `config.json` on the panel and set
`"key": "something-secret"`, then restart. Everyone then has to type the same key in the mod.

## 2. Install the mod

Both you and your friend:

1. Install Fabric Loader for Minecraft 26.3 and put **Fabric API** in your `mods` folder.
2. Put `minigames-1.0.0.jar` in your `mods` folder.
3. Start Minecraft and press **G** (you can change it in Options > Controls > Key Binds > Gamblin Time).
4. The first time, the menu opens on **Settings**. Type the relay address (and key if you set one),
   then click **Save and connect**. The dot at the top turns green when you're connected.

The settings are saved in `.minecraft/config/minigames.json`.

## 3. Play

- Press **G**. Everyone online with the mod (on the same relay) is listed on the left.
- Click **Invite** next to your friend. They get a pop-up and a chat message, press **G** and click
  **Accept**.
- The board opens for both of you. The relay picks who starts at random, and the starter plays X.
  After a game, both click **Rematch** to play again (starts alternate).
- Press **Esc** to hide the board without leaving. The match stays under **Your matches** in the menu,
  and you get a pop-up when your friend moves. Click **Leave** to quit the match.

## Build the jar yourself

Needs Java 25. In `minigames-mod`, run `gradlew build` (Windows: `gradlew.bat build`). The jar is in
`build/libs/minigames-1.0.0.jar`.

## Adding more games later

Each game is a `GameSession` subclass (rules and state) plus a screen, registered in
`dev/minigames/game/Games.java`. The relay just forwards game messages, so new games need no relay
changes.

## Settings tab

The menu has four tabs: **Play**, **Watch**, **Scoreboard** and **Settings**. Settings holds the relay address
and key, plus three switches (all off by default) for while a game is open:

- **Move while playing**: walk, jump, sneak and sprint. The camera stays still, because the mouse
  is free to click the game.
- **Attack and use outside the board**: left-click outside the game panel to swing or mine (hold to
  keep mining); right-click to use your held item.
- **See the world clearly**: a much lighter backdrop behind the game screens.

Some servers' anti-cheat may flag moving with a menu open.

### Pinned game and Tweakeroo (1.9.0)

- **Pin the game over the world** (Settings, off by default): pressing Esc in a running match leaves it
  as a small live panel in a corner of the screen (choose the corner and size under the switch). No menu
  is open, so you can look around, fight and mine normally, and Tweakeroo's periodic attack/use and
  hold attack/use keep working. Press **Left Alt** (Options > Controls > Key Binds > Gamblin Time) to open
  the match full size; after your move it goes back to the corner by itself, or press Left Alt or Esc.
  Turn off **Minimize after my move** (under the pin switch) to keep the board open until you press
  Left Alt or Esc yourself. When it's your turn, a "Your turn" badge pulses under the panel. A finished match stays pinned for
  10 seconds.
- **Tweakeroo while playing** (only shown if Tweakeroo is installed, off by default): Tweakeroo's
  periodic attack/use (and the hold versions) also keep running while the full game screen is open.
  Tweakeroo's clicks go straight to the world, never to the board.

## Group games (Wordweave, 2-4 players)

Needs the relay from version 1.7.0 or newer: upload the new `server.js` to your host and restart it.

- Pick **Wordweave**, click **Add** next to up to 3 players, then **Invite N players**.
- Your lobby shows who joined, who's still deciding and who declined. Click **Start** once at least
  one person has joined; anyone who hasn't answered is left out. Lobbies close after 2 minutes.
- The relay picks a random seat order. If someone leaves, their tiles leave the game and the rest play
  on. Resigning in a game of 3 or 4 drops you out with a loss against everyone still playing.
- The scoreboard records a group game against each other player: a win against those you outscored,
  a loss against those who outscored you.

Inviting just one player is a normal 1-on-1 game, as before.

**Planning (1.9.4):** while someone else is playing, you can still drag your tiles onto the board to
plan your next move. The words are checked and scored live, but nothing is sent and Play stays off
until it's your turn. If someone plays on a square you planned on, that tile flies back to your rack.

## Battleship 2v2 (1.12.0)

Uses the same group lobby as Wordweave, so the relay from 1.7.0 or newer works unchanged. All four
players need mod 1.12.0.

- Pick **Battleship**, switch the small **1v1 | 2v2** toggle to 2v2, **Add** exactly 3 players and
  click **Invite 3 players**. **Start** unlocks once all 3 have joined. 1v1 works exactly as before.
- **Teams:** click Team A (cyan) or Team B (pink) to join, then press **Ready**. You can switch until
  you're ready; the game moves on when all four are ready. If three people grab the same team at
  once, the last-seated one is moved to the other team.
- **Placing:** each team shares one 14x14 board. Each player places their own 5 ships; you see your
  teammate's ships live (tinted, hover for whose they are) and can't overlap them. **Random** only
  moves your own ships.
- **Battle:** teams take turns; the first-seated player's team starts and starts alternate after
  rematches. In your team's turn you and your teammate each fire one shot, in either order; you see
  their crosshair live, and each shot shows a small tick in the color of whoever fired it. If your
  teammate leaves, you fire both shots and their ships stay in play.
- **Fair play:** as in 1v1, everyone commits to a hash of their layout and reveals it at the end;
  every client checks all layouts and every hit/miss/sunk answer. If anything doesn't match you see
  "A board didn't verify" and nothing is recorded. What only your teammate may see (your live ships,
  your final layout, your aim) is encrypted between the two of you (X25519 + AES-GCM), because the
  relay passes every message to all four players.
- **Scoreboard:** a win or loss against each player on the other team (never your teammate), under
  Battleship. A team whose players both leave loses, but that isn't recorded.

## Spectating (1.13.0)

**Re-upload the relay:** spectating needs the new `server.js` from `minigames-relay` (1.13.0). Upload
it to your host and restart it. With an older relay the Watch tab just stays empty; everything else
works as before.

- Open the **Watch** tab. It lists the matches running on your relay with the game, the players and
  how many people are watching. It refreshes every few seconds (or click **Refresh**).
- Click **Watch**. You join at any point: the relay replays the match so far ("catching up"), then
  you follow it live. The screen is the normal game screen, read-only: clicking the board does
  nothing. A **Spectating** badge at the top lists everyone else watching. **Leave** stops watching.
- Spectators see everything the players hide from each other: both Battleship fleets (1v1 and 2v2),
  every Wordweave rack, Rock Paper Scissors picks as they're made, and the Blackjack dealer's hole
  card.
- Players see a small **N watching** badge (hover it for the names).
- Watching can be pinned over the world like your own matches. Watching never touches your
  scoreboard.

## Blackjack (1.13.0)

1 to 4 players against the house. Pick **Blackjack**: **Add** 1 to 3 players and invite them (one
player is a normal 1-on-1 table), or click **Play solo vs the house** to play alone, also offline.

- Everyone starts with **1000 chips**. Each round, build a bet with the 10 / 50 / 100 / 500 chips
  (minimum 10), **Clear** to start over, and confirm. When everyone has bet, the cards are dealt.
- Players act in seat order: **Hit**, **Stand**, **Double** (any first two cards, one more card) or
  **Split** (two cards of the same value, once; split aces get one card each). No insurance or
  surrender.
- The dealer plays automatically: hits soft 16 or less, stands on all 17s (printed on the table).
  Blackjack pays 3:2.
- 6 decks; the shoe is reshuffled when less than a quarter is left. The order of the cards comes from
  random seeds every player commits to with their bet and reveals afterwards, so nobody (not even the
  relay) can know or choose the cards.
- A player without the minimum bet sits out. In a group, the table ends when only one player still
  has chips; you can leave at any time.
- **Scoreboard:** when the table ends (or someone leaves) you get a win against every player you
  finished above in chips and a loss against everyone above you. Solo games aren't recorded.

## Vs AI (1.13.0)

Play against the computer, also when you're offline. On the **Play** tab, pick a game, choose
**Easy**, **Medium** or **Hard** and click **vs AI**. The computer answers after a short, natural
pause and does its thinking in the background, so the game never stutters.

- **Tic Tac Toe:** Easy plays at random, Medium plays well but slips about a third of the time, Hard
  never loses.
- **Connect 4:** looks 2, 5 or 8 moves ahead.
- **Rock Paper Scissors:** Easy and Medium are random; Hard watches what you throw most.
- **Battleship:** Easy shoots at random, Medium hunts around its hits, Hard shoots where a ship is
  most likely to be. It places its ships at random. 1v1 only.
- **Chess:** Easy looks one move ahead with some randomness, Medium three, Hard four to five moves
  with a capture search (it thinks for at most about 1.5 seconds).
- **Wordweave:** finds every word it can play; Easy plays a random lower-scoring one, Medium a good
  one, Hard the best. With nothing to play it swaps or passes.
- **Blackjack:** **Play solo vs the house**.

Rematches work as usual (the computer always accepts). Games against the computer are never recorded
on the scoreboard.

## James Mode (1.13.0)

A switch in **Settings**, off by default. For a laugh: the world turns upside down (the HUD stays
upright) and your controls work as normal. **James Mode but WORSE** (1.13.2) also makes the mouse
feel inverted on screen and swaps forward/back and left/right. Only one of the two can be on. Both can also be bound to a key in
Options > Controls > Key Binds, under **James Mode** (unbound by default). Turn it off and
everything is back to normal at once. Your controls and video settings are never changed.

## Updraft (1.14.0)

A solo arcade game with a shared high score table. Pick **Updraft** on the **Play** tab and click
**Play** (it opens straight away, also offline).

- You fly a small paper glider through gaps in glowing crystal light gates. **Space**, **W**, **Up**
  or a **left click** lifts it; let go and it sinks. The first press starts the run.
- Each gate you pass is 1 point. The gates come a little faster and the gaps get a little narrower
  as you go, but every gap can always be reached from the one before.
- Touching a pillar, the floor or the ceiling ends the run. The card shows your score, your best,
  a **New best!** badge and where you are on the leaderboard. **Play again** (Space or click) or
  **Back**.
- **Esc** pauses (Resume / Quit run); the game also pauses if you tab out. Quitting a run in progress
  sends no score. Movement keys don't walk your player while Updraft is open, even with "Move while
  playing" on.
- Physics runs at a fixed 60 steps a second and is drawn smoothly in between, so the game plays the
  same at any frame rate.
- Your best is kept on this computer (`config/minigames.json`, `updraftBest`) so it works offline.
  Updraft isn't recorded on the W/L scoreboard.

**Leaderboard:** the relay keeps everyone's best score. It's shown beside the game (top 10, plus
your own rank if you're lower), on the game-over card, and on the **Scoreboard** tab (switch to
**Leaderboard** and pick **Updraft high score**, see Leaderboards below). When someone sets a new top-10 personal best, everyone else
gets a pop-up and a chat line such as "Steve set an Updraft high score: 42 (#1)".

**Re-upload the relay:** the leaderboard needs the new `server.js` from `minigames-relay`. Upload it
to your host and restart it. Scores are saved in `leaderboard.json` next to `server.js` (keep that
file when you update the relay, or the table starts over). With an older relay the game still works,
and the leaderboard just says "Leaderboard needs the updated relay" and shows your local best.

## Leaderboards (1.15.0)

On the **Scoreboard** tab, switch **Opponents | Leaderboard** at the right. One dropdown at the top
picks the board; the table under it shows rank, name and value, with your own row highlighted and
your rank added under the table if you're outside the top list. Click outside the list or press
**Esc** to close it. Your last pick is remembered (`leaderboard` in `config/minigames.json`).

- **Most wins:** All games, Tic Tac Toe, Connect 4, Rock Paper Scissors, Battleship, Battleship 2v2,
  Chess, Wordweave, Blackjack (hands won: one for each hand that beat the house) and Colorburst.
- **High scores:** Updraft and Snake.
- **Time:** James Mode, shown like `2h 05m` or `4m 12s`.

**Wins only count in matches with friends through the relay**, never against the AI or in solo
Blackjack. A rematch counts as another win. Draws count nothing. If the other side leaves and the game
already calls it your win (Chess resign, Battleship 2v2 when the other team leaves), it counts too.
Each Battleship 2v2 win counts for both winners, on its own board.

**James Mode time** counts while you're in a world with James Mode or James Mode but WORSE on and the
game isn't paused (the Esc menu doesn't count either). Your total is kept on this computer
(`jamesSeconds`) so it shows offline. Time played offline is sent later; the relay takes at most about
a minute of it per minute online, so a long backlog catches up gradually.

Tables are fetched when you pick one and refreshed after about 30 seconds. Offline, the view says
**Offline**; with an older relay it says **Leaderboard needs the updated relay**.

**Re-upload the relay:** wins and James Mode time need the new `server.js` from `minigames-relay`.
Upload it to your host and restart it, keeping `leaderboard.json`.

## Colorburst (1.16.0)

Our own colour-and-number card game for 2 to 4 players. Pick **Colorburst** on the **Play** tab,
**Add** 1 to 3 players and invite them; they join your lobby and you click **Start**. (Even with one
other player it goes through a lobby, so the host can pick the rules.)

- **The deck (108 cards):** four colours, **Coral**, **Amber**, **Mint** and **Sky**. In each colour
  one 0, two each of 1 to 9, and two each of **Skip**, **Reverse** and **+2**. Plus four **Wild** and
  four **Wild +4** cards.
- Everyone gets **7 cards**; one number card is turned up to start the discard pile. Players take
  turns in seat order (the relay picks the seats at random).
- **On your turn** click a card that matches the top card's **colour** or its **number or symbol**,
  or play a **Wild** (any time) and pick the next colour. Cards that fit are lifted; the rest are
  dimmed.
- **Can't or don't want to play?** Click **Draw** (or the draw pile) for one card. If it fits you can
  play it or click **Keep it**; if it doesn't, your turn passes by itself.
- **Skip** skips the next player, **Reverse** turns the order around (with two players it works like a
  Skip), **+2** makes the next player draw 2 and lose their turn, **Wild +4** picks a colour and makes
  the next player draw 4 and lose their turn.
- **Last card!** Press it on your turn while you hold two cards, then play: you're down to one and
  safe. If you get down to one card without it, the next move by another player catches you and you
  draw 2.
- **Stacking** (the host's choice): switch **Stacking +2 / +4** in your lobby card (or under the game
  tiles before you invite). With it on, a +2 can be answered with a +2 or a +4, and a +4 with a +4,
  passing the growing total on; whoever can't (or won't) clicks **Take N**. Off: a +2 or +4 hits the
  next player straight away.
- The first player to empty their hand wins. **Play again** starts a new game once everyone still
  at the table has clicked it; the next player along starts. The table counts everyone's wins.
- **Leaving:** the game goes on with the players who remain while two or more are left. The leaver's
  cards go out of play.
- **Fair cards:** like Blackjack, every player commits to a secret random seed and reveals it once
  all commitments are in; together the seeds shuffle the deck, so nobody (not even the relay) can
  choose the cards, and every client deals exactly the same game. Each client checks every move it
  receives and stops the game if one doesn't follow the rules. The screen shows only your own hand.
- **Spectators** (Watch tab) see every hand face up.
- **Scoreboard:** the winner gets a win against everyone still at the table and the others a loss
  against the winner. Each game won counts on the **Most wins: Colorburst** leaderboard (a new game
  at the same table counts again).

## Snake (1.16.0)

A solo arcade game with a shared high score table, like Updraft. Pick **Snake** on the **Play** tab
and click **Play** (it opens straight away, also offline).

- **Arrow keys** or **WASD** steer. The first key starts the run. The snake moves one cell at a time
  on a 24 x 16 grid; quick turns are buffered (up to 3), so pressing up then left between two steps
  makes both turns. A turn straight back into yourself is ignored.
- Each glowing pellet is 1 point, makes the snake one longer and a little faster (from 0.14 s per
  step down to 0.065 s after about 30 pellets).
- Hitting a wall or your own body ends the run. The card shows your score, your best, a **New
  best!** badge and where you are on the leaderboard. **Play again** (Space, Enter or click) or
  **Back**.
- **Esc** pauses (Resume / Quit run); the game also pauses if you tab out. Quitting a run in progress
  sends no score. Movement keys don't walk your player while Snake is open.
- Your best is kept on this computer (`config/minigames.json`, `snakeBest`) so it works offline.
  Snake isn't recorded on the W/L scoreboard.

**Leaderboard:** the relay keeps everyone's best Snake score on the `snake` board. It's shown beside
the game, on the game-over card and on the **Scoreboard** tab (**Leaderboard**, then **Snake high
score**). A new top-10 personal best pops up for everyone else, like Updraft's.

## Chat, emojis and GIFs (1.17.0)

Everyone online on your relay shares one chat room, whatever Minecraft server (or single player world)
each of you is on. Open it from the **Chat** tab in the menu (Play | Watch | Scoreboard | Chat |
Settings), or bind **Open Gamblin Time chat** in Options > Controls > Key Binds > Gamblin Time (unbound by
default).

**Relay update needed:** re-upload `server.js` and `config.json` from `minigames-relay` to the panel
(Files), then restart the relay. Older relays don't know about chat.

- Type and press **Enter** to send (up to 256 characters; a counter shows near the limit). The
  last 100 messages of the shared room are kept and shown to everyone who comes online.
- **Direct messages:** `/msg Name text` or `/w Name text`. Click a name in the chat or in the
  players-online column to fill that in. DMs show a "→ Name" label, only the two of you see them, and
  they aren't kept in the history.
- Each player's name has its own colour, your own messages are tinted, and the time shows when you
  hover a message. A message with **@yourname** in it is highlighted and plays a soft ding.
- The list scrolls with the mouse wheel and sticks to the newest message; if you've scrolled up, a
  **New messages** pill takes you back down. The Chat tab shows a red badge with the number of
  unread messages.
- If the relay is offline, what you typed stays in the box (with an "Offline" hint) until you can
  send it, even if you close the menu.
- Relay errors about chat (for example "You're sending messages too fast") show in the chat itself.

**Emojis:** Minecraft's font can't draw colour emoji, so the mod has its own set of 37 small pixel
emoji (smile, joy, wink, heart, thumbs up/down, fire, cry, sob, angry, skull, party, eyes, 100, clap,
thinking, cool, sweat, poop, star, check, cross, gg, trophy, crown, ...). Click the smiley next to the
box to pick one (hover for its name), type a shortcode such as `:fire:`, `:+1:` or `:<3:`, or paste
common Unicode emoji. Messages travel as plain text with the `:shortcode:` (or the Unicode emoji), so
older versions of the mod still see readable text.

**GIFs (KLIPY):** the **GIF** button opens a picker with trending GIFs and a search box; scroll down
for more and click one to send it (to the person in `/msg Name` if you're typing a DM). GIFs play in
the chat up to about 160 px wide; click one to see it larger. "Powered by KLIPY" is shown in the
picker as KLIPY asks. The mod only downloads GIFs from https links on klipy.com that the relay hands
out, with size limits, in the background.

To turn GIFs on, the relay needs a KLIPY API key:

1. Create a free API key at **klipy.com/developers**.
2. Put it in the relay's `config.json` as `"klipyKey": "your-key"` (or set the `KLIPY_KEY` environment
   variable on bloom.host, under Startup), then restart the relay. The console then says
   "GIFs on". **Never commit the key** to GitHub or share the filled-in `config.json`.
3. Optional: `"klipyFilter"` sets KLIPY's content filter: `off`, `low`, `medium` or `high` (default
   `medium`).

Without a key the GIF button is greyed out ("GIFs are off on this relay"); text and emoji still work.

Chat history lives in `chat.json` next to `server.js` on the relay (delete it to clear the room).

**Settings** (Settings tab, under **CHAT**; the right column scrolls):

- **Mirror Gamblin Time chat into Minecraft chat** (on by default since 1.18.0, replacing 1.17's "Show
  chat messages in Minecraft chat"): see the chat switch below.
- **Minecraft chat starts in Gamblin Time** (off by default): see the chat switch below.
- **Chat notifications** (on by default): a pop-up and a sound when a message arrives while the Chat
  tab isn't open.
- **Play GIFs** (on by default): off shows each GIF's first frame only.

## Server | Gamblin Time switch in Minecraft's chat (1.18.0)

Open Minecraft's own chat (**T**) and a small **Server | Gamblin Time** pill sits just above the left
end of the input box. Click it, or press **Tab** while the box is empty, to switch where Enter sends.
Drag the pill to put it anywhere on the screen; **Settings > CHAT > Put the switch back** returns it.
Turn off **Show the Server | Gamblin Time switch** to hide it (Tab still switches).

- **Server** (the default): everything works exactly as in vanilla.
- **Gamblin Time**: the box gets a coloured edge, and Enter sends what you typed to the Gamblin Time chat
  instead of the server. Text starting with `/` still goes to the server as a command, except
  `/msg Name text` and `/w Name text` (Gamblin Time DMs, as in the Chat tab) and the `/mg` commands.
- The mode is remembered until you switch back. **Settings > CHAT > Minecraft chat starts in
  Gamblin Time** picks the mode it starts in when the game launches.
- **Both chats show together:** with **Mirror Gamblin Time chat into Minecraft chat** on (the default),
  every Gamblin Time message also appears in Minecraft's chat as `[GT] Name: text`, in the sender's
  colour; nothing is filtered out. Emoji show as their `:shortcode:`, GIFs as `[GIF: title]` and
  items as `[Item Name]` (hover it for the tooltip). Your own messages come back from the relay and
  show once. Turn mirroring off and only the lines you send from Minecraft's chat are shown there.
- Only you see mirrored lines; nothing is sent to the Minecraft server.

## Keyboard shortcuts

Buttons with a shortcut show its key at their right end (turn that off in **Settings > Show keyboard
shortcuts**). Shortcuts don't fire while you're typing in a box.

- **Space** does the main thing: Spin (Slots, Prize Wheel), Drop (Plinko), Buy / Reveal all
  (Scratch-offs), Deal (Hi-Lo, Trio Poker), Start / Cash out / Play again (Mines), Bet (Blackjack),
  flip the last side again (Coinflip), and Rematch when a match against a friend ends.
- **X** clears the bet (Roulette: takes back your bets).
- **Coinflip:** H heads, T tails. **Hi-Lo:** H or Up higher, L or Down lower, S skip, C cash out.
  **Mines:** C cash out. **Trio Poker:** P play, F fold. **Blackjack:** H hit, S stand, D double,
  P split. **Hold'em:** F fold, C check or call, R raise.

## Do Not Disturb

**Settings > CHAT > Do Not Disturb**, `/gtdnd`, or a click on the status pill at the top right of the
menu. While it's on there are no pop-ups (GIF pop-ups included) and no invite, chat or mention sounds.
Invites and messages still arrive and wait in the menu, and the status pill gets a coloured edge.

`/mg` commands (in Minecraft's chat in Gamblin Time mode, or in the Chat tab):

- `/mg item [message]`: shows your held item in the Gamblin Time chat, with an optional message.
- `/mg chat`: opens the Chat tab.
- `/mg help`: lists these.

Built on Fabric's screen events, without a mixin into the chat screen, so chat mods (ChatHeads,
ClickThrough and others) keep working.

## Chip history

Open the **Casino** tab and press **History** (next to Chip shop) to see where your chips came from: what
each game has paid you overall, and every bet, win, gift and free top-up, newest first, with your balance
after each one. The relay keeps the last 300 changes per player in `ledger.json`, starting from the relay
update that added it.

## Shared music (Music tab)

One radio station for everyone with the mod. In the **Music** tab, paste a link (YouTube,
SoundCloud and most sites yt-dlp supports) or just type a song name, and press **Request**. Songs
play in order for everyone online, all at the same point in the song.

- **Spotify links** work too: Spotify's own audio is locked, so the relay reads the song's title and
  artist from the link and plays the same song from YouTube (or SoundCloud). Now and then that can
  pick a different version, like a live recording.
- **Limits:** 10 songs waiting per player (60 in the whole queue; change with `musicPerPlayer` and `musicQueueMax` in the relay's config.json), 10 minutes per song, one request every few seconds.
- **Skipping:** the person who requested the song (and admins) skip it at once. Anyone else votes;
  half the listeners voting skips it. Players with music off don't count.
- **Settings > MUSIC:** turn shared music off, set its volume (on top of Minecraft's master volume),
  and switch off the "Now playing" pop-up.

**Relay side:** the relay downloads each song once with **yt-dlp**, turns it into Ogg Vorbis with
**ffmpeg** in `music-cache/`, and serves it to the mods over plain HTTP on the relay's own port
(`GET /music/<id>.ogg`), so no extra port is needed. On first start it downloads both tools into
`bin/` next to `server.js` if they aren't installed (about 70 MB), and keeps yt-dlp up to date once
a day. yt-dlp uses the relay's own Node.js for YouTube's JavaScript checks. Config (all optional):
`"music": false` turns it off, `"musicMaxSeconds"`, `"musicPerPlayer"`, `"ytdlpPath"`, `"ffmpegPath"`
(or the env vars `MUSIC=off`, `MUSIC_MAX_SECONDS`, `MUSIC_PER_PLAYER`, `YTDLP_PATH`, `FFMPEG_PATH`).
YouTube sometimes asks servers in data centres to "confirm you're not a bot"; when that happens,
YouTube requests fail and SoundCloud is still tried for song names. A `cookies.txt` (exported from a
browser signed in to a spare YouTube account) next to `server.js` usually fixes that.

## Shared schematics (Litematica)

If you have [Litematica](https://modrinth.com/mod/litematica) installed, a **Schematics** button shows up next to
FRIENDS on the Play tab (or type `/gtschematics`).

- **Share:** pick one of your Litematica placements, choose *Everyone online* or some friends, and hit
  Share. The file goes through the relay (up to 10 MB), so no server mod is needed.
- **Load:** schematics shared with you show up on the right (and as a pop-up). Load downloads the file into
  `schematics/shared/<sender>/` and places it exactly where the sender has it, with the same rotation,
  mirror and sub-regions. Sharing the same placement again replaces it for everyone who loads the update.
- Coordinates only line up on the same server and world: the card warns you when it was shared somewhere else.
- Friends who are offline get the share when they next join (for a day). The relay keeps the files for a week
  in `schem-cache/` next to `server.js`.
- Without Litematica the mod works as before; if a Litematica update changes what the mod uses, sharing
  just switches itself off.

## Item showcase (1.18.0)

Show off an item in the Gamblin Time chat:

- Bind **Show item in Gamblin Time chat** in Options > Controls > Key Binds > Gamblin Time (unbound by
  default). Hover an item in any inventory or container (chest, creative tab, furnace...) and press
  it; with nothing hovered, or outside any screen, it shows your main hand item. It does nothing while
  you're typing in a search box.
- Or type `/mg item` (see above), or click the item button left of the emoji button in the Chat tab
  (it shows your held item; anything typed in the box is sent as the message, and a `/msg Name` DM
  sends the item to that player only).

Only plain data is sent: the item id, its display name, count, up to 16 tooltip lines as plain text
(enchantments, lore), durability, rarity and whether it glints. Never NBT or data components. The
relay cleans it again before passing it on.

In the Chat tab the item shows as a compact card: the real item icon (with the glint), its name in
its rarity colour, the count and a durability bar. Hover the card for the full tooltip. In Minecraft's
chat it shows as `[Item Name]` with the tooltip on hover.

**Relay:** needs a relay with item support (the current `server.js` in `minigames-relay`). An older
relay drops item messages without a word.

## Sounds (1.18.0)

**Settings > SOUNDS** controls every sound the mod plays:

- **Volume**: a master slider for all Gamblin Time sounds, 0-100% (0 mutes them all).
- Switches for **UI clicks**, **Your-turn alert** (the other player moved, draw offers), **Chat
  message ping**, **@mention ding**, **Game sounds** (cards, pieces, Snake and Updraft effects),
  **Win / lose stings** (new: a short jingle when a match ends, also against the computer) and
  **Invite alerts** (challenges, group invites and a match starting). All on by default; hover a
  switch for what it covers.

## Themes (1.18.0)

**Settings > THEMES** changes the look of every Gamblin Time screen at once: the menu, all games, the
chat, the leaderboards, the pinned view and the pop-up notices.

- Presets, each shown as a small swatch with a mini preview: **Midnight** (the original look),
  **Abyss** (deep blue), **Forest** (green), **Ember** (warm orange/red), **Sakura** (pink), **Mono**
  (greyscale), **Light** (a bright theme with dark text) and **High contrast**.
- **Custom**: pick it and an editor opens under the swatches. Choose **Accent**, **Background** or
  **Text**, then set it with the hue, saturation and brightness sliders or type a hex code such as
  `#7C5CFF`. The whole menu is the live preview (plus a small preview card in the editor). Custom
  starts from the theme you had picked; **Reset to ...** puts that theme's colours (and the three
  sliders below) back. Text that would be unreadable on your background is swapped for a readable one.
- **Panel opacity** (40-100%): see the world through the panels.
- **Corner roundness** (0-12): square to fully rounded corners.
- **Menu size** (90-125%): the size of the Gamblin Time menu only (games keep their size). Applies when
  you let go of the slider.

Everything is saved in `config/minigames.json` (`theme`, `customAccent`, `customBackground`,
`customText`, `panelOpacity`, `cornerRadius`, `menuScale`). Board art such as playing cards, chess
squares and Battleship water keeps its own colours.

## Wordweave word list

Wordweave checks words against the ENABLE word list (`enable1.txt`, about 173,000 English words),
which is in the public domain. It's bundled gzipped at
`minigames-mod/src/main/resources/assets/minigames/wordweave/words.txt.gz` (source:
github.com/dolph/dictionary). To use another list, replace that file with a gzipped text file of one
word per line, then rebuild. Both players need the same list, or moves may fail to verify.

ENABLE dates from around 2000, so it misses words added to the official Scrabble lists since then
(QI, ZA, KI, OI, DA, GI, PO, TE, EW, OK, ZEN and some plurals). Since 1.9.1 those are added from
`minigames-mod/src/main/resources/assets/minigames/wordweave/extra.txt`, a plain list you can add to.

## Updates (1.11.0)

When Minecraft starts, the mod asks GitHub in the background for the latest release of
`prx-ject/minigames-mod` (Settings > "Check for updates at launch", on by default). Nothing is
downloaded until you say so. If there's a newer version, a prompt opens over the title screen:
"Gamblin Time x.y.z is available", your installed version and the start of the release notes.

- **Update now** downloads it with a progress bar, checks it (checksum, and that the jar really is
  Gamblin Time x.y.z) and keeps it in your mods folder as `minigames-x.y.z.jar.pending`. The prompt
  then says "Update downloaded" and offers **Restart now**, which closes Minecraft normally; the
  new jar is swapped in as it closes. Open Minecraft again from your launcher to finish (the mod
  can't reopen the launcher for you). If you pick **Later**, it installs the next time you close
  the game; Settings shows "Downloaded x.y.z, restart to install" with a Restart now button.
- **Later** (or Esc) closes the prompt; you're asked again on the next launch.
- **Skip this version** stops the launch prompt for that one version (stored in
  `config/minigames.json` as `skippedVersion`); a newer version still asks.

If you're already in a world when the check finishes, the prompt doesn't cover your game: a
notice says "Gamblin Time x.y.z is available, open the Gamblin Time menu to update", and Settings shows an
**Update** button that opens the prompt. "Check now" in Settings checks right away and opens the
prompt when it finds something. If a download fails, the prompt shows why, with Try again / Close.

To publish an update: set `version` in `minigames-mod/gradle.properties` and push, then on GitHub go
to **Actions > Release > Run workflow**, which builds and publishes `v<version>` as a release with
the jar attached.

## Good to know

- Players are identified by their Minecraft username. The relay doesn't verify accounts, so use the
  optional key if you don't want others joining your relay.
- Traffic between the mod and the relay isn't encrypted. Only game moves and usernames are sent.
