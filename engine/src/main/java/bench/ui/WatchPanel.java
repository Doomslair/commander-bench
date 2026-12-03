package bench.ui;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;

import javax.swing.*;

import bench.GameWatch;
import bench.GameWatch.CardLine;
import bench.GameWatch.LifePoint;
import bench.GameWatch.Seat;
import bench.GameWatch.Snapshot;
import bench.TournamentReport;

/** Shows one game as it is played: four seats, the stack, the log and a life chart. Polls a {@link GameWatch}. */
final class WatchPanel extends JPanel {
    /** One color per seat, in seat order; used for the seat stripe and its life line. */
    static final Color[] SEAT_COLORS = {new Color(0x2F6FDB), new Color(0xE0782F), new Color(0x2E9E5B), new Color(0x9B59D0)};
    static final String[] SPEEDS = {"Slow (1.5 s per step)", "Normal (0.6 s per step)", "Fast (0.2 s per step)", "Full speed"};
    static final int[] SPEED_MS = {1500, 600, 200, 0};

    private final boolean replay;
    private final JLabel title = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JLabel banner = new JLabel(" ");
    private final SeatView[] seats = new SeatView[4];
    private final JTextArea stack = Ui.textArea(false);
    private final JTextArea log = Ui.textArea(false);
    private final LifeChart chart = new LifeChart();
    private final JButton pause = new JButton("Pause");
    private final JComboBox<String> speed = new JComboBox<>(SPEEDS);
    private final JPanel controls;
    private final Timer timer;
    private GameWatch watch;
    private long shownSeq = -1;
    private int shownLog = -1;
    private String verdict = "";

    WatchPanel(boolean replay) {
        super(new BorderLayout(6, 6));
        this.replay = replay;
        setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 15f));
        status.setFont(status.getFont().deriveFont(13f));
        banner.setFont(banner.getFont().deriveFont(Font.BOLD, 14f));
        pause.addActionListener(e -> {
            if (watch != null) {
                watch.paused = !watch.paused;
                pause.setText(watch.paused ? "Resume" : "Pause");
            }
        });
        speed.setSelectedIndex(1);
        speed.addActionListener(e -> {
            if (watch != null) {
                watch.delayMs = SPEED_MS[speed.getSelectedIndex()];
            }
        });
        controls = Ui.row(new JLabel("Speed"), speed, pause);
        controls.setVisible(replay);
        JPanel head = new JPanel(new BorderLayout());
        JPanel texts = new JPanel(new GridLayout(0, 1));
        texts.add(title);
        texts.add(status);
        head.add(texts, BorderLayout.CENTER);
        head.add(controls, BorderLayout.EAST);
        head.add(banner, BorderLayout.SOUTH);
        add(head, BorderLayout.NORTH);

        JPanel board = new JPanel(new GridLayout(2, 2, 6, 6));
        for (int i = 0; i < 4; i++) {
            seats[i] = new SeatView(i);
            board.add(seats[i]);
        }
        JPanel side = new JPanel(new BorderLayout(4, 4));
        JScrollPane st = new JScrollPane(stack);
        st.setBorder(BorderFactory.createTitledBorder("Stack"));
        st.setPreferredSize(new Dimension(340, 80));
        stack.setLineWrap(true);
        stack.setWrapStyleWord(true);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        JScrollPane lg = new JScrollPane(log);
        lg.setBorder(BorderFactory.createTitledBorder("What happened (newest at the bottom)"));
        side.add(st, BorderLayout.NORTH);
        side.add(lg, BorderLayout.CENTER);
        chart.setPreferredSize(new Dimension(340, 170));
        chart.setBorder(BorderFactory.createTitledBorder("Life at the start of each turn"));
        side.add(chart, BorderLayout.SOUTH);
        side.setPreferredSize(new Dimension(360, 400));
        add(board, BorderLayout.CENTER);
        add(side, BorderLayout.EAST);
        timer = new Timer(120, e -> refresh());
        timer.start();
        setWatch(null);
    }

    void setWatch(GameWatch w) {
        if (watch == w && w != null) {
            return;
        }
        if (watch != null) {
            watch.removeViewer();
        }
        watch = w;
        shownSeq = -1;
        shownLog = -1;
        if (w != null) {
            w.addViewer();
            if (replay) {
                w.delayMs = SPEED_MS[speed.getSelectedIndex()];
            }
            title.setText(w.title);
            for (int i = 0; i < 4; i++) {
                seats[i].setVisible(i < w.seatDecks.size());
            }
        } else {
            title.setText("No game selected");
        }
        status.setText(w == null ? " " : "Waiting for the game to start…");
        verdict = "";
        banner.setText(" ");
        refresh();
    }

    GameWatch watch() {
        return watch;
    }

    /** A line shown after the result, e.g. whether a replay matched the recording. HTML body text. */
    void setVerdict(String html) {
        verdict = html;
        showBanner(watch == null ? null : watch.latest());
    }

    private void showBanner(Snapshot s) {
        String res = s != null && s.over && s.result != null ? "<span style='font-size:14pt'>" + Ui.esc(s.result) + "</span>" : "";
        banner.setText(res.isEmpty() && verdict.isEmpty() ? " " : "<html>" + res + (res.isEmpty() || verdict.isEmpty() ? "" : " — ") + verdict + "</html>");
    }

    void dispose() {
        timer.stop();
        if (watch != null) {
            watch.removeViewer();
            if (replay) {
                watch.release();
            }
        }
    }

    private void refresh() {
        GameWatch w = watch;
        if (w == null) {
            for (SeatView s : seats) {
                s.show(null, null);
            }
            return;
        }
        Snapshot s = w.latest();
        if (s == null || s.seq == shownSeq) {
            return;
        }
        shownSeq = s.seq;
        String active = s.activeDeck.isEmpty() ? "" : " · " + Ui.esc(s.activeDeck) + "'s turn";
        status.setText(s.over ? "<html><b>Game over</b> after " + s.turn + " game turns (round " + s.round + ")</html>"
                : "<html>Round <b>" + s.round + "</b> · game turn " + s.turn + active + " · <b>" + Ui.esc(s.phase) + "</b></html>");
        showBanner(s);
        for (int i = 0; i < seats.length; i++) {
            seats[i].show(i < s.seats.size() ? s.seats.get(i) : null, s);
        }
        stack.setText(s.stack.isEmpty() ? "(empty)" : String.join("\n", s.stack));
        List<String> lines = w.recentLog();
        if (lines.size() != shownLog || !lines.isEmpty()) {
            shownLog = lines.size();
            String t = String.join("\n", lines);
            if (!t.equals(log.getText())) {
                log.setText(t);
                log.setCaretPosition(log.getDocument().getLength());
            }
        }
        chart.set(w.lifeHistory(), w.seatDecks);
    }

    /** One player's area. */
    private static final class SeatView extends JPanel {
        private final int index;
        private final JLabel name = new JLabel(" ");
        private final JLabel life = new JLabel(" ");
        private final JLabel stats = new JLabel(" ");
        private final JEditorPane board = new JEditorPane("text/html", "");
        private final JScrollPane scroll;

        SeatView(int index) {
            super(new BorderLayout(2, 2));
            this.index = index;
            setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 6, 0, 0, SEAT_COLORS[index]),
                    BorderFactory.createEmptyBorder(4, 6, 4, 4)));
            name.setFont(name.getFont().deriveFont(Font.BOLD, 13f));
            life.setFont(life.getFont().deriveFont(Font.BOLD, 26f));
            board.setEditable(false);
            board.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
            board.setFont(board.getFont().deriveFont(12f));
            JPanel head = new JPanel(new BorderLayout());
            JPanel left = new JPanel(new GridLayout(0, 1));
            left.add(name);
            left.add(stats);
            head.add(left, BorderLayout.CENTER);
            head.add(life, BorderLayout.EAST);
            add(head, BorderLayout.NORTH);
            scroll = new JScrollPane(board);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            add(scroll, BorderLayout.CENTER);
        }

        void show(Seat s, Snapshot snap) {
            if (s == null) {
                name.setText(" ");
                life.setText(" ");
                stats.setText(" ");
                board.setText("");
                return;
            }
            String marker = s.active ? "▶ " : "";
            String place = s.place > 0 ? "  " + TournamentReport.place(s.place) : "";
            name.setText("<html>" + marker + "Seat " + (index + 1) + ": " + Ui.esc(s.deck) + "<b>" + place + "</b></html>");
            life.setText(s.lost ? "OUT" : String.valueOf(s.life));
            life.setForeground(s.lost ? Color.GRAY : s.life <= 10 ? new Color(0xC0392B) : UIManager.getColor("Label.foreground"));
            StringBuilder st = new StringBuilder("<html>Hand " + s.hand + " · Library " + s.library + " · Graveyard " + s.graveyard);
            if (s.exile > 0) {
                st.append(" · Exile ").append(s.exile);
            }
            if (s.poison > 0) {
                st.append(" · <b>Poison ").append(s.poison).append("</b>");
            }
            if (s.maxCommanderDamage > 0) {
                st.append(" · Cmdr dmg ").append(s.maxCommanderDamage);
            }
            if (s.monarch) {
                st.append(" · Monarch");
            }
            if (s.priority && !snap.over) {
                st.append(" · <i>deciding</i>");
            }
            stats.setText(st.append("</html>").toString());
            stats.setToolTipText(s.handCards.isEmpty() ? null : "<html><b>Hand</b><br>" + String.join("<br>", s.handCards.stream().map(Ui::esc).toList()) + "</html>");
            setEnabled(!s.lost);
            int pos = scroll.getVerticalScrollBar().getValue();
            board.setText(html(s));
            SwingUtilities.invokeLater(() -> scroll.getVerticalScrollBar().setValue(pos));
        }

        private static String html(Seat s) {
            StringBuilder b = new StringBuilder("<html><body style='font-family:sans-serif;font-size:10pt'>");
            if (!s.commandZone.isEmpty()) {
                b.append("<div>Command zone: ").append(Ui.esc(String.join(", ", s.commandZone))).append("</div>");
            }
            b.append("<div><b>Creatures</b>");
            if (s.creatures.isEmpty()) {
                b.append(" none");
            }
            b.append("</div>");
            for (CardLine c : s.creatures) {
                b.append(line(c, true));
            }
            if (!s.others.isEmpty()) {
                b.append("<div style='margin-top:4px'><b>Other permanents</b></div>");
                for (CardLine c : s.others) {
                    b.append(line(c, false));
                }
            }
            b.append("<div style='margin-top:4px'><b>Lands</b> ").append(s.lands);
            if (s.landsTapped > 0) {
                b.append(" (").append(s.landsTapped).append(" tapped)");
            }
            b.append("</div></body></html>");
            return b.toString();
        }

        private static String line(CardLine c, boolean creature) {
            StringBuilder b = new StringBuilder("<div>");
            String color = c.tapped ? "#888888" : null;
            if (color != null) {
                b.append("<font color='").append(color).append("'>");
            }
            if (c.count > 1) {
                b.append(c.count).append("× ");
            }
            if (c.commander) {
                b.append("<b>★ ");
            }
            b.append(Ui.esc(c.name));
            if (c.commander) {
                b.append("</b>");
            }
            if (creature) {
                b.append("  ").append(c.power).append('/').append(c.toughness);
            }
            if (c.token) {
                b.append(" <i>token</i>");
            }
            if (!c.counters.isEmpty()) {
                b.append(" [").append(Ui.esc(c.counters)).append(']');
            }
            if (c.attacking) {
                b.append(" <b>⚔ attacking</b>");
            }
            if (c.tapped) {
                b.append(" (tapped)</font>");
            }
            return b.append("</div>").toString();
        }
    }

    /** Life totals per seat over game turns; one 2px line per seat, labelled at its end, hover for values. */
    static final class LifeChart extends JComponent {
        private List<LifePoint> pts = List.of();
        private List<String> names = List.of();

        LifeChart() {
            setToolTipText("");
        }

        void set(List<LifePoint> p, List<String> n) {
            if (p.size() != pts.size()) {
                pts = p;
                names = n;
                repaint();
            }
        }

        private Rectangle plot() {
            Insets in = getInsets();
            return new Rectangle(in.left + 34, in.top + 8, Math.max(10, getWidth() - in.left - in.right - 34 - 70),
                    Math.max(10, getHeight() - in.top - in.bottom - 8 - 22));
        }

        private int maxLife() {
            int m = 40;
            for (LifePoint p : pts) {
                for (int v : p.life) {
                    m = Math.max(m, v);
                }
            }
            return (m + 9) / 10 * 10;
        }

        private int lastTurn() {
            return pts.isEmpty() ? 1 : Math.max(1, pts.get(pts.size() - 1).turn);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle r = plot();
            Color fg = UIManager.getColor("Label.foreground");
            Color grid = new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 40);
            Color axis = new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 150);
            int max = maxLife();
            int turns = lastTurn();
            g.setFont(getFont().deriveFont(10f));
            FontMetrics fm = g.getFontMetrics();
            for (int v = 0; v <= max; v += max > 60 ? 20 : 10) {
                int y = r.y + r.height - r.height * v / max;
                g.setColor(grid);
                g.drawLine(r.x, y, r.x + r.width, y);
                g.setColor(axis);
                g.drawString(String.valueOf(v), r.x - 6 - fm.stringWidth(String.valueOf(v)), y + 4);
            }
            g.setColor(axis);
            g.drawString("game turn " + turns, r.x + r.width - fm.stringWidth("game turn " + turns), r.y + r.height + 14);
            g.drawString("1", r.x, r.y + r.height + 14);
            if (pts.isEmpty()) {
                g.drawString("Starts after the first turn", r.x + 8, r.y + r.height / 2);
                g.dispose();
                return;
            }
            int n = pts.get(0).life.length;
            List<int[]> ends = new ArrayList<>();
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int s = 0; s < n; s++) {
                Path2D path = new Path2D.Double();
                int lx = 0;
                int ly = 0;
                for (int i = 0; i < pts.size(); i++) {
                    LifePoint p = pts.get(i);
                    int x = r.x + (turns <= 1 ? 0 : r.width * (p.turn - 1) / (turns - 1));
                    int y = r.y + r.height - r.height * Math.max(0, Math.min(max, p.life[s])) / max;
                    if (i == 0) {
                        path.moveTo(x, y);
                    } else {
                        path.lineTo(x, y);
                    }
                    lx = x;
                    ly = y;
                }
                g.setColor(SEAT_COLORS[s % SEAT_COLORS.length]);
                g.draw(path);
                ends.add(new int[] {s, lx, ly});
            }
            // direct labels at the line ends, nudged apart so they do not overlap
            ends.sort((a, b) -> Integer.compare(a[2], b[2]));
            int h = fm.getHeight() - 2;
            int[] ys = new int[ends.size()];
            for (int i = 0; i < ys.length; i++) {
                ys[i] = Math.max(ends.get(i)[2] + 4, i == 0 ? Integer.MIN_VALUE : ys[i - 1] + h);
            }
            for (int i = ys.length - 1; i >= 0; i--) { // keep the bottom label inside the plot, pushing the others up
                ys[i] = Math.min(ys[i], i == ys.length - 1 ? r.y + r.height + 4 : ys[i + 1] - h);
            }
            for (int i = 0; i < ys.length; i++) {
                int[] e = ends.get(i);
                int y = ys[i];
                g.setColor(SEAT_COLORS[e[0] % SEAT_COLORS.length]);
                g.fillRect(e[1] + 5, y - 7, 8, 3);
                g.setColor(fg);
                int v = pts.get(pts.size() - 1).life[e[0]];
                String label = (e[0] + 1) + ": " + (v <= 0 ? "out" : v);
                g.drawString(label, e[1] + 16, y);
            }
            g.dispose();
        }

        @Override
        public String getToolTipText(MouseEvent ev) {
            if (pts.isEmpty()) {
                return null;
            }
            Rectangle r = plot();
            int turns = lastTurn();
            double t = 1 + (turns - 1) * (ev.getX() - r.x) / (double) Math.max(1, r.width);
            LifePoint best = pts.get(0);
            for (LifePoint p : pts) {
                if (Math.abs(p.turn - t) < Math.abs(best.turn - t)) {
                    best = p;
                }
            }
            StringBuilder b = new StringBuilder("<html><b>Game turn " + best.turn + "</b>");
            for (int s = 0; s < best.life.length; s++) {
                String hex = String.format("#%06X", SEAT_COLORS[s % 4].getRGB() & 0xFFFFFF);
                b.append("<br><font color='").append(hex).append("'>■</font> ").append(s < names.size() ? Ui.esc(names.get(s)) : "Seat " + (s + 1))
                        .append(": ").append(best.life[s]);
            }
            return b.append("</html>").toString();
        }
    }
}
