package commanderthor.spike;

import com.google.common.eventbus.Subscribe;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.event.GameEvent;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.RegisteredPlayer;
import forge.gui.GuiBase;
import forge.gui.interfaces.IGuiBase;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.util.MyRandom;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Phase 0 spike (a): one 4-AI Commander game with Forge's engine and no GUI.
 * Plain Java so the same code runs on the Mac JVM (baseline) and on the Thor.
 */
public final class EngineSpike {

    /** Turn-timing listener, fed by Forge's Guava event bus. */
    public static final class TurnClock {
        final List<Long> turnMs = new ArrayList<>();
        long turnStart = System.nanoTime();
        final Consumer<String> out;
        TurnClock(Consumer<String> out) { this.out = out; }

        @Subscribe
        public void on(GameEvent ev) {
            if (ev instanceof GameEventTurnBegan t) {
                long now = System.nanoTime();
                if (t.turnNumber() > 1) {
                    long ms = (now - turnStart) / 1_000_000;
                    turnMs.add(ms);
                    out.accept("turn " + (t.turnNumber() - 1) + " took " + ms + " ms");
                }
                turnStart = now;
            }
        }
    }

    /**
     * Forge reaches its UI through IGuiBase. A headless game needs only the
     * assets dir and inline "EDT" calls; every other method returns a default.
     */
    static IGuiBase headlessGui(String assetsDir) {
        return (IGuiBase) Proxy.newProxyInstance(IGuiBase.class.getClassLoader(), new Class<?>[]{IGuiBase.class},
            (proxy, m, args) -> {
                switch (m.getName()) {
                    case "getAssetsDir": return assetsDir;
                    case "getCurrentVersion": return "2.0.16";
                    case "getUserAgent": return "commander-thor-spike";
                    case "invokeInEdtNow": case "invokeInEdtLater": case "invokeInEdtAndWait":
                        ((Runnable) args[0]).run(); return null;
                    case "runBackgroundTask": ((Runnable) args[1]).run(); return null;
                    case "getScreenScale": return 1f;
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    case "toString": return "HeadlessGui";
                }
                Class<?> r = m.getReturnType();
                if (r == boolean.class) return false;
                if (r == int.class) return 0;
                if (r == float.class) return 0f;
                return null;
            });
    }

    /** Runs one game and returns a summary. assetsDir must contain Forge's res/ folder. */
    public static String run(String assetsDir, boolean android, String[] deckNames, long seed, int timeoutSec,
                             Consumer<String> out) {
        GuiBase.setInterface(headlessGui(assetsDir));
        GuiBase.setIsAndroid(android);
        long t0 = System.nanoTime();
        FModel.initialize(null, null);
        long initMs = (System.nanoTime() - t0) / 1_000_000;
        out.accept("FModel.initialize: " + initMs + " ms");

        MyRandom.setRandom(new Random(seed));
        GameRules rules = new GameRules(GameType.Commander);
        rules.setAppliedVariants(EnumSet.of(GameType.Commander));
        rules.setSimTimeout(timeoutSec);

        File deckDir = new File(assetsDir, "res/quest/commanderprecons");
        List<RegisteredPlayer> players = new ArrayList<>();
        for (int i = 0; i < deckNames.length; i++) {
            Deck d = DeckSerializer.fromFile(new File(deckDir, deckNames[i]));
            if (d == null) throw new IllegalArgumentException("deck not found: " + deckNames[i]);
            RegisteredPlayer rp = RegisteredPlayer.forCommander(d);
            rp.setPlayer(GamePlayerUtil.createAiPlayer("AI" + (i + 1) + " " + d.getName(), i));
            players.add(rp);
        }

        Match match = new Match(rules, players, "Spike");
        Game game = match.createGame();
        game.setNoGUIUser();
        TurnClock clock = new TurnClock(out);
        game.subscribeToEvents(clock);

        long g0 = System.nanoTime();
        Thread worker = new Thread(null, () -> match.startGame(game), "game", 64L << 20); // AI recursion needs a deep stack
        worker.start();
        try {
            worker.join(timeoutSec * 1000L);
        } catch (InterruptedException ignored) { }
        boolean timedOut = worker.isAlive();
        if (timedOut) {
            game.setGameOver(GameEndReason.Draw);
            worker.interrupt();
        }
        long gameMs = (System.nanoTime() - g0) / 1_000_000;

        long max = clock.turnMs.stream().mapToLong(Long::longValue).max().orElse(0);
        double avg = clock.turnMs.stream().mapToLong(Long::longValue).average().orElse(0);
        String winner = timedOut || game.getOutcome() == null || game.getOutcome().isDraw() ? "draw/timeout"
                : game.getOutcome().getWinningLobbyPlayer().getName();
        String summary = String.format(
                "init %d ms | game %d ms | %d turns | avg turn %.0f ms | max turn %d ms | winner: %s%s",
                initMs, gameMs, clock.turnMs.size(), avg, max, winner, timedOut ? " (TIMED OUT)" : "");
        out.accept(summary);
        return summary;
    }

    /** Desktop baseline: java ... EngineSpike <forge-gui dir>/ */
    public static void main(String[] a) {
        run(a[0], false, DEFAULT_DECKS, 42, 1200, System.out::println);
        System.exit(0);
    }

    public static final String[] DEFAULT_DECKS = {
        "Abzan Armor [TDC] [2025].dck",
        "Adaptive Enchantment [C18] [2018].dck",
        "Ahoy Mateys [LCC] [2023].dck",
        "Witherbloom Witchcraft [C21] [2021].dck",
    };
}
