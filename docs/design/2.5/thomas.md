# BentoBar 2.5: more for Thomas, a game, and the access asked up front

## The request (Alex, 2026-12-12)

After trying 2.4.0 on a Googlebook: a reindeer should come now and then and chase Thomas; when Thomas is sent home,
Santa should come with his sleigh to pick him up; Thomas should shovel snow away and sometimes build a snowman; there
should be options for these; Thomas should become a little puzzle game when that is switched on, of the kind where
walkers keep walking and you give them jobs to bring them home; and "it wasn't clear we need to enable over other apps,
can you ensure we ask the user for that permission up front".

Asked where the game should play, he chose **its own window** (way B): the effects drawn over other apps never take a
click, as in 2.4. "Go ahead and then deploy to Play and the XPS."

## What 2.5.0 is

1. **The reindeer drops by.** Now and then, while Thomas visits, a reindeer trots in along the taskbar and chases him
   up a side; it gives up and trots off, and he slides down again.
2. **Santa picks Thomas up.** Every visit ends with Santa's sleigh: it comes down a side, along the taskbar to Thomas,
   he hops in, and it flies off up the other side. This replaces walking off a side.
3. **Thomas shovels the drift.** Now and then, with a drift on the taskbar, he clears a stretch of it with a shovel.
4. **Thomas builds a snowman.** Now and then he rolls one up on the taskbar; it stays after he has gone home and melts
   slowly.
5. **Play with Thomas**, a small puzzle game of our own in its own BentoBar window, opened from Holiday cheer's menu:
   elves drop in and keep walking, and you give single elves jobs so that enough of them reach Santa's sleigh.
6. **The access asked up front.** Adding Holiday cheer asks for "Display over other apps" at once, the bar's menu leads
   with the ask whenever it is missing, and allowing it switches the main effects on so that something shows.

1 to 4 run in the 2.4 effect windows, with the same rules: edges only, no click, opacity 0.8, each window up only while
something is drawn in it, paused for a full-screen app, a panel, the keyboard, Presenting and No animations. 5 is an
ordinary app window; it needs no access and draws nothing over other apps. Nothing changes for the accessibility
service, its disclosure or Play's declaration.

## Thomas's new acts

Their numbers, state machines, drawings and strings are `docs/design/2.5/acts.md`. In short:

- **One act at a time**, and only while Thomas stands or walks on the ground away from the edges (the reindeer also
  while he waves from a side); never during a climb, a slide, a sit or a nap, and never once Santa is coming. After an
  act his round goes on with the leg it interrupted.
- **Their clocks are Thomas's own time**: they stand still while the effects are paused, so nothing fires the moment
  they come back. Reindeer every 4 to 7 minutes; the first snowman 3 to 6 minutes into a visit, then 8 to 12 minutes
  after the last and only while none stands; shovelling not in a visit's first minute, at most every 4 minutes, and
  only over a stretch of drift deeper than 4 dp.
- **Santa ends every visit** that is seen (sent home from the menu, or the visit's time running out); a visit nobody
  would see ends at once, as in 2.4. While he is on his way the Thomas line says "Going home" and stays ticked until the
  sleigh has gone. Santa ends any other act kindly (the reindeer turns back, the shovel goes, a half-built snowman stays
  as it is).
- **Everything stays inside the 2.4 windows**: the sleigh comes down a side, along the 56 dp band just above the ground
  (its tallest point stays under the band's top), and up the other side. The snowman stands 0.11 of the width from a
  side, never over the taskbar's middle third, and melts over 20 minutes once Thomas has gone or the snow stops, only
  while it is drawn. A ground that moves carries everyone on it.
- **Options**: "Reindeer drops by", "Shovels the drift" and "Builds a snowman", each on by default, under Thomas in
  the menu (while he is on) and in the item's options (always, with a line of help each).

### Where they live (pure, unit-tested, no Android types)

- `bar/ElfRules.kt`: Thomas gains the acts' phases and poses (run, surprised, cling, hop, ride, cheer, push, pack,
  lift, reach, shovel), the act clocks, and the hooks the others call (`goHome` now waits for the sleigh).
- `bar/ReindeerRules.kt` (the chasing reindeer), `bar/SleighRules.kt` (Santa's sleigh, its team and its path),
  `bar/SnowmanRules.kt` (the balls, the build, the melt): each a small state machine stepped in the same 0.05 s slices.
- `bar/SnowRules.kt`: the drift gives up snow where a shovel or a rolling ball takes it (`take(from, to, keep)`).
- `bar/HolidayPaint.kt` draws the new characters; `bar/HolidayLayer.kt` makes and steps them and gives their boxes to
  `HolidayLayerRules` (a window is up while any of them is drawn in it; 30 frames a second while any moves, a standing
  snowman alone like the drift).
- Debug builds: `holiday stage deer|santa|shovel|snowman` start each act now (as 2.4's `nap`).

## Play with Thomas

Its own spec is `docs/design/2.5/game.md`: the rules, the eight levels as data, the controls, the window, the
strings and the order to cut in. Where it meets the rest of BentoBar:

- **Opened** by Holiday cheer's menu line **Play with Thomas** (last before the note, `Sym.SPORTS_ESPORTS`) and by a button of the same words in the item's options, both only while
  the type is offered (1 December to 6 January). It is an activity of BentoBar's (`game/GameActivity`, not exported,
  its own task and `taskAffinity`, so it opens in a window of its own beside the settings window, titled "To the
  sleigh"), started in-process like every other launch (`Env.launch`); the bar's menu closes first.
- **Its look** is the settings window's (`SettingsTheme`, `Bento.colors`, `BentoButton`, `Keycap`); the level itself is
  drawn on a canvas.
- **Pure**: `game/GameRules.kt` and `game/Levels.kt` hold the rules and the levels with no Android types (unit tests in
  `app/src/test`); the window, the frame loop and the drawing are Android's (Compose tests in `testComposeTest`).
- **Frames** run only while the window is visible, focused and a round is running; losing the focus pauses the round.
  "No animations" keeps the game playable and drops its decorative snow and particles.

## The access, up front

Today every effect but the confetti starts off, and the ask is a line at the top of the bar's menu only once one of them
is ticked: easy to miss, and a ticked effect that shows nothing looks broken.

- **On adding.** When Holiday cheer is added in the settings window (the library's +, a drop from the library onto the
  list or the preview) while Android has not given "Display over other apps", the new item is selected and the panel
  turns to its options, as a click on its row would; the options lead with the amber access notice (`NoticeLine`, its
  one `ButtonKind.WARN` button "Allow", `Accesses.open(…, Access.OVERLAY)`). An item added any other way (a pasted
  layout, a restore, the debug hook) turns nothing.
- **Whenever it is missing.** `HolidayItem.wantsNow(item, Access.OVERLAY)` is true whenever the access is missing, not
  only while an effect that needs it is on: the item's options and the bar's menu both lead with the notice and Allow,
  in the season. Setup's row stays as it is.
- **Allowing does something.** Holiday cheer's own Allow (in the options or the menu) sets `HolidayChoices.asked` (the
  device's, never in a layout). When the access is next found given (the settings window's `SetupState`, or the
  layer's `decide`) while `asked` is set and none of snow in the bar, snow down the sides, Thomas and the lights is on,
  it switches on **Snow down the sides** and **Thomas the elf**, once, and clears `asked`; with anything on already it
  only clears it. Found given without that press (Setup's own row, Android's settings), nothing is switched on. The
  item leaving the layout clears `asked`. Details and strings: `acts.md`, "The ask up front".

## What is kept, and where

The new switches are the device's, beside 2.4's in `holiday.json` (`data/HolidayChoices.kt`), with defaults that keep a
copied layout from turning anything on: `deer = true`, `shovel = true`, `snowman = true`, `asked = false` (they only act while Thomas
visits, which is off by default). The game keeps which levels are done, on this device only, in the no-backup directory
(`game.json`, beside `holiday.json`); nothing else of a game is kept, nothing is sent, and it makes no sound.

## Not in it

- No act, sleigh or snowman leaves the edge windows; nothing crosses the middle of the screen.
- No sound, no network, no score sent anywhere, no screen-reader play of the game (its window's own controls are
  reachable and labelled; the playing field is a picture).
- The game is not on the screen's edges and takes no input from over other apps.
- No new access, no change to the accessibility service.

## On a device before release (docs/RELEASING.md gains these)

- The reindeer chase, Santa's pickup (sent home from the menu, and a ten-minute visit running out), shovelling and the
  snowman on a Googlebook with the taskbar shown and auto-hidden; the snowman still standing and melting after Thomas
  has gone.
- Play with Thomas: opens from the menu in its own window, resizes, pauses when it loses the focus, levels 1 to 3 won
  with the mouse and with touch; progress kept across a restart.
- A fresh install: adding Holiday cheer turns to its options with Allow; allowing switches on snow down the sides and
  Thomas.
