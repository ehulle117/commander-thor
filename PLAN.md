# Commander Thor — Plan

An Android app for 4-player Magic: The Gathering Commander games (you vs. 3 AI
opponents), designed for the AYN Thor's two screens and usable on other
dual-screen Android handhelds. Users can import their own decklists and pick
from a built-in library of Commander precons.

Status: **Phase 6 done**; v0.2.0 released 2026-12-21 after controller-only games on the Thor. v0.1.1 is [released](https://github.com/ehulle117/commander-thor/releases/tag/v0.1.1), signed with the release key; tested on the Thor by injected controller input (2026-12-20). v1 is feature-complete. Phase 0 results are in [spikes/phase0/README.md](spikes/phase0/README.md).

---

## 1. Goals and non-goals

**Goals (v1)**
- Offline 4-player Commander: 1 human + 3 AI, full rules enforcement.
- Uses both screens: the battlefield on top, your hand and your choices on the bottom.
- Works with the Thor's buttons and stick, and with touch on both screens.
- Deck import: paste text, or a file (`.txt`, `.dck`, `.dek`, Moxfield/Archidekt export).
- Built-in precon library covering nearly all Commander precons.
- Still works on a single-screen phone (both panes on one screen).

**Non-goals for v1** (add only if wanted later)
- Online or local multiplayer between humans (planned for later: Phase 7, §11).
- A deck builder beyond import plus basic edits (swap commander, add or remove cards).
- Formats other than Commander.
- Shipping card art inside the app (see §6).

## 2. The key decision: don't write a rules engine

Magic has more than 30,000 unique cards. Writing a rules engine and AI for them
would take years. Two mature open-source engines already exist:

| | **Forge** (Card-Forge/forge) | **XMage** (magefree/mage) |
|---|---|---|
| License | GPL-3.0 | MIT |
| Runs on Android today | **Yes**: ships `forge-gui-android` | No: client/server on desktop JVM |
| Commander + multiplayer AI | Yes | Yes |
| Card coverage | ~34,500 card scripts | Similar |
| Commander precons included | **184** `.dck` files in `forge-gui/res/quest/commanderprecons` | No |
| Deck text parser | `forge.deck.DeckRecognizer` | Yes |
| Activity | Pushed 2026-12-20, release 2.0.16 on 2026-11-11 | Pushed 2026-12-20 |

**Decision: embed Forge's engine (`forge-core`, `forge-game`, `forge-ai`, and the
non-UI parts of `forge-gui`) and write our own dual-screen UI.**

Your complaints about Forge were about its app, not its rules engine. We keep the
engine and replace everything you see. Forge's UI already sits behind interfaces
(`forge.gui.interfaces.IGuiBase`, `forge.gui.interfaces.IGuiGame`,
`forge.gamemodes.match.AbstractGuiGame`), so a new front end plugs in where
Forge's desktop and mobile UIs do.

Consequence: **Commander Thor must be GPL-3.0**, with its source kept public
(it already is).

*Fallback:* an XMage client that connects to a server, such as the Playmat/XMage
server already running on Tars. It would be online-only, so it stays a v2 option.

## 3. Architecture

```
┌───────────────────────── Android app (Kotlin) ─────────────────────────┐
│  UI: Jetpack Compose                                                     │
│   ├─ TopScreen    : 4-player battlefield, life totals, stack, log        │
│   └─ BottomScreen : your hand, prompts/choices, mana, zoomed card       │
│  ComposeGuiGame : implements IGuiGame → maps engine prompts to UI state │
│  DeckRepository : imported decks + precons (.dck files in app storage)  │
│  CardImages     : Scryfall fetch-on-demand + disk cache                 │
├──────────────────────────────────────────────────────────────────────────┤
│  Forge engine (Java libraries, Maven): forge-core, forge-game, forge-ai │
│  + Forge res/ (card scripts, editions, precons) unpacked on first run   │
└──────────────────────────────────────────────────────────────────────────┘
```

- **Language and UI:** Kotlin, Jetpack Compose, one Gradle module. Forge is a
  dependency built from a pinned git tag (start with `forge-2.0.16`). We do not
  copy its source into this repo.
- **Threading:** the engine runs on its own thread and blocks waiting for player
  input (that is how `PlayerControllerHuman` works). `ComposeGuiGame` posts each
  prompt to a `StateFlow`, and the UI completes it. Forge's mobile UI already
  works this way, so we can borrow its approach.
- **Storage:** decks are plain `.dck` files (Forge's format), so there is no
  database. Settings use DataStore.
- **Min SDK:** Android 13 (the Thor ships with it). Older devices are YAGNI for now.

## 4. Dual-screen design

Thor screens: top **6" 1920×1080, 120 Hz**; bottom **3.92" 1240×1080 (near-square), 60 Hz**.

**How we use two screens:** the main `Activity` runs on the top display. A
`Presentation` (Android's API for drawing on a secondary display) draws the
bottom screen. We find it with `DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)`.
Both screens read the same view model.

- **Second display found:** the top screen shows the board and the bottom shows
  the hand and controls.
- **No second display** (a phone, or the Thor's bottom screen off): one screen,
  split into two panes, with the hand as a bottom sheet.
- **Touch on the bottom screen:** tested in Phase 0. A `Presentation` on
  display 4 receives real multi-touch, so no fallback is needed.

**Top screen (board):** your battlefield across the bottom half. The three
opponents sit in a row on top, each with life, commander damage, poison, cards
in hand, and library size. In the middle are the stack and the active phase.
Tapping a permanent zooms it on the bottom screen.

**Bottom screen (you):** your hand as a fan, then the current prompt ("Choose
targets", "Declare attackers", and so on) with large buttons: OK, Cancel, Pass
priority, End turn. It also shows the mana pool, your command zone, and the
zoomed card.

**Controls:** D-pad or stick moves focus. A confirms, B cancels or goes back.
X passes priority, Y zooms. L1/R1 switch zones. Start opens the menu. Touch
works everywhere.

Phase 6 ([§10](#10-phase-6-visual-redesign)) redesigns both screens; the
mockups supersede the layout described here where they differ.

**Pace:** AI turns in 4-player games are slow to watch. Add an "auto-yield"
setting (Forge supports it) and a log you can read on the top screen.

## 5. Decks

**Precons (built in):** Forge's 184 Commander precon `.dck` files ship inside
Forge's resources, so we get them for free and they update with each Forge
release. For comparison, MTGJSON's `DeckList.json` has **206** "Commander Deck"
entries, up to Nov 2026. Some of those are Collector's Edition duplicates of the
same list. A one-off script in Phase 3 compares the two and fills real gaps from
MTGJSON, converting each deck to `.dck`.

**User decks (import):**
1. Paste text or pick a file. The text goes to Forge's `DeckRecognizer`, which
   reads `1 Sol Ring` style lines, with or without set codes, and section
   headers such as `Commander` and `Sideboard`.
2. We show an import report listing unknown cards and cards with no Forge script
   (unimplemented cards), then let the user fix or drop them.
3. We check Commander legality: 100 cards, singleton, color identity, and the
   commander is legendary or "can be your commander". Forge already has this
   check (`DeckFormat.Commander`).
4. Optional later: import from a Moxfield or Archidekt URL using their public
   deck JSON. Pasting the exported text covers the same need first.

**Opponents:** each AI seat picks a random precon, or one the user chooses.

## 6. Card images and IP

- **Don't bundle images.** Fetch them on demand from the Scryfall API by set and
  collector number. Cache them on disk, and offer an optional "download images
  for my decks" button. Follow Scryfall's rules: a User-Agent header, under
  10 requests per second, and image URLs must not be changed.
- **Card frames when offline:** if an image hasn't been cached, draw a plain
  text card (name, cost, type, P/T, rules text) from Forge's card data.
- This is a free, non-commercial fan project in the spirit of WotC's Fan Content
  Policy. No WotC logos, no Play Store listing that uses "Magic: The Gathering"
  branding, and no paid features. Distribute it through GitHub releases and
  Obtainium, as with the other Thor apps.

## 7. Phases

Each phase ends with something runnable on the Thor.

| # | Phase | Done when |
|---|---|---|
| 0 | **Spikes** (de-risk) | (a) Forge's engine runs a full 4-AI Commander game headless inside an Android app on the Thor, and we record the turn times. (b) A `Presentation` on the Thor's bottom screen receives touch. **Done 2026-12-20: both pass.** Release build: 1.4 s per AI turn on average, 6.5 s at worst, 367 MB of a 512 MB heap. |
| 1 | **Skeleton** | Gradle project, Forge dependency pinned, resources unpacked, GitHub Actions builds a release APK. **Done 2026-12-20:** the card bundle is 23 MB (not 473 MB), and on the Thor it unpacks in 0.4 s and loads 33,943 cards in 4.3 s. |
| 2 | **Playable game, ugly UI** | 1 human vs. 3 AI using 4 precons. Every engine prompt (`IGuiGame` methods) gets a basic Compose UI. You can finish a game. **Done 2026-12-20:** a 47-turn game (20 min) ran to game over on a dual-display emulator with no crashes. Tested: mulligan, lands, casting the commander, auto mana payment, targeting (equip), attacking a chosen player, triggers, choice and vote dialogs, reveals, yes/no, discard to hand size, no-block. On the Thor: start, mulligan, AI turns, land, casting. Not yet tested: blocking with a creature, damage split, ordering, number input, paying mana by tapping lands. AI choices ("X picked White") each need an OK, as in Forge's desktop app; Phase 5 can make them non-blocking. |
| 3 | **Decks** | Precon browser, text/file import with a report, legality check, choosing opponents' decks. **Done 2026-12-20:** a deck list with search and color filters (bottom screen) and the full decklist with its legality (top screen). Import by paste or file: plain text, Arena (`Commander`/`Deck` headers), MTGO text (commander last) and `.dek`, Moxfield (`(SET) 123 *F*`), Archidekt (`1x … [Commander{top}]`) and Forge `.dck`. The report lists cards Forge doesn't have and lets you pick a commander when none was marked. Every seat takes a precon or an imported deck; AI seats default to random precons. All 184 precons pass Forge's Commander check. MTGJSON lists 206 Commander decks; besides Collector's Edition duplicates and naming differences, Forge lacks only two Secret Lair decks (*20 Ways to Win*, *Everyone's Invited!*), so no gap-filling script was needed. Tested on the emulator; the on-screen keyboard and file picker are not yet tested on the Thor. Compose dialogs don't show on the bottom screen (a Presentation), so confirmations there are two-tap buttons. |
| 4 | **Dual-screen UX** | The board and hand layouts from §4, focus navigation with the controller, card zoom, Scryfall images with a cache. **Done 2026-12-20:** top screen: opponents in a row, turn/phase/stack strip, your battlefield, and the log (or a graveyard/exile list). Bottom screen: message, OK/Cancel/Quit, and your hand as card images. Controller focus is our own (`Nav.kt`): the two screens are separate windows, so Compose focus can't move between them. The D-pad (hat axis, left stick, or D-pad keys) moves to the nearest item and crosses screens at the edges. A selects, B cancels/backs out, X is OK/pass, Y zooms a card (image + rules text), L1/R1 jump to the top/bottom screen, Start jumps to Quit. Touching hides the focus ring. Images: Scryfall by set and collector number (falling back to the name), one request at a time, 120 ms apart, cached in the app cache; offline and tokens fall back to text tiles. Tested on the emulator with key events: lobby, deck picker, mulligan, coin toss, playing a land, casting and paying mana from the top screen, discard, graveyard panel, a reveal prompt, quitting. **Not tested:** anything on the Thor, including the hat D-pad and stick (the emulator can't inject axis motion), and the bottom display's real density. Known: in touch mode Android eats the first D-pad *key* to leave touch mode (the Thor's hat D-pad isn't a key, so it shouldn't apply there). Deferred: the "download images for my decks" button. |
| 5 | **Polish** | Auto-yield and game speed, save and resume a game in progress, a single-screen layout for phones, a release APK on GitHub. **Done 2026-12-20:** Settings (lobby): *auto-pass when I can't respond* (Forge's no-actions auto-pass, on by default; it passes your own main phase too when nothing is castable, attacks still ask), *stop at opponents' end steps* (for instants), and *fast mode* (drops Forge's 200 ms step / 400 ms resolve pauses; AI thinking time is unchanged). Save/resume: saved whenever you have priority with an empty stack (in practice your main phases) using Forge's `GameState` board dump plus commander tax and commander damage; resumed from the lobby as a Puzzle-type game with Commander rules, which skips the coin toss and mulligans. Quit gives the game up; closing the app keeps it. Lost on resume: anything after your last main phase, "until end of turn" effects, delayed triggers, AI memory, players already out; manifested/cloaked cards come back plain face-down (Forge crashes restoring them). One screen: board and the bottom-screen panel side by side (60/40), the log hidden when the board is narrow. Release: `release.yml` publishes a signed APK on a `v*` tag, with the key from repository secrets. Tested on the emulator: resume after force-stop matched turn, life, hands, libraries, boards, commander tax and damage, then played on 24 turns; end-step stop; settings and phone layout with the controller. v0.1.0 published 2026-12-20, signer `CN=Commander Thor` (SHA-256 45:43:FB:29…83:2B). **Not tested:** anything on the Thor, a real phone. |
| 6 | **Visual redesign** | The table on the top screen, your cockpit on the bottom: a theme of our own, card-image tiles, playable/legal highlighting, arrows for targets and attacks, and a bottom screen that explains each choice. Steps and checks in [§10](#10-phase-6-visual-redesign). |
| 7 | **Human multiplayer** | 2–4 people on their own devices running Commander Thor, over the same Wi-Fi or Tailscale, with AI in the empty seats. Steps and checks in [§11](#11-phase-7-human-multiplayer). |

## 8. Risks and open questions

| Risk | Mitigation |
|---|---|
| Forge's AI is slow with 4 players on a phone CPU | Measured in Phase 0: a 0.95 s median turn and 6.5 s worst, in release builds only (debug builds are 6 to 10 times slower). Add a "thinking…" indicator and auto-yield. |
| Heap is tight (367 of 512 MB in an AI-only game) | Keep the card image cache small or off the Java heap. Phase 4: bitmaps are off the Java heap (60 cached); Java heap 188 MB in use mid-game on the emulator. Re-measure on the Thor. |
| Thor buttons: Android turns unhandled B into Back (closing the app), the D-pad arrives as hat axes, and key focus follows the last-touched screen | Consume every gamepad key. Handle hat axes. Send keys from both windows to one handler. See the Phase 0 results. |
| Forge `res/` is 473 MB and about 57k files | Phase 1: copy only the folders Commander needs and unpack them on first run. Build archives with `COPYFILE_DISABLE=1` (macOS `._*` files break Forge). |
| Forge's internal APIs change between releases | Pin a tag. Upgrade on purpose, with a smoke-test game in CI. |
| `forge-gui` pulls in desktop-only code | `forge-gui-android` already builds it for Android, so copy its Gradle setup. |
| Bottom-screen touch input differs between devices | Works on the Thor with `Presentation` (Phase 0, including multi-touch). Other devices use the single-screen fallback. |
| GPL-3.0 obligations | The repo stays public under GPL-3.0, and the APK links to the source. |
| Unimplemented or new cards in user decks | The import report flags them. Card support updates when we bump the Forge tag. |

## 9. Decisions (made 2026-12-20)

1. **Opponents:** v1 is 3 AI only. Human multiplayer comes later, as a phase after Phase 5.
2. **Engine:** Forge's engine with our own UI. Playing offline is a requirement, which rules out the XMage client.
3. **Devices:** test on the AYN Thor only. Other devices rely on the single-screen fallback.

**Phase 7 decisions (2026-12-21):** friends play on Commander Thor itself (not
desktop Forge, not pass-and-play); devices reach each other on the same Wi-Fi or
over Tailscale, with no server of ours and nothing opened to the internet; empty
seats can be AI.

## 10. Phase 6: visual redesign

Mockups (both screens, at real Thor pixels): main phase, choosing a target, and
declaring attackers, on a private design canvas
(https://claude.ai/artifact/FPfy7SXng5uAMJsAjKxwG2, visible only to the owner).
Playmat (an XMage web client) was the reference for how play *works*: arrows
for targets and attacks, one main button named for what it does, lands grouped
with an untapped count. The look is deliberately our own.

**Look.** Ground slate navy `#0E1322`, surfaces `#161D31`/`#1E2740`, text
`#E8ECF4`, secondary `#9AA6BF`. Each colour has one meaning:

| Colour | Means |
|---|---|
| Teal `#3AD6B9` | You can act on it: a playable card, a legal target, the main button |
| White ring | Controller focus |
| Coral `#FF6B5A` | Combat: attackers, arrows, incoming damage |
| Grey | Status only: tapped, summoning sick, not playable |

Card colour identity shows as a band on each tile. Headings and numbers in
Sora, body text in IBM Plex Sans; both are OFL, bundled in `res/font` so the
app stays offline. Labels in sentence case.

**Steps.** Each step ships on its own, is tested on the Thor with the real
controller, and keeps the phone (single-screen) layout working.

1. **Theme.** `Theme.kt`: the colours, fonts and type sizes above, applied to
   the lobby, deck picker, settings and game screens. No layout changes yet. **Done 2026-12-20:**
   `Ink` colours and `AppTheme` (Material colour scheme + typography: Sora
   semibold for display/headline/title, Plex for body/label) replace every
   ad-hoc colour; variable fonts load per weight. Checked on the emulator
   (lobby and a game); not yet on the Thor. Launcher icon added: an original
   fanned hand with a crowned teal commander card, adaptive with a themed
   (monochrome) layer.
2. **Card tiles.** One `CardTile` used everywhere: the Scryfall image
   (already cached by `Images.kt`), colour band, power/toughness badge, tapped
   cards turned sideways, a mark for summoning sickness, counters. Lands
   grouped as chips with "N untapped of M". Text-only fallback when offline.
   **Done 2026-12-21, changed:** board tiles are text (colour band, name,
   status, P/T badge), not images, as in the mockups: at the table's size an
   image is unreadable, and it avoids ~40 Scryfall fetches. Tapped tiles tilt
   and fade. Images stay on hand cards, the details panel and the Y view.
3. **Top screen: the table.** Opponent panels (life large, hand, library,
   graveyard, commander tax, their board), a turn bar with all seven phases
   and the stack, your board with the command zone showing the cost to cast
   your commander now (base + tax). The log moves to the bottom screen.
   **Done 2026-12-21.** Forge's commander view keeps a stale zone once the
   commander leaves the command zone, so that case shows "next cast N" only.
4. **Bottom screen: the cockpit.** The prompt as a context line, a headline
   and buttons named by Forge's button text with their controller letter.
   Playable cards in teal from Forge's `getActionableCards` (behind
   `UI_SHOW_ACTIONABLE_HIGHLIGHTS`), the rest dimmed. A details panel that
   follows focus replaces the Y zoom (Y then opens a full-screen view). Tabs
   for Hand, Log, Graveyard and Exile on L2/R2.
   **Done 2026-12-21.** Highlights come from Forge's own selection
   (`isActionable`, filled when the pref is on); `setSelection` now bumps the
   board. Playable cards sort first in the hand. Forge's priority status text
   ("Priority: You Turn: 3 …") is replaced by a plain headline. The details
   panel shows on screens 480dp wide or more (the Thor), not on a phone.
5. **Targeting.** While a prompt asks for targets: legal targets glow teal on
   the table and everything else dims; the bottom screen lists the legal
   targets by player (the D-pad works in either place) and the buttons name
   the result ("Exile Ghired", "No target"). An overlay on the top screen draws
   a dotted arrow from the source to the focused target, and each stack item
   draws arrows to its targets (`StackItemView.getTargetCards/Players`). Arrow
   ends come from the rectangles `Nav.kt` already records for every target.
   **Done 2026-12-21**, except buttons named for the result: they keep
   Forge's labels. A spell cast from your hand draws its arrow from your own
   panel.
6. **Combat.** Declaring attackers: one row per creature on the bottom
   screen, A toggles it, left/right picks the player it attacks (Forge's
   `InputAttack`: select the defender, then the creature), Y sends everything
   at one player, and a forecast shows each opponent's life if unblocked.
   Coral arrows from attackers to the defending player's panel come from
   `CombatView`. Blocking on opponents' turns uses the same rows (Forge's
   `InputBlock`: select the attacker, then your blocker), with arrows back to
   the attacker.
   **Done 2026-12-21**, except Y "everything at one player": Forge's B
   (Alpha strike) already does that for the chosen player. Forge doesn't
   refresh its combat view during declaration (blocks sit in "planned blockers"
   until locked in), so the board reads declared blocks from the engine's live
   combat while blocking.
7. **Release v0.2.0** after a full game on the Thor with the controller only.

**Checked while building** (emulator, 2026-12-21, injected controller input):

- Playable highlights: no separate path needed; turning on
  `UI_SHOW_ACTIONABLE_HIGHLIGHTS` makes Forge fill `isActionable`. Lands that
  can pay light up during payment too.
- Reassigning an attacker: works (pick the new player, then the attacker).
- Targeting from the list and on the table, and the stack's target arrows.
- Blocking: see the Thor check below.

**Checked on the Thor** (2026-12-21, release build, injected controller input,
two games — one played to the end, lost on turn 44):

- Deck pick, mulligan, lands (incl. the land/cycling choice), discard, casting
  from hand, from the command zone and from exile (adventure), auto-pay,
  choice and ability-order dialogs, targeting from the list, attacking with
  arrow and forecast, Hand/Log/Graveyard/Exile tabs, the details panel. The
  bottom screen's density is fine.
- Blocking: the block shows on both screens (row "Blocking", dotted coral
  arrow), A again removes it, X confirms. The first try showed nothing:
  refreshing Forge's combat view wasn't enough, so the board now reads
  declared blocks from the engine.
- Fixed from the test: arrows skip cards scrolled out of view; castable cards
  in the Exile/Graveyard tabs light up; targeting headlines keep only
  "Card: Select target …"; command-zone bookkeeping effects ("X's Adventure")
  are hidden; the details hint names Y.
- L2/R2: the Thor's physical triggers switch tabs (checked by the user).
- Launch focus: the first D-pad press on a fresh launch lands on Resume. (An
  earlier report of it landing on the "You" row came from the test sending
  R1 then Down.)

## 11. Phase 7: human multiplayer

**Goal:** one player hosts a 4-seat Commander game; 1–3 friends join from their
own Android devices running Commander Thor; empty seats are AI. Everyone plays
with the same table and cockpit UI they have in single-player.

**How (Forge already has it):** Forge's desktop and mobile apps play online with
Forge's own protocol: one device *hosts* (`FServerManager`, a Netty TCP server on
port 36743) and runs the engine and the AI; the others *join* (`FGameClient`) and
only draw views and send answers. Both Forge UIs do this by extending
`NetworkGuiGame` instead of `AbstractGuiGame`, which is the class our
`ComposeGuiGame` extends today. The server already handles seats and decks
(`ServerGameLobby`), hidden hands (each client gets only its own player's
views), a class allow-list for what it deserializes (`WireClassFilter`), and a
300 s window to reconnect. So Phase 7 is mostly wiring and UI, not netcode.

**The catch:** our UI reads engine internals that exist only on the device
running the engine: 13 places use `PlayerControllerHuman.inputQueue`, the
`Input*` classes (to tell targeting from attacking from blocking),
`InputSelectTargets`' source by reflection, and the live `Combat` for
declared blocks. A joined device has none of these. Those reads must move to
what reaches every device: the prompt, the buttons, `Selection`, and the view
objects (`CombatView`'s planned blockers, the stack's targets).

**Steps** (each ends runnable; tested on two emulators on the Mac first, the
host on the `thor` AVD, a client on a phone AVD, connected through the host's
`10.0.2.2`/adb forwarding):

1. **Spike: Netty in the APK.** Stop excluding `io.netty` (only the modules
   Forge's net code uses, not `netty-all`), host a game on one emulator, join
   from the other with a hard-coded address, reach the first mulligan on both.
   Record the APK size, the host's heap with one remote player, and the time
   from an answer on the client to the engine acting on it. Stop and rethink if
   Netty or Java serialization fails on Android 13.

   **Done 2026-12-21: it works.** The Thor hosted; the `thor` emulator joined
   over Wi-Fi (192.168.8.x), sent its deck and readied; the game started with
   2 AI, both sides reached the mulligan seeing only their own hand, and the
   joined player kept and played a land the host saw. Spike code: `Net.kt`,
   driven by the test hook (`host:`, `join:`, `netstart`, plus `netlog` and
   `threads` for debugging). Numbers:
   - APK 60.8 → 62.7 MB with Netty's buffer, codec, common, handler,
     resolver and transport modules (4.1.115, as forge-gui pins); Jetty stays
     out (UPnP set to never).
   - Host heap at the mulligan with one remote player: 155 MB Java heap.
   - Client answer to engine acting: about 0.1 s on Wi-Fi (send and receive
     log times, corrected for the two clocks' 1.5 s offset).
   - The Thor reports its Tailscale address (100.x) beside Wi-Fi; joining over
     Tailscale is not tried yet.

   Found and fixed:
   - Forge's wire filter refuses Kotlin's own collections (`EmptyList`), so a
     joined device's answer was dropped and the host waited forever. Every
     answer `ComposeGuiGame` returns is now a `java.util` list or map.
   - The lobby's games asked for the "AI can't play these cards" list (on the
     joined device too); our `HostedMatch` now turns it off, as single-player does.
   - `ComposeGuiGame` now extends `NetworkGuiGame` (single-player re-checked).

   Seen, for later steps: the joined device's mode is always "Waiting", so it
   shows Forge's raw "Priority: …" text and no highlights (step 2); it stops at
   upkeep and draw, so our skip-phase setting doesn't reach it (cause not
   checked yet); both players are called "You" (step 3's name setting).
2. **UI without engine internals.** Replace the 13 reads above with view data,
   in single-player too, so there is one code path. The mode comes from the
   `Selection` and buttons Forge sends (targets present = targeting; Forge's
   attack/block prompts carry their own button labels); declared blocks from
   `CombatView` planned blockers. Single-player must behave as in v0.2.0:
   re-run the Phase 6 checks (highlights, targeting arrows, attack rows, block
   rows) on the emulator.

   **Done 2026-12-21.** The board reads only what a joined device also gets:
   the mode from the prompt, buttons, `Selection` and phase (`Board.mode`);
   the targeting source from Forge's `setCard`; declared blocks from the
   view's planned blockers. Three host-side fixes made those reach the view:
   - `CtMatch` (every game we host) refreshes the combat view on each
     `GameEventCombatChanged`, so planned blocks show as they're declared.
   - A joined device sends its settings and stops to the host at
     `openView` (`seedYieldStateOnHost`, as Forge's own apps do). Without it
     the host stopped the joined player at every step and showed no
     playable marks. Settings changed mid-game reach the host next game.
   - The prompt and buttons now trigger a board re-read.
   Only save/resume still reads the engine (host only, single-player only).

   Checked: single-player on the emulator (priority marks, Bolt targeting
   with "Lightning Bolt:" headline, auto-pay, attack, a declared block drawn
   with its arrow). Network with two emulators (the Thor was unplugged):
   26 turns with both humans and 2 AI; the joined player played lands,
   cast and paid, attacked, answered a trigger and a target prompt, and
   blocked an AI attack, seen on both devices. Not checked on the Thor.
   Seen: an animated land attacking gets no arrow (lands aren't tiles); the
   test hook's `setboard:` (Forge's board-state format) didn't apply while a
   joined player was mid-turn.
3. **Host and Join in the lobby.**
   - *Host game:* the seat list gains a third kind of seat, *Open (a friend)*,
     next to You and AI. The host sees its addresses to read out: Wi-Fi IP,
     and Tailscale's `100.x` address when present. Start is enabled once every
     open seat is filled; a friend who leaves the lobby frees the seat.
   - *Join game:* type the host's address (the last few are remembered),
     then pick your deck from your own library, precons or imports. The deck
     goes to the host, which checks it the same way as for its own.
   - Both devices must run the same app version (it pins the Forge version and
     the protocol); a mismatch is refused with a message naming both versions.
   - Names: a player name setting (Forge needs one per seat), default the
     device name.

   **Done 2026-12-21.** The deck picker for an AI seat offers *A friend*;
   with one or more friend seats, Setup shows *Host game*, which opens the
   Hosting screen (addresses, live seats, Start, Cancel). *Join a game* has
   your deck, the address field and the last 4 addresses; the port is
   Forge's 36743 unless typed. Names come from Settings (default: the
   device's name) and are used only in network games; single-player keeps
   "You". Versions: a joined device states its app version in Forge's
   chat, and a different one gets refused with both versions named (Forge's
   own check only warns, and reports "GIT" on Android). A joined device's
   game screen opens when the game starts, not on connecting. When the host
   quits or cancels, it tells joined devices ("The host ended the game."),
   since Forge's client would otherwise keep trying to reconnect.

   Checked on two emulators, all by controller except typing (the bottom
   screen's keyboard doesn't take `adb input`, so the test hook sets the
   name and a remembered address): host, join, the host's seat list
   filling in, Start, both devices in the game with their names; a friend
   leaving frees the seat; host quitting mid-game; a 0.2.9-test build
   refused. Not checked: the Thor, Tailscale, two friend seats at once.
4. **Playing over the network.** The joined device uses the same table and
   cockpit, seated at the bottom of its own table. While another human is
   thinking, the cockpit says whose decision it is ("Waiting for Sam: blockers").
   Keep the screen on during a game. Host quits or drops: the game ends for
   everyone with a message. A friend drops: their seat waits up to Forge's 300 s
   to reconnect; after that, Forge's own handling (an AI takes over or they
   lose, whichever 2.0.16 does — check it in this step and write it down).

   **Done 2026-12-21.** The joined device already had the same table and
   cockpit (step 2). New: a notice line above the headline for network
   news; the headline says what another human is deciding ("Waiting for
   Guest: blockers", or the spell on the stack). The screen already stays
   on (Phase 0). What each case looks like, all checked on two emulators:
   - *Your connection drops* (Wi-Fi off): Forge's client retries 5 times
     over about 2 minutes, shown as "Connection to the host lost.
     Reconnecting (try n of 5)…", with the buttons off (Forge drops input
     meanwhile). Back online, Forge resends the whole game and play goes on.
   - *A friend's app dies*: every device shows Forge's "Guest disconnected.
     Waiting 5:00 for reconnect…". The friend reopens the app and joins
     with the same name: Forge gives the seat back with the game intact.
   - *Nobody comes back in 5 minutes*: Forge 2.0.16 hands the seat to the
     AI ("Converted slot 1 (Guest) to AI controller") and the game goes on.
   - *The host quits*: joined devices show "The host ended the game."
     (step 3). *The host's app dies*: after the retries, "Couldn't reach the
     host…"; Quit leaves.
   Forge's news notices clear after 20 s. Not done: a host button for
   Forge's `/skipreconnect` (give the seat to the AI now).
5. **Save and resume:** none for network games in this phase (the save is a
   board dump on one device; reconnecting is the recovery). Single-player
   save/resume stays as is.
   **Done 2026-12-21.** Network games are never saved (only single-player
   attaches the save hook), and quitting one no longer deletes your saved
   single-player game.
6. **Release v0.3.0** after a full game with two people: the Thor hosting, plus
   one real second device over Wi-Fi, and one game joined over Tailscale.

**Not in Phase 7:** desktop-Forge players, pass-and-play on one device, a relay
or server on Tars, internet play through port forwarding, LAN auto-discovery
(add Android NSD later if typing an address gets old), chat, spectators, turn
timers.

**Risks to check early:**

| Risk | Check |
|---|---|
| Netty or Forge's Java serialization misbehaves on Android 13 / R8 | Step 1, before any UI work. Forge's mobile UI (`MatchController`) is built on the same net code, which suggests it works on Android; not yet verified. |
| The host's heap and CPU: it runs the engine, the AI and the server | Step 1 measures heap; the full-game test watches AI turn times on the Thor as host. |
| Reworking the mode detection breaks single-player | Step 2 re-runs the Phase 6 checks before any network code depends on it. |
| A phone is the second device, so the single-screen layout gets its first real use | Test the joined device in the single-screen layout from step 4 on. |
| Port 36743 blocked by the Wi-Fi (guest networks isolate clients) | The Join error names the address and port tried; Tailscale is the fallback. |

