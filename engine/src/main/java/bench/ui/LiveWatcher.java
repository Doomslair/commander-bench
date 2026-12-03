package bench.ui;

import java.awt.*;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

import javax.swing.*;

import bench.GameWatch;
import bench.TournamentRunner.TournamentResult;

/** Picks one of a tournament's running games and shows it; optionally follows the newest game automatically. */
final class LiveWatcher extends JPanel {
    private final Supplier<TournamentResult> result;
    private final JComboBox<GameWatch> games = new JComboBox<>();
    private final JCheckBox follow = new JCheckBox("Follow the newest game", true);
    private final WatchPanel view = new WatchPanel(false);
    private final Timer timer;
    private long switchAt;

    LiveWatcher(Supplier<TournamentResult> result, Component... extra) {
        super(new BorderLayout());
        this.result = result;
        games.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean focus) {
                GameWatch w = (GameWatch) v;
                String t = w == null ? "(no game running)" : w.title + ": " + String.join(" · ", w.seatDecks);
                return super.getListCellRendererComponent(l, t.length() > 120 ? t.substring(0, 119) + "…" : t, i, sel, focus);
            }
        });
        games.setPrototypeDisplayValue(null);
        games.setPreferredSize(new Dimension(520, games.getPreferredSize().height));
        games.addActionListener(e -> {
            GameWatch w = (GameWatch) games.getSelectedItem();
            if (w != null && w != view.watch()) {
                view.setWatch(w);
            }
        });
        games.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                follow.setSelected(false); // picking a game by hand stops following
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        JLabel info = new JLabel("<html>Games run at full speed while you watch; watching never changes them. "
                + "To follow a game step by step, use <b>Games → Watch replay</b>.</html>");
        JPanel top = new JPanel(new BorderLayout(6, 2));
        List<Component> row = new ArrayList<>(List.of(new JLabel("Game"), games, follow));
        row.addAll(List.of(extra));
        top.add(Ui.row(row.toArray(new Component[0])), BorderLayout.NORTH);
        top.add(info, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        add(view, BorderLayout.CENTER);
        timer = new Timer(500, e -> refresh());
        timer.start();
    }

    void dispose() {
        timer.stop();
        view.dispose();
    }

    /** Keeps the list of running games current and, when following, moves on to the newest game. */
    private void refresh() {
        TournamentResult r = result.get();
        List<GameWatch> now = new ArrayList<>();
        if (r != null && r.live != null) {
            now.addAll(r.live.values());
        }
        now.sort(Comparator.comparingLong((GameWatch w) -> w.startedAt));
        List<GameWatch> shown = new ArrayList<>();
        for (int i = 0; i < games.getItemCount(); i++) {
            shown.add(games.getItemAt(i));
        }
        GameWatch sel = view.watch();
        if (!now.equals(shown)) {
            ActionListener[] ls = games.getActionListeners();
            for (ActionListener l : ls) {
                games.removeActionListener(l);
            }
            games.removeAllItems();
            now.forEach(games::addItem);
            games.setSelectedItem(sel != null && now.contains(sel) ? sel : null);
            for (ActionListener l : ls) {
                games.addActionListener(l);
            }
        }
        if (!follow.isSelected() || now.isEmpty()) {
            return;
        }
        if (sel != null && now.contains(sel)) {
            switchAt = 0;
            return;
        }
        // the watched game just ended: leave its result on screen for a moment, then jump to the newest game
        long t = System.currentTimeMillis();
        if (sel != null && switchAt == 0) {
            switchAt = t + 4000;
            return;
        }
        if (t >= switchAt) {
            GameWatch newest = now.get(now.size() - 1);
            games.setSelectedItem(newest);
            view.setWatch(newest);
            switchAt = 0;
        }
    }
}
