package bench.ui;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.List;

import javax.swing.*;

import bench.*;
import bench.TournamentRunner.GameRecord;
import bench.TournamentRunner.Playoff;
import bench.TournamentRunner.Standing;
import bench.TournamentRunner.TournamentResult;
import forge.ai.AiProfileUtil;

/**
 * "Tournament": four-player Commander pods between precons and your own decks, every seat piloted by Forge's AI.
 * Qualification round robin (or a balanced sample), top 16 into semifinal pods A-D, pod winners into a grand final.
 */
final class TournamentTab extends JPanel {
    private final DefaultListModel<TournamentConfig.Entry> entrants = new DefaultListModel<>();
    private final JList<TournamentConfig.Entry> entrantList = new JList<>(entrants);
    private final JLabel entrantInfo = new JLabel(" ");
    private final JSpinner maxPods = new JSpinner(new SpinnerNumberModel(1820, 4, 1_000_000, 10));
    private final JSpinner playoffGames = new JSpinner(new SpinnerNumberModel(4, 1, 100, 1));
    private final JSpinner seed = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1));
    private final JComboBox<String> profile = new JComboBox<>();
    private final JSpinner threads = new JSpinner(new SpinnerNumberModel(Ui.defaultThreads(), 1, 16, 1));
    private final JSpinner rounds = new JSpinner(new SpinnerNumberModel(25, 5, 200, 1));
    private final JSpinner minutes = new JSpinner(new SpinnerNumberModel(30, 1, 120, 1));
    private final JCheckBox neverTimeout = new JCheckBox("Never timeout", false);
    private final JCheckBox flaggedCards = new JCheckBox("AI plays cards Forge marks as hard for it", true);
    private final JCheckBox aiSearch = new JCheckBox("Default Monte Carlo (slower, NOT reproducible)", false);
    private final JButton run = new JButton("Run tournament");
    private final JButton resume = new JButton("Resume…");
    private final JButton stop = new JButton("Stop");
    private final JButton openFolder = new JButton("Open results folder");
    private final JButton open = new JButton("Open…");
    private final JTabbedPane results = new JTabbedPane();
    private volatile TournamentResult current;

    private final JProgressBar progress = new JProgressBar();
    private final JLabel progressText = new JLabel(" ");
    private final JLabel headline = new JLabel("<html>Add at least 16 decks, then <b>Run tournament</b>.</html>");
    private final Ui.Rows standingRows = new Ui.Rows("Rank", "Deck", "Points", "Games", "Avg place", "Win %", "1st %", "2nd %", "3rd %", "4th %", "Result");
    private final Ui.Rows gameRows = new Ui.Rows("Stage", "Pod", "Game", "Seed", "Seats (seat 1 first)", "End", "Winner", "Game turns", "Placements", "Seconds");
    private final JTextArea playoffs = Ui.textArea(false);
    private final JTextArea report = Ui.textArea(false);

    private volatile Cancel cancel;
    private Path runDir;
    private List<GameRecord> shownGames = List.of();

    TournamentTab() {
        super(new BorderLayout());
        for (String p : AiProfileUtil.getProfilesArray()) {
            profile.addItem(p);
        }
        profile.setSelectedItem("Default");
        entrantList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean focus) {
                TournamentConfig.Entry e = (TournamentConfig.Entry) v;
                return super.getListCellRendererComponent(l, (i + 1) + ". " + e.name + (e.usesSearch(aiSearch.isSelected()) ? " [MC ON]" : " [MC OFF]") + (e.aiSearch == null ? " (default)" : "") + ("list".equals(e.kind) ? "   (your list)" : ""), i, sel, focus);
            }
        });
        JButton addPrecons = new JButton("Add precons…");
        addPrecons.addActionListener(e -> addPrecons());
        JButton addDeck = new JButton("Add a deck…");
        addDeck.addActionListener(e -> addDeck());
        JButton remove = new JButton("Remove");
        remove.addActionListener(e -> {
            for (TournamentConfig.Entry x : entrantList.getSelectedValuesList()) {
                entrants.removeElement(x);
            }
            updateInfo();
        });
        JButton clear = new JButton("Clear");
        clear.addActionListener(e -> {
            entrants.clear();
            updateInfo();
        });
        JButton search = new JButton("Set Monte Carlo…");
        search.setToolTipText("Override Monte Carlo for the selected entrants, regardless of their rotating seat");
        search.addActionListener(e -> {
            if (!run.isEnabled() || entrantList.isSelectionEmpty()) {
                return;
            }
            Object choice = JOptionPane.showInputDialog(this, "Monte Carlo for selected decks:", "Per-player AI",
                    JOptionPane.PLAIN_MESSAGE, null, new String[]{"Follow default", "On", "Off"}, "Follow default");
            if (choice != null) {
                Boolean enabled = "Follow default".equals(choice) ? null : "On".equals(choice);
                for (TournamentConfig.Entry x : entrantList.getSelectedValuesList()) {
                    x.aiSearch = enabled;
                }
                entrantList.repaint();
            }
        });
        aiSearch.addActionListener(e -> entrantList.repaint());
        JButton duplicate = new JButton("Duplicate selected");
        duplicate.addActionListener(e -> {
            if (!run.isEnabled()) {
                return;
            }
            Set<String> names = new HashSet<>();
            for (int i = 0; i < entrants.size(); i++) {
                names.add(entrants.get(i).name);
            }
            for (TournamentConfig.Entry original : entrantList.getSelectedValuesList()) {
                TournamentConfig.Entry copy = Json.GSON.fromJson(Json.GSON.toJson(original), TournamentConfig.Entry.class);
                for (int k = 2; ; k++) {
                    copy.name = original.name + " (" + k + ")";
                    if (names.add(copy.name)) {
                        break;
                    }
                }
                entrants.addElement(copy);
            }
            updateInfo();
        });
        JButton quickMatch = new JButton("Quick match (2–4 selected)");
        quickMatch.addActionListener(e -> quickMatch());
        JPanel left = new JPanel(new BorderLayout(4, 4));
        left.setBorder(BorderFactory.createTitledBorder("Decks"));
        JPanel lbtn = new JPanel(new GridLayout(0, 1));
        lbtn.add(Ui.row(addPrecons, addDeck));
        lbtn.add(Ui.row(remove, clear));
        lbtn.add(Ui.row(search, duplicate));
        lbtn.add(quickMatch);
        left.add(lbtn, BorderLayout.NORTH);
        left.add(new JScrollPane(entrantList), BorderLayout.CENTER);
        entrantInfo.setVerticalAlignment(SwingConstants.TOP);
        left.add(entrantInfo, BorderLayout.SOUTH);

        Ui.Form form = new Ui.Form();
        form.field("Most qualification pods", maxPods)
                .field("Games per playoff pod", playoffGames)
                .field("Seed", seed)
                .field("AI for every deck", profile)
                .field("Games at once", threads)
                .field("Turn limit (rounds)", rounds)
                .field("Safety limit (minutes per game)", Ui.row(minutes, neverTimeout))
                .field("AI", flaggedCards)
                .field("", aiSearch);
        neverTimeout.setToolTipText("Disable the per-game wall-clock timeout. Manual Stop and counted game limits still apply.");
        neverTimeout.addActionListener(e -> minutes.setEnabled(!neverTimeout.isSelected()));
        maxPods.setToolTipText("<html>If every combination of 4 decks fits under this number the qualification is exhaustive (16 decks = 1820 pods).<br>"
                + "Otherwise this many pods are drawn so every deck plays equally often and meets the others as evenly as possible.</html>");
        playoffGames.setToolTipText("Games in each semifinal pod and in the final; seats rotate each game, so 4 = every deck sits in every seat once.");
        form.setBorder(BorderFactory.createTitledBorder("Tournament"));
        javax.swing.event.ChangeListener upd = e -> updateInfo();
        maxPods.addChangeListener(upd);
        playoffGames.addChangeListener(upd);
        threads.addChangeListener(upd);
        stop.setEnabled(false);
        openFolder.setEnabled(false);
        run.addActionListener(e -> start(null));
        resume.setToolTipText("Continue a stopped tournament from its results folder; finished games are kept");
        resume.addActionListener(e -> pickResume());
        open.setToolTipText("Show a saved tournament's results and replay its games");
        open.addActionListener(e -> pickOpen());
        stop.addActionListener(e -> {
            if (cancel != null) {
                cancel.request();
                progressText.setText("Stopping: finishing up the games in progress…");
            }
        });
        openFolder.addActionListener(e -> Ui.openFolder(this, runDir));
        progress.setStringPainted(true);
        JPanel controls = new JPanel(new BorderLayout());
        controls.add(Ui.row(run, resume, stop, open, openFolder), BorderLayout.WEST);
        controls.add(progress, BorderLayout.CENTER);
        controls.add(progressText, BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(4, 4));
        JPanel north = new JPanel(new BorderLayout());
        north.add(form, BorderLayout.NORTH);
        north.add(controls, BorderLayout.CENTER);
        headline.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        north.add(headline, BorderLayout.SOUTH);
        right.add(north, BorderLayout.NORTH);

        JTable st = Ui.table(standingRows);
        st.getColumnModel().getColumn(1).setPreferredWidth(300);
        results.add("Standings", new JScrollPane(st));
        results.add("Semifinals & final", new JScrollPane(playoffs));
        JTable gt = Ui.table(gameRows);
        gt.getColumnModel().getColumn(4).setPreferredWidth(420);
        gt.getColumnModel().getColumn(6).setPreferredWidth(200);
        gt.setToolTipText("Double-click a game to watch a replay of it");
        gt.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && gt.getSelectedRow() >= 0) {
                    watchReplay(gt.convertRowIndexToModel(gt.getSelectedRow()));
                }
            }
        });
        JButton replayBtn = new JButton("Watch replay");
        replayBtn.setToolTipText("Play the selected game again from its seed, at a speed you can follow; it ends exactly as recorded");
        replayBtn.addActionListener(e -> {
            if (gt.getSelectedRow() >= 0) {
                watchReplay(gt.convertRowIndexToModel(gt.getSelectedRow()));
            }
        });
        JButton logBtn = new JButton("Read log");
        logBtn.addActionListener(e -> {
            if (gt.getSelectedRow() >= 0) {
                openLog(gt.convertRowIndexToModel(gt.getSelectedRow()));
            }
        });
        JPanel gamesPanel = new JPanel(new BorderLayout());
        gamesPanel.add(Ui.row(replayBtn, logBtn, new JLabel("Pick a game, or double-click it to watch.")), BorderLayout.NORTH);
        gamesPanel.add(new JScrollPane(gt), BorderLayout.CENTER);
        results.add("Watch live", livePanel());
        results.add("Games", gamesPanel);
        results.add("Report", new JScrollPane(report));
        right.add(results, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.3);
        add(split, BorderLayout.CENTER);
        updateInfo();
    }

    private JPanel livePanel() {
        JButton popOut = new JButton("Open in its own window");
        popOut.setToolTipText("A larger view of the running games; you can open several and watch different games");
        popOut.addActionListener(e -> {
            JDialog d = new JDialog(SwingUtilities.getWindowAncestor(this), "Watch live", Dialog.ModalityType.MODELESS);
            LiveWatcher lw = new LiveWatcher(() -> current);
            d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            d.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosed(java.awt.event.WindowEvent ev) {
                    lw.dispose();
                }
            });
            d.add(lw);
            d.setSize(1300, 850);
            d.setLocationRelativeTo(this);
            d.setVisible(true);
        });
        return new LiveWatcher(() -> current, popOut);
    }

    private void watchReplay(int row) {
        TournamentResult r = current;
        if (row >= shownGames.size() || r == null || r.config == null) {
            return;
        }
        GameRecord g = shownGames.get(row);
        GameWatch w = TournamentRunner.watchFor(r, g);
        WatchPanel view = new WatchPanel(true);
        view.setWatch(w);
        Cancel c = new Cancel();
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(this), "Replay: " + w.title + " (seed " + g.seed + ")", Dialog.ModalityType.MODELESS);
        d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        d.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                c.request();
                view.dispose();
            }
        });
        d.add(view);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setSize(1300, 850);
        d.setLocationRelativeTo(this);
        d.setVisible(true);
        Map<Integer, String> name = new HashMap<>();
        r.entrants.forEach(x -> name.put(x.id, x.name));
        Thread t = new Thread(() -> {
            String msg;
            try {
                GameRecord n = TournamentRunner.replay(r, g, w, c);
                if ("cancelled".equals(n.end)) {
                    return;
                }
                boolean same = Objects.equals(n.end, g.end) && Objects.equals(n.winner, g.winner) && n.gameTurns == g.gameTurns
                        && Arrays.equals(n.placement, g.placement);
                msg = same ? "<html><font color='#2E7D32'>✔ Replay matches the recorded game</font> (" + Ui.esc(g.end) + ", "
                        + g.gameTurns + " game turns)</html>"
                        : "<html><font color='#C0392B'>✘ Replay differs from the recorded game.</font> Recorded: "
                        + Ui.esc(TournamentReport.gameLine(g, name)) + "</html>";
            } catch (Exception ex) {
                msg = "<html><font color='#C0392B'>Replay failed: " + Ui.esc(ex.toString()) + "</font></html>";
            }
            String m = msg.replace("<html>", "").replace("</html>", "");
            SwingUtilities.invokeLater(() -> view.setVerdict(m));
        }, "bench-replay");
        t.setDaemon(true);
        t.start();
    }

    private void pickOpen() {
        JFileChooser fc = new JFileChooser(Ui.runsDir().toFile());
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Pick a tournament results folder");
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path f = fc.getSelectedFile().toPath().resolve("result.json");
        try {
            TournamentResult r = Json.read(f, TournamentResult.class);
            if (!"tournament".equals(r.kind) || r.config == null) {
                Ui.error(this, "That folder does not hold a tournament.");
                return;
            }
            runDir = fc.getSelectedFile().toPath();
            current = r;
            showConfig(r.config);
            openFolder.setEnabled(true);
            finished(r, null);
            progressText.setText("Opened " + runDir + ". Pick a game under Games and press Watch replay.");
            results.setSelectedIndex(results.indexOfTab("Games"));
        } catch (Exception e) {
            Ui.error(this, "Cannot read " + f + ": " + e.getMessage());
        }
    }

    /** Puts a saved tournament's decks and settings back in the form, so it can be looked at or run again. */
    private void showConfig(TournamentConfig c) {
        entrants.clear();
        c.entrants.forEach(entrants::addElement);
        maxPods.setValue(c.maxQualificationPods);
        playoffGames.setValue(c.playoffGames);
        seed.setValue((int) Math.min(Integer.MAX_VALUE, Math.max(1, c.baseSeed)));
        profile.setSelectedItem(c.aiProfile);
        rounds.setValue(c.maxRounds);
        neverTimeout.setSelected(c.gameTimeoutSeconds == 0);
        minutes.setEnabled(!neverTimeout.isSelected());
        if (c.gameTimeoutSeconds > 0) {
            minutes.setValue(Math.max(1, Math.min(120, c.gameTimeoutSeconds / 60)));
        }
        flaggedCards.setSelected(c.aiPlaysFlaggedCards);
        aiSearch.setSelected(c.aiSearch);
        entrantList.repaint();
        updateInfo();
    }

    private void updateInfo() {
        int n = entrants.size();
        if (n < 16) {
            entrantInfo.setText("<html>" + n + " deck(s). A tournament needs at least 16.</html>");
            if (run.isEnabled()) {
                headline.setText("<html>Add at least 16 decks, then <b>Run tournament</b>.</html>");
            }
            return;
        }
        long combos = (long) n * (n - 1) * (n - 2) * (n - 3) / 24;
        int max = (Integer) maxPods.getValue();
        long pods;
        String how;
        if (combos <= max) {
            pods = combos;
            how = "every combination";
        } else {
            long p = max;
            while (p > 0 && (4 * p) % n != 0) {
                p--;
            }
            pods = p;
            how = "a balanced sample of the " + String.format("%,d", combos) + " combinations";
        }
        long games = pods + 5L * (Integer) playoffGames.getValue();
        if (run.isEnabled()) {
            headline.setText("<html>Ready: <b>" + n + " decks</b>. Press <b>Run tournament</b>.</html>");
        }
        int t = (Integer) threads.getValue();
        entrantInfo.setText("<html>" + n + " decks. Qualification: <b>" + String.format("%,d", pods) + " pods</b> (" + how + "), "
                + (n == 0 ? 0 : 4 * pods / n) + " per deck.<br>Total about <b>" + String.format("%,d", games) + " games</b>. "
                + "Four-player games took roughly 20–40 s each per thread on a 4-core test machine, so expect very roughly "
                + Ui.duration(games * 30_000L / t) + " with " + t + " at once.</html>");
    }

    private void addPrecons() {
        JTextField filter = new JTextField(20);
        JSpinner count = new JSpinner(new SpinnerNumberModel(16, 1, 1000, 1));
        JCheckBox random = new JCheckBox("Pick a seeded random selection of this many (otherwise all matches)", false);
        JPanel p = new JPanel(new GridLayout(0, 1));
        p.add(new JLabel("Title contains (comma-separated; empty = all " + PodRunner.pool(null).size() + " precons):"));
        p.add(filter);
        p.add(random);
        p.add(Ui.row(new JLabel("How many"), count));
        if (JOptionPane.showConfirmDialog(this, p, "Add official precons", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        List<String> terms = new ArrayList<>();
        for (String s : filter.getText().split(",")) {
            if (!s.isBlank()) {
                terms.add(s.trim());
            }
        }
        List<File> pool = new ArrayList<>(PodRunner.pool(terms));
        Set<String> have = new HashSet<>();
        for (int i = 0; i < entrants.size(); i++) {
            have.add(entrants.get(i).name);
        }
        pool.removeIf(f -> have.contains(f.getName().replace(".dck", "")));
        if (random.isSelected()) {
            Collections.shuffle(pool, new Random(((Integer) seed.getValue()).longValue()));
            pool = new ArrayList<>(pool.subList(0, Math.min((Integer) count.getValue(), pool.size())));
            pool.sort(Comparator.comparing(File::getName));
        }
        for (File f : pool) {
            entrants.addElement(TournamentConfig.Entry.precon(f.getName().replace(".dck", "")));
        }
        updateInfo();
    }

    private void addDeck() {
        DeckPicker picker = new DeckPicker();
        picker.setPreferredSize(new Dimension(560, 560));
        if (JOptionPane.showConfirmDialog(this, picker, "Add a deck", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        DeckImport.Result d = picker.resolve();
        if (d == null) {
            return;
        }
        if (!d.unsupported.isEmpty() || d.commanders.isEmpty()) {
            Ui.error(this, d.commanders.isEmpty() ? "No commander found. Put it under a '// Commander' line."
                    : d.unsupported.size() + " card(s) are not in Forge, e.g. '" + d.unsupported.get(0).text() + "'. Fix the list first.");
            return;
        }
        String name = d.name;
        Set<String> have = new HashSet<>();
        for (int i = 0; i < entrants.size(); i++) {
            have.add(entrants.get(i).name);
        }
        for (int k = 2; have.contains(name); k++) {
            name = d.name + " (" + k + ")";
        }
        entrants.addElement(TournamentConfig.Entry.list(name, picker.listText()));
        updateInfo();
    }

    /** One unpaced match, watched live, with settings snapshotted and results saved separately. */
    private void quickMatch() {
        if (!run.isEnabled()) {
            Ui.error(this, "Stop the running tournament first.");
            return;
        }
        List<TournamentConfig.Entry> selected = entrantList.getSelectedValuesList();
        if (selected.size() < 2 || selected.size() > 4) {
            Ui.error(this, "Select two to four entrants (Ctrl-click to select multiple).");
            return;
        }
        TournamentConfig cfg = new TournamentConfig();
        for (TournamentConfig.Entry entry : selected) {
            cfg.entrants.add(Json.GSON.fromJson(Json.GSON.toJson(entry), TournamentConfig.Entry.class));
        }
        cfg.baseSeed = ((Integer) seed.getValue()).longValue();
        cfg.aiProfile = (String) profile.getSelectedItem();
        cfg.aiSearch = aiSearch.isSelected();
        cfg.aiPlaysFlaggedCards = flaggedCards.isSelected();
        cfg.maxRounds = (Integer) rounds.getValue();
        cfg.gameTimeoutSeconds = neverTimeout.isSelected() ? 0 : (Integer) minutes.getValue() * 60;
        cfg.cancel = new Cancel();
        String[] names = cfg.entrants.stream().map(e -> e.name).toArray(String[]::new);
        JComboBox<String> first = new JComboBox<>(names);
        JPanel options = new JPanel(new GridLayout(0, 1));
        options.add(new JLabel("Seat 1 (takes the first turn):"));
        options.add(first);
        boolean anySearch = false;
        for (TournamentConfig.Entry entry : cfg.entrants) {
            options.add(new JLabel(entry.name + ": Monte Carlo " + (entry.usesSearch(cfg.aiSearch) ? "ON" : "OFF")));
            anySearch |= entry.usesSearch(cfg.aiSearch);
        }
        JCheckBox noTurnLimit = new JCheckBox("No turn limit (otherwise " + cfg.maxRounds + " rounds, as set)", false);
        JCheckBox runaway = new JCheckBox("Stop runaway games: over " + cfg.maxPermanents + " permanents, or over "
                + cfg.maxActionsPerTurn + " actions in one turn (a loop)", true);
        runaway.setToolTipText("<html>Counted limits: a token loop can otherwise grow the board until Java runs out of memory,<br>"
                + "and an endless loop would only end with Stop or the safety limit.</html>");
        options.add(noTurnLimit);
        options.add(runaway);
        options.add(new JLabel("Safety limit: " + (cfg.gameTimeoutSeconds == 0 ? "never time out" : cfg.gameTimeoutSeconds / 60 + " minutes")
                + "; Stop match ends the game at any time."));
        if (anySearch) {
            options.add(new JLabel("Monte Carlo budgets are wall-clock time: the game cannot be replayed exactly from its seed."));
        }
        if (JOptionPane.showConfirmDialog(this, options, "Quick match", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        if (noTurnLimit.isSelected()) {
            cfg.maxRounds = 0;
        }
        if (!runaway.isSelected()) {
            cfg.maxPermanents = 0;
            cfg.maxActionsPerTurn = 0;
        }
        Collections.rotate(cfg.entrants, -first.getSelectedIndex());
        Path dir;
        try {
            dir = Ui.newRunDir("match");
        } catch (Exception ex) {
            Ui.error(this, "Cannot create results folder: " + ex.getMessage());
            return;
        }
        GameWatch watch = new GameWatch("Quick match (seed " + cfg.baseSeed + ")", cfg.entrants.stream().map(e -> e.name).toList(), false);
        WatchPanel view = new WatchPanel(false);
        view.setWatch(watch);
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this), "Quick match", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                cfg.cancel.request();
                view.dispose();
            }
        });
        JPanel content = new JPanel(new BorderLayout());
        content.add(view, BorderLayout.CENTER);
        JButton stopMatch = new JButton("Stop match");
        stopMatch.addActionListener(e -> { cfg.cancel.request(); stopMatch.setEnabled(false); });
        JButton folder = new JButton("Open results folder");
        folder.addActionListener(e -> Ui.openFolder(this, dir));
        content.add(Ui.row(stopMatch, folder), BorderLayout.SOUTH);
        dialog.add(content);
        dialog.setSize(1300, 850);
        dialog.setLocationRelativeTo(this);
        Thread worker = new Thread(() -> {
            String message;
            try {
                GameRecord result = TournamentRunner.quickMatch(cfg, dir, watch);
                message = result.winner != null
                        ? "Winner: " + cfg.entrants.get(result.winner).name
                        : "Ended: " + result.end;
                message += " | " + result.gameTurns + " game turns | " + Ui.duration(result.millis)
                        + " | Saved: " + dir;
            } catch (Exception ex) {
                message = "Match failed: " + ex;
            }
            String verdict = Ui.esc(message);
            SwingUtilities.invokeLater(() -> {
                view.setVerdict(verdict);
                stopMatch.setEnabled(false);
            });
        }, "bench-quick-match");
        worker.setDaemon(true);
        worker.start();
        dialog.setVisible(true);
    }

    private void pickResume() {
        JFileChooser fc = new JFileChooser(Ui.runsDir().toFile());
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Pick a tournament results folder");
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path f = fc.getSelectedFile().toPath().resolve("result.json");
        try {
            TournamentResult prev = Json.read(f, TournamentResult.class);
            if (!"tournament".equals(prev.kind) || prev.config == null) {
                Ui.error(this, "That folder does not hold a tournament.");
                return;
            }
            start(prev);
        } catch (Exception e) {
            Ui.error(this, "Cannot read " + f + ": " + e.getMessage());
        }
    }

    private void start(TournamentResult prev) {
        TournamentConfig cfg;
        if (prev != null) {
            cfg = prev.config;
            runDir = Ui.runsDir().resolve(prev.id);
            if (!Files.isDirectory(runDir)) {
                runDir = null;
            }
        } else {
            cfg = new TournamentConfig();
            for (int i = 0; i < entrants.size(); i++) {
                cfg.entrants.add(Json.GSON.fromJson(Json.GSON.toJson(entrants.get(i)), TournamentConfig.Entry.class));
            }
            cfg.maxQualificationPods = (Integer) maxPods.getValue();
            cfg.playoffGames = (Integer) playoffGames.getValue();
            cfg.baseSeed = ((Integer) seed.getValue()).longValue();
            cfg.aiProfile = (String) profile.getSelectedItem();
            cfg.maxRounds = (Integer) rounds.getValue();
            cfg.gameTimeoutSeconds = neverTimeout.isSelected() ? 0 : (Integer) minutes.getValue() * 60;
            cfg.aiPlaysFlaggedCards = flaggedCards.isSelected();
            cfg.aiSearch = aiSearch.isSelected();
            runDir = null;
        }
        cfg.threads = (Integer) threads.getValue();
        try {
            cfg.validate();
        } catch (IllegalArgumentException e) {
            Ui.error(this, e.getMessage());
            return;
        }
        cancel = new Cancel();
        cfg.cancel = cancel;
        try {
            if (runDir == null) {
                runDir = Ui.newRunDir("tournament");
            }
        } catch (Exception e) {
            Ui.error(this, "Cannot create a results folder: " + e.getMessage());
            return;
        }
        TournamentResult r = new TournamentResult();
        current = r;
        r.id = runDir.getFileName().toString();
        r.label = cfg.entrants.size() + "-deck tournament";
        r.created = Instant.now().toString();
        run.setEnabled(false);
        resume.setEnabled(false);
        open.setEnabled(false);
        results.setSelectedIndex(results.indexOfTab("Watch live"));
        stop.setEnabled(true);
        openFolder.setEnabled(true);
        progress.setValue(0);
        progressText.setText(prev != null ? "Resuming…" : "Starting…");
        headline.setText("<html>Running a <b>" + cfg.entrants.size() + "-deck</b> tournament…</html>");
        long t0 = System.currentTimeMillis();
        long[] lastSave = {0};
        Path dir = runDir;
        Thread t = new Thread(() -> {
            String err = null;
            try {
                TournamentRunner.run(cfg, dir, r, prev, p -> {
                    int n;
                    int total;
                    String cur;
                    List<Standing> st;
                    List<GameRecord> games;
                    synchronized (p) {
                        n = p.progress.done;
                        total = p.progress.total;
                        cur = p.progress.current;
                        games = new ArrayList<>();
                        for (GameRecord g : TournamentRunner.allGames(p)) {
                            if (g.end != null && !g.end.equals("cancelled")) {
                                games.add(g);
                            }
                        }
                        st = p.semifinals.isEmpty() ? TournamentRunner.standings(p.entrants, p.qualification, cfg.baseSeed) : p.standings;
                        if (System.currentTimeMillis() - lastSave[0] > 60_000) {
                            lastSave[0] = System.currentTimeMillis();
                            try {
                                Json.write(dir.resolve("result.json"), p);
                            } catch (Exception ignored) {
                                // saved again at the end
                            }
                        }
                    }
                    long el = System.currentTimeMillis() - t0;
                    String eta = n == 0 ? "" : " · about " + Ui.duration(el * Math.max(0, total - n) / Math.max(1, n)) + " left";
                    SwingUtilities.invokeLater(() -> {
                        progress.setMaximum(total);
                        progress.setValue(n);
                        progress.setString(n + " / " + total);
                        progressText.setText("Last: " + cur + eta);
                        showStandings(r, st);
                        showGames(r, games);
                    });
                });
                Json.write(dir.resolve("result.json"), r);
                Files.writeString(dir.resolve("standings.csv"), TournamentReport.standingsCsv(r));
                Files.writeString(dir.resolve("games.csv"), TournamentReport.gamesCsv(r));
                Files.writeString(dir.resolve("report.txt"), TournamentReport.text(r));
            } catch (Exception e) {
                err = e.toString();
            }
            String error = err;
            SwingUtilities.invokeLater(() -> finished(r, error));
        }, "bench-tournament");
        t.setDaemon(true);
        t.start();
    }

    private void finished(TournamentResult r, String err) {
        run.setEnabled(true);
        resume.setEnabled(true);
        open.setEnabled(true);
        stop.setEnabled(false);
        if (err != null || "blocked".equals(r.status)) {
            headline.setText("<html><font color='#c0392b'><b>Not run:</b> " + Ui.esc(err != null ? err : r.error) + "</font></html>");
            progressText.setText(" ");
            return;
        }
        progressText.setText(("cancelled".equals(r.status) ? "Stopped (use Resume… to continue). " : "Done. ") + r.totalGames + " games in "
                + Ui.duration(r.elapsedMs) + ". Saved to " + runDir);
        List<GameRecord> games = new ArrayList<>();
        for (GameRecord g : TournamentRunner.allGames(r)) {
            if (g.end != null && !g.end.equals("cancelled")) {
                games.add(g);
            }
        }
        showStandings(r, r.standings);
        showGames(r, games);
        StringBuilder pl = new StringBuilder();
        String full = TournamentReport.text(r);
        int i = full.indexOf("\nSEMIFINAL A");
        int j = full.indexOf("\nHOW IT WAS RUN");
        pl.append(i >= 0 && j > i ? full.substring(i + 1, j) : "The semifinals were not reached.");
        playoffs.setText(pl.toString());
        playoffs.setCaretPosition(0);
        report.setText(full);
        report.setCaretPosition(0);
        if (r.champion != null) {
            String champ = r.entrants.get(r.champion).name;
            headline.setText("<html><span style='font-size:13pt'>Champion: <b>" + Ui.esc(champ) + "</b></span> — " + r.totalGames
                    + " games. Results between these decks under Forge's AI, not a real-table prediction.</html>");
        } else {
            headline.setText("<html>Tournament stopped after " + r.totalGames + " games; the standings below are provisional.</html>");
        }
    }

    private void showStandings(TournamentResult r, List<Standing> st) {
        List<Object[]> rows = new ArrayList<>();
        for (Standing s : st) {
            rows.add(new Object[] {s.qualificationRank, s.name, String.format("%.1f", s.points), s.games, String.format("%.2f", s.avgPlacement),
                    Ui.pct(s.winRate), Ui.pct(s.placements[0]), Ui.pct(s.placements[1]), Ui.pct(s.placements[2]), Ui.pct(s.placements[3]),
                    resultText(s, r)});
        }
        standingRows.set(rows);
    }

    private static String resultText(Standing s, TournamentResult r) {
        if (r.champion == null) {
            return s.qualificationRank <= 16 && !r.semifinals.isEmpty() ? "semifinalist" : "";
        }
        switch (s.eliminatedIn) {
            case "champion":
                return "CHAMPION";
            case "final":
                return "finalist (#" + s.finalRank + ")";
            case "semifinal":
                return "semifinal";
            default:
                return "qualification";
        }
    }

    private void showGames(TournamentResult r, List<GameRecord> games) {
        shownGames = games;
        Map<Integer, String> name = new HashMap<>();
        r.entrants.forEach(e -> name.put(e.id, e.name));
        List<Object[]> rows = new ArrayList<>();
        for (GameRecord g : games) {
            List<String> seats = new ArrayList<>();
            for (int id : g.seats) {
                seats.add(name.get(id));
            }
            StringBuilder pl = new StringBuilder();
            if (g.placement != null) {
                for (int i = 0; i < g.seats.size(); i++) {
                    pl.append(i == 0 ? "" : " · ").append(TournamentReport.place(g.placement[i]));
                }
            }
            rows.add(new Object[] {g.stage, g.stage.equals("semifinal") ? TournamentRunner.POD_NAMES[g.pod] : g.stage.equals("final") ? "" : g.pod + 1,
                    g.game + 1, g.seed, String.join(" · ", seats), g.end, g.winner == null ? "" : name.get(g.winner), g.gameTurns, pl.toString(),
                    Math.round(g.millis / 1000.0)});
        }
        gameRows.set(rows);
    }

    private void openLog(int row) {
        if (row >= shownGames.size() || runDir == null) {
            return;
        }
        GameRecord g = shownGames.get(row);
        if (g.log != null) {
            Ui.showLog(this, runDir.resolve("logs").resolve(g.log), "Game log, seed " + g.seed + " (" + g.end + ")");
        }
    }
}
