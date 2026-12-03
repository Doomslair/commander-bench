package bench.ui;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import bench.*;
import forge.ai.AiProfileUtil;

/**
 * "Test vs precons": your deck plays seeded Commander games against official precons (Forge's transcriptions),
 * every opponent piloted by Forge's AI. Results fill in while the games run.
 */
final class PreconTab extends JPanel {
    private final DeckPicker deck = new DeckPicker();
    private final JComboBox<String> podSize = new JComboBox<>(new String[] {"3 players (you + 2 precons)", "4 players (you + 3 precons)"});
    private final JSpinner games = new JSpinner(new SpinnerNumberModel(20, 1, 2000, 5));
    private final JSpinner seed = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1));
    private final JTextField filter = new JTextField(16);
    private final JLabel poolCount = new JLabel();
    private final JComboBox<String> profile = new JComboBox<>();
    private final JSpinner threads = new JSpinner(new SpinnerNumberModel(Ui.defaultThreads(), 1, 16, 1));
    private final JSpinner rounds = new JSpinner(new SpinnerNumberModel(25, 5, 200, 1));
    private final JSpinner minutes = new JSpinner(new SpinnerNumberModel(10, 1, 120, 1));
    private final JCheckBox flaggedCards = new JCheckBox("AI plays cards Forge marks as hard for it", true);
    private final JCheckBox aiSearch = new JCheckBox("Forge's full AI search (stronger, slower, NOT reproducible)", false);
    private final JButton run = new JButton("Run games");
    private final JButton stop = new JButton("Stop");
    private final JProgressBar progress = new JProgressBar();
    private final JLabel progressText = new JLabel(" ");
    private final JLabel headline = new JLabel("<html>Pick or paste a deck, then <b>Run games</b>.</html>");
    private final Ui.Rows gameRows = new Ui.Rows("Seed", "Your seat", "Opponents", "Result", "Winner", "Your turns", "How it ended", "Seconds");
    private final Ui.Rows oppRows = new Ui.Rows("Precon", "Games", "Your wins", "Your win %");
    private final Ui.Rows turnRows = new Ui.Rows("End of your turn", "Your life (median)", "Damage you dealt (median)", "Your board power (median)", "Opponents still alive (mean)", "Games reaching it");
    private final Ui.Rows flaggedRows = new Ui.Rows("Card in your deck", "Used for", "Times", "Games used in", "Per game");
    private final Ui.Rows seatRows = new Ui.Rows("Your seat (1 = first)", "Games", "Your wins", "Your win %");
    private final JTextArea notes = Ui.textArea(false);
    private final JButton openFolder = new JButton("Open results folder");

    private volatile Cancel cancel;
    private Path runDir;

    PreconTab() {
        super(new BorderLayout());
        for (String p : AiProfileUtil.getProfilesArray()) {
            profile.addItem(p);
        }
        profile.setSelectedItem("Default");
        filter.setToolTipText("Only precons whose title contains one of these (comma-separated), e.g. 2024, [C21], Eldrazi. Empty = all.");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { updatePool(); }
            public void removeUpdate(DocumentEvent e) { updatePool(); }
            public void changedUpdate(DocumentEvent e) { updatePool(); }
        });
        JButton showPool = new JButton("List");
        showPool.addActionListener(e -> showPool());
        Ui.Form form = new Ui.Form();
        form.field("Pod", podSize)
                .field("Games", games)
                .field("First seed", seed)
                .field("Precons", Ui.row(filter, poolCount, showPool))
                .field("Opponent AI", profile)
                .field("Games at once", threads)
                .field("Turn limit (rounds)", rounds)
                .field("Safety limit (minutes per game)", minutes)
                .field("AI", flaggedCards)
                .field("", aiSearch);
        flaggedCards.setToolTipText("<html>Forge marks some cards AI:RemoveDeck:All. Stock Forge lets only its Monte Carlo search play them,<br>"
                + "so without this they are never cast or activated by any seat (your deck or the precons).</html>");
        aiSearch.setToolTipText("<html>Forge's Monte Carlo rollouts, as in Forge's own games. Its budget is wall-clock time,<br>"
                + "so the same seed can play differently on another run or machine.</html>");
        form.setBorder(BorderFactory.createTitledBorder("Opponents and games"));
        stop.setEnabled(false);
        openFolder.setEnabled(false);
        run.addActionListener(e -> start());
        stop.addActionListener(e -> {
            if (cancel != null) {
                cancel.request();
                progressText.setText("Stopping: finishing up the games in progress…");
            }
        });
        openFolder.addActionListener(e -> Ui.openFolder(this, runDir));
        progress.setStringPainted(true);
        JPanel controls = new JPanel(new BorderLayout());
        controls.add(Ui.row(run, stop, openFolder), BorderLayout.WEST);
        controls.add(progress, BorderLayout.CENTER);
        controls.add(progressText, BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(4, 4));
        JPanel north = new JPanel(new BorderLayout());
        north.add(form, BorderLayout.NORTH);
        north.add(controls, BorderLayout.CENTER);
        headline.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        north.add(headline, BorderLayout.SOUTH);
        right.add(north, BorderLayout.NORTH);

        JTabbedPane results = new JTabbedPane();
        JTable gt = Ui.table(gameRows);
        gt.setToolTipText("Double-click a game to read its play log");
        gt.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && gt.getSelectedRow() >= 0) {
                    openLog(gt.convertRowIndexToModel(gt.getSelectedRow()));
                }
            }
        });
        results.add("Games", new JScrollPane(gt));
        results.add("By opponent", new JScrollPane(Ui.table(oppRows)));
        results.add("By turn", new JScrollPane(Ui.table(turnRows)));
        results.add("By seat", new JScrollPane(Ui.table(seatRows)));
        results.add("Hard-for-AI cards", new JScrollPane(Ui.table(flaggedRows)));
        results.add("How it was run", new JScrollPane(notes));
        right.add(results, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, deck, right);
        split.setResizeWeight(0.35);
        add(split, BorderLayout.CENTER);
        updatePool();
    }

    private List<String> filterTerms() {
        List<String> l = new ArrayList<>();
        for (String s : filter.getText().split(",")) {
            if (!s.isBlank()) {
                l.add(s.trim());
            }
        }
        return l;
    }

    private void updatePool() {
        int n = PodRunner.pool(filterTerms()).size();
        poolCount.setText(n + " precons");
        poolCount.setForeground(n < 3 ? Color.RED.darker() : UIManager.getColor("Label.foreground"));
    }

    private void showPool() {
        StringBuilder sb = new StringBuilder();
        for (File f : PodRunner.pool(filterTerms())) {
            sb.append(f.getName().replace(".dck", "")).append('\n');
        }
        JTextArea a = Ui.textArea(false);
        a.setText(sb.toString());
        a.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(a);
        sp.setPreferredSize(new Dimension(520, 420));
        JOptionPane.showMessageDialog(this, sp, "Precons in the pool", JOptionPane.PLAIN_MESSAGE);
    }

    private PodRunner.PodResult current;

    private void start() {
        DeckImport.Result d = deck.resolve();
        if (d == null) {
            return;
        }
        if (!d.unsupported.isEmpty() || d.commanders.isEmpty()) {
            Ui.error(this, d.commanders.isEmpty() ? "No commander found. Put it under a '// Commander' line."
                    : d.unsupported.size() + " card(s) are not in Forge (listed under the deck). Fix those lines first: games need the full deck.");
            return;
        }
        PodConfig cfg = new PodConfig();
        cfg.opponents = podSize.getSelectedIndex() == 0 ? 2 : 3;
        cfg.trials = (Integer) games.getValue();
        cfg.baseSeed = ((Integer) seed.getValue()).longValue();
        cfg.poolFilter = filterTerms();
        cfg.opponentProfile = (String) profile.getSelectedItem();
        cfg.threads = (Integer) threads.getValue();
        cfg.maxRounds = (Integer) rounds.getValue();
        cfg.aiPlaysFlaggedCards = flaggedCards.isSelected();
        cfg.aiSearch = aiSearch.isSelected();
        cfg.gameTimeoutSeconds = (Integer) minutes.getValue() * 60;
        if (PodRunner.pool(cfg.poolFilter).size() < cfg.opponents) {
            Ui.error(this, "The precon filter matches fewer decks than a pod needs.");
            return;
        }
        cancel = new Cancel();
        cfg.cancel = cancel;
        try {
            runDir = Ui.newRunDir("pods");
        } catch (Exception e) {
            Ui.error(this, "Cannot create a results folder: " + e.getMessage());
            return;
        }
        PodRunner.PodResult r = new PodRunner.PodResult();
        r.id = runDir.getFileName().toString();
        r.label = d.name;
        r.created = Instant.now().toString();
        current = r;
        run.setEnabled(false);
        stop.setEnabled(true);
        openFolder.setEnabled(true);
        progress.setMaximum(cfg.trials);
        progress.setValue(0);
        progressText.setText("Starting " + cfg.trials + " games…");
        headline.setText("<html>Running <b>" + Ui.esc(d.name) + "</b> against official precons…</html>");
        gameRows.set(List.of());
        long t0 = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            String err = null;
            try {
                PodRunner.run(d, cfg, runDir, r, p -> {
                    PodRunner.PodSummary s;
                    List<PodRunner.PodTrial> done;
                    int n;
                    String cur;
                    synchronized (p) {
                        done = new ArrayList<>();
                        for (PodRunner.PodTrial x : p.trials) {
                            if (x.result != null && !x.result.equals("cancelled")) {
                                done.add(x);
                            }
                        }
                        PodRunner.PodResult tmp = new PodRunner.PodResult();
                        tmp.config = p.config;
                        tmp.trials = done;
                        s = PodRunner.summarize(tmp);
                        n = p.progress.done;
                        cur = p.progress.current;
                    }
                    long el = System.currentTimeMillis() - t0;
                    String eta = n == 0 ? "" : " · about " + Ui.duration(el * (cfg.trials - n) / n) + " left";
                    SwingUtilities.invokeLater(() -> {
                        progress.setValue(n);
                        progress.setString(n + " / " + cfg.trials);
                        progressText.setText("Last: " + cur + eta);
                        show(p, s, done, cfg);
                    });
                });
                Json.write(runDir.resolve("result.json"), r);
            } catch (Exception e) {
                err = e.toString();
            }
            String error = err;
            SwingUtilities.invokeLater(() -> finished(r, error, cfg));
        }, "bench-precon-run");
        t.setDaemon(true);
        t.start();
    }

    private void finished(PodRunner.PodResult r, String err, PodConfig cfg) {
        run.setEnabled(true);
        stop.setEnabled(false);
        if (err != null || "blocked".equals(r.status)) {
            String msg = err != null ? err : r.error;
            headline.setText("<html><font color='#c0392b'><b>Not run:</b> " + Ui.esc(msg) + "</font></html>");
            progressText.setText(" ");
            return;
        }
        progressText.setText(("cancelled".equals(r.status) ? "Stopped. " : "Done. ") + r.trials.size() + " games in "
                + Ui.duration(r.elapsedMs) + ". Saved to " + runDir);
        show(r, r.summary, r.trials, cfg);
    }

    private List<PodRunner.PodTrial> shown = List.of();

    private void show(PodRunner.PodResult r, PodRunner.PodSummary s, List<PodRunner.PodTrial> trials, PodConfig cfg) {
        shown = new ArrayList<>(trials);
        int completed = s.wins + s.losses + s.draws;
        int players = cfg.opponents + 1;
        StringBuilder h = new StringBuilder("<html><span style='font-size:13pt'><b>").append(Ui.esc(r.label)).append("</b>: ");
        if (completed == 0) {
            h.append("no finished games yet");
        } else {
            h.append("won <b>").append(s.wins).append(" of ").append(completed).append("</b> finished games — <b>")
                    .append(Ui.pct(s.winRate)).append("</b></span> (95% range ").append(Ui.pct(s.winRateLow95)).append("–")
                    .append(Ui.pct(s.winRateHigh95)).append(")<br>An even ").append(players).append("-player pod would give each deck ")
                    .append(Ui.pct(1.0 / players)).append(". Losses ").append(s.losses).append(", draws ").append(s.draws)
                    .append(", no winner at the turn limit ").append(s.turnLimit).append(", stopped by the safety limit or an error ").append(s.timeoutsOrErrors).append(".");
            if (s.winTurnPilotTurns != null && s.winTurnPilotTurns.n > 0) {
                h.append(" Wins came on your turn ").append(Ui.num(s.winTurnPilotTurns.median)).append(" (median).");
            }
            if (s.gameLengthPilotTurns != null && s.gameLengthPilotTurns.n > 0) {
                h.append(" Games lasted ").append(Ui.num(s.gameLengthPilotTurns.median)).append(" of your turns (median).");
            }
            h.append("<br><i>Performance against these precons and Forge's AI pilots, not a real-table win rate.</i>");
        }
        headline.setText(h.append("</html>").toString());

        List<Object[]> g = new ArrayList<>();
        for (PodRunner.PodTrial t : shown) {
            List<String> opps = new ArrayList<>();
            for (String seat : t.seats) {
                if (!seat.equals("PILOT")) {
                    opps.add(seat.replace(".dck", ""));
                }
            }
            g.add(new Object[] {t.seed, t.pilotSeat, String.join(" · ", opps), t.result,
                    t.winner == null ? "" : t.winner, t.pilotTurns, t.reason == null ? "" : t.reason, Math.round(t.millis / 1000.0)});
        }
        gameRows.set(g);
        List<Object[]> o = new ArrayList<>();
        for (PodRunner.OpponentRecord x : s.byOpponent) {
            o.add(new Object[] {x.deck, x.games, x.pilotWins, x.games == 0 ? "" : Ui.pct((double) x.pilotWins / x.games)});
        }
        oppRows.set(o);
        List<Object[]> tr = new ArrayList<>();
        for (int cp : cfg.checkpoints) {
            Stats life = s.checkpoints.getOrDefault("pilot.life", Map.of()).get(cp);
            Stats dmg = s.checkpoints.getOrDefault("pilot.damageDealt", Map.of()).get(cp);
            Stats pow = s.checkpoints.getOrDefault("pilot.boardPower", Map.of()).get(cp);
            Stats alive = s.checkpoints.getOrDefault("opponents.alive", Map.of()).get(cp);
            if (life == null || life.n == 0) {
                continue;
            }
            tr.add(new Object[] {cp, Ui.num(life.median), Ui.num(dmg.median), Ui.num(pow.median), String.format("%.2f", alive.mean), life.n});
        }
        turnRows.set(tr);
        List<Object[]> se = new ArrayList<>();
        for (Map.Entry<Integer, double[]> e : s.winsBySeat.entrySet()) {
            double[] v = e.getValue();
            se.add(new Object[] {e.getKey(), (int) v[1], (int) v[0], v[1] == 0 ? "" : Ui.pct(v[0] / v[1])});
        }
        seatRows.set(se);
        List<Object[]> fl = new ArrayList<>();
        int played = Math.max(1, s.games);
        for (Map.Entry<String, int[]> e : s.flaggedUse.entrySet()) {
            String[] kv = e.getKey().split(" — ", 2);
            fl.add(new Object[] {kv[0], kv.length > 1 ? kv[1] : "", e.getValue()[0], e.getValue()[1], String.format("%.2f", e.getValue()[0] / (double) played)});
        }
        if (r.deck != null && r.deck.aiLimited != null) {
            for (String c : r.deck.aiLimited) {
                if (s.flaggedUse.keySet().stream().noneMatch(k -> k.startsWith(c + " — "))) {
                    fl.add(new Object[] {c, "never used", 0, 0, "0.00"});
                }
            }
        }
        flaggedRows.set(fl);
        StringBuilder n = new StringBuilder();
        for (String a : r.assumptions) {
            n.append("• ").append(a).append('\n');
        }
        if (r.deck != null && r.deck.aiLimited != null && !r.deck.aiLimited.isEmpty()) {
            n.append("• Forge flags these cards in your deck as hard for its AI: ").append(String.join(", ", r.deck.aiLimited)).append('\n');
        }
        n.append("• Engine: ").append(r.engine).append('\n');
        if (runDir != null) {
            n.append("• Saved to ").append(runDir).append(" (result.json, logs/)\n");
        }
        notes.setText(n.toString());
    }

    private void openLog(int row) {
        if (row >= shown.size()) {
            return;
        }
        PodRunner.PodTrial t = shown.get(row);
        if (t.log == null || runDir == null) {
            return;
        }
        Ui.showLog(this, runDir.resolve("logs").resolve(t.log), "Game log, seed " + t.seed + " (" + t.result + ")");
    }
}
