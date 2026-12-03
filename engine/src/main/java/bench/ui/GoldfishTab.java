package bench.ui;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.List;

import javax.swing.*;

import bench.*;

/**
 * Capacity goldfish: your deck alone against passive opponents, seeded, with the per-objective "best found" results
 * at the checkpoint turns. A run can reuse an earlier run's seeds and library order for a matched comparison.
 */
final class GoldfishTab extends JPanel {
    private static final String[] OBJECTIVES = {"damage", "mana", "cards", "interaction", "board"};
    private final DeckPicker deck = new DeckPicker();
    private final JSpinner trials = new JSpinner(new SpinnerNumberModel(20, 1, 2000, 5));
    private final JSpinner seed = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1));
    private final JComboBox<String> opponents = new JComboBox<>(new String[] {"3 passive opponents", "2 passive opponents"});
    private final Map<String, JCheckBox> objectives = new LinkedHashMap<>();
    private final JTextField switchTurns = new JTextField("1,5", 6);
    private final JSpinner threads = new JSpinner(new SpinnerNumberModel(Ui.defaultThreads(), 1, 16, 1));
    private final JComboBox<String> baseline = new JComboBox<>();
    private final List<Path> baselineFiles = new ArrayList<>();
    private final JCheckBox flaggedCards = new JCheckBox("AI plays cards Forge marks as hard for it", true);
    private final JButton run = new JButton("Run goldfish");
    private final JButton stop = new JButton("Stop");
    private final JButton openFolder = new JButton("Open results folder");
    private final JProgressBar progress = new JProgressBar();
    private final JLabel progressText = new JLabel(" ");
    private final JTextArea report = Ui.textArea(false);
    private final Ui.Rows logRows = new Ui.Rows("Seed", "Objective", "Steering from turn", "How it ended", "Log");
    private volatile Cancel cancel;
    private Path runDir;

    GoldfishTab() {
        super(new BorderLayout());
        JPanel objs = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        for (String o : OBJECTIVES) {
            JCheckBox c = new JCheckBox(o, true);
            objectives.put(o, c);
            objs.add(c);
        }
        switchTurns.setToolTipText("Plan variants: steer toward the objective from these turns of yours; the best value found is reported");
        JButton reload = new JButton("↻");
        reload.addActionListener(e -> reloadBaselines());
        Ui.Form form = new Ui.Form();
        form.field("Seeded trials", trials)
                .field("First seed", seed)
                .field("Opponents", opponents)
                .field("Objectives", objs)
                .field("Steer from turns", switchTurns)
                .field("Games at once", threads)
                .field("AI", flaggedCards)
                .field("Compare with", Ui.row(baseline, reload));
        form.setBorder(BorderFactory.createTitledBorder("Goldfish settings"));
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
        JPanel north = new JPanel(new BorderLayout());
        north.add(form, BorderLayout.NORTH);
        north.add(controls, BorderLayout.CENTER);

        JTabbedPane results = new JTabbedPane();
        report.setText("Results appear here: medians and p10–p90 at the end of turns 1, 3, 5, 10 and 20 for each objective run.\n"
                + "Pick an earlier run under \"Compare with\" to reuse its seeds and library order and see the differences.");
        results.add("Report", new JScrollPane(report));
        JTable lt = Ui.table(logRows);
        lt.setToolTipText("Double-click to read a game's play sequence");
        lt.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && lt.getSelectedRow() >= 0 && runDir != null) {
                    Object[] row = logRows.row(lt.convertRowIndexToModel(lt.getSelectedRow()));
                    if (row[4] != null && !row[4].toString().isEmpty()) {
                        Ui.showLog(GoldfishTab.this, runDir.resolve("logs").resolve(row[4].toString()), "Play log " + row[4]);
                    }
                }
            }
        });
        results.add("Play logs", new JScrollPane(lt));
        JPanel right = new JPanel(new BorderLayout());
        right.add(north, BorderLayout.NORTH);
        right.add(results, BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, deck, right);
        split.setResizeWeight(0.35);
        add(split, BorderLayout.CENTER);
        reloadBaselines();
    }

    private void reloadBaselines() {
        baseline.removeAllItems();
        baselineFiles.clear();
        baseline.addItem("(nothing — new seeds)");
        List<Path> found = new ArrayList<>();
        try (var s = Files.list(Ui.runsDir())) {
            s.map(p -> p.resolve("result.json")).filter(Files::isRegularFile).forEach(found::add);
        } catch (Exception ignored) {
            // no runs yet
        }
        found.sort(Comparator.comparing((Path p) -> p.getParent().getFileName().toString()).reversed());
        for (Path p : found) {
            try {
                GoldfishRunner.RunResult r = Json.read(p, GoldfishRunner.RunResult.class);
                if (!"goldfish".equals(r.kind) || r.deck == null || r.summary == null || r.summary.isEmpty()) {
                    continue;
                }
                baselineFiles.add(p);
                baseline.addItem(r.deck.name + " · " + r.config.trials + " trials · " + p.getParent().getFileName());
            } catch (Exception ignored) {
                // not a goldfish result
            }
        }
    }

    private void start() {
        DeckImport.Result d = deck.resolve();
        if (d == null) {
            return;
        }
        if (d.commanders.isEmpty()) {
            Ui.error(this, "No commander found. Put it under a '// Commander' line.");
            return;
        }
        if (!d.unsupported.isEmpty()) {
            Ui.error(this, d.unsupported.size() + " card(s) are not in Forge (listed under the deck). Fix those lines first.");
            return;
        }
        GoldfishRunner.RunResult base = null;
        int bi = baseline.getSelectedIndex() - 1;
        GoldfishConfig cfg;
        try {
            if (bi >= 0) {
                base = Json.read(baselineFiles.get(bi), GoldfishRunner.RunResult.class);
                cfg = Json.GSON.fromJson(Json.GSON.toJson(base.config), GoldfishConfig.class); // same seeds and settings
            } else {
                cfg = new GoldfishConfig();
                cfg.trials = (Integer) trials.getValue();
                cfg.baseSeed = ((Integer) seed.getValue()).longValue();
                cfg.opponents = opponents.getSelectedIndex() == 0 ? 3 : 2;
                cfg.objectives = new ArrayList<>();
                objectives.forEach((k, c) -> {
                    if (c.isSelected()) {
                        cfg.objectives.add(k);
                    }
                });
                cfg.switchTurns = new ArrayList<>();
                for (String s : switchTurns.getText().split(",")) {
                    if (!s.isBlank()) {
                        cfg.switchTurns.add(Integer.parseInt(s.trim()));
                    }
                }
            }
        } catch (Exception e) {
            Ui.error(this, "Settings: " + e.getMessage());
            return;
        }
        if (cfg.objectives.isEmpty() || cfg.switchTurns.isEmpty()) {
            Ui.error(this, "Pick at least one objective and one steering turn.");
            return;
        }
        cfg.unsupportedPolicy = "block";
        if (base == null) {
            cfg.aiPlaysFlaggedCards = flaggedCards.isSelected();
        }
        cfg.threads = (Integer) threads.getValue();
        cancel = new Cancel();
        cfg.cancel = cancel;
        try {
            runDir = Ui.newRunDir("goldfish");
        } catch (Exception e) {
            Ui.error(this, "Cannot create a results folder: " + e.getMessage());
            return;
        }
        GoldfishRunner.RunResult r = new GoldfishRunner.RunResult();
        r.id = runDir.getFileName().toString();
        r.label = d.name;
        r.created = Instant.now().toString();
        r.alignedTo = base == null ? null : base.id;
        GoldfishRunner.RunResult b = base;
        int total = cfg.trials * cfg.objectives.size() * cfg.switchTurns.size();
        run.setEnabled(false);
        stop.setEnabled(true);
        openFolder.setEnabled(true);
        progress.setMaximum(total);
        progress.setValue(0);
        report.setText("Running " + total + " games (" + cfg.trials + " seeds × " + cfg.objectives.size() + " objectives × "
                + cfg.switchTurns.size() + " plan variants)…");
        long t0 = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            String err = null;
            try {
                GoldfishRunner.run(d, cfg, b == null ? null : b.deck.main, runDir, r, p -> {
                    int n;
                    String cur;
                    synchronized (p) {
                        n = p.progress.done;
                        cur = p.progress.current;
                    }
                    long el = System.currentTimeMillis() - t0;
                    String eta = n == 0 ? "" : " · about " + Ui.duration(el * (total - n) / n) + " left";
                    SwingUtilities.invokeLater(() -> {
                        progress.setValue(n);
                        progress.setString(n + " / " + total);
                        progressText.setText("Last: " + cur + eta);
                    });
                });
                Json.write(runDir.resolve("result.json"), r);
                if (!"blocked".equals(r.status)) {
                    Files.writeString(runDir.resolve("result.csv"), Report.csv(r));
                }
            } catch (Exception e) {
                err = e.toString();
            }
            String error = err;
            SwingUtilities.invokeLater(() -> finished(r, b, error));
        }, "bench-goldfish-run");
        t.setDaemon(true);
        t.start();
    }

    private void finished(GoldfishRunner.RunResult r, GoldfishRunner.RunResult base, String err) {
        run.setEnabled(true);
        stop.setEnabled(false);
        if (err != null || "blocked".equals(r.status)) {
            report.setText("Not run: " + (err != null ? err : r.error));
            progressText.setText(" ");
            return;
        }
        progressText.setText(("cancelled".equals(r.status) ? "Stopped. " : "Done. ") + r.trials.size() + " seeds in "
                + Ui.duration(r.elapsedMs) + ". Saved to " + runDir);
        StringBuilder sb = new StringBuilder();
        if ("cancelled".equals(r.status)) {
            sb.append("STOPPED EARLY: ").append(r.trials.size()).append(" seeds finished; the table covers those only.\n\n");
        }
        sb.append(Report.text(r));
        if (base != null) {
            sb.append("\n\n=== Compared with ").append(base.deck.name).append(" (").append(base.id).append("), matched seeds ===\n");
            sb.append(Report.compareText(Report.compare(base, r)));
        }
        sb.append("\n\nHow it was run:\n");
        for (String a : r.assumptions) {
            sb.append("• ").append(a).append('\n');
        }
        report.setText(sb.toString());
        report.setCaretPosition(0);
        reloadBaselines();
        List<Object[]> rows = new ArrayList<>();
        for (GoldfishRunner.Trial t : r.trials) {
            t.objectives.forEach((o, ot) -> {
                for (GoldfishRunner.VariantInfo v : ot.variants) {
                    rows.add(new Object[] {t.seed, o, v.switchTurn, v.end, v.log == null ? "" : v.log});
                }
            });
        }
        logRows.set(rows);
    }
}
