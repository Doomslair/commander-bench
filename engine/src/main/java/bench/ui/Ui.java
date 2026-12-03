package bench.ui;

import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.zip.GZIPInputStream;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/** Small Swing helpers shared by the bench window's tabs. */
final class Ui {
    private Ui() { }

    static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 12);

    /** Where runs are saved: scripts/forge.sh points this at the repository's runs/ folder. */
    static Path runsDir() {
        return Paths.get(System.getProperty("bench.runs", "runs")).toAbsolutePath().normalize();
    }

    static Path newRunDir(String kind) throws IOException {
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path p = runsDir().resolve(kind + "-" + stamp);
        Files.createDirectories(p);
        return p;
    }

    static int defaultThreads() {
        return Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
    }

    static String pct(double v) {
        return Math.round(v * 100) + "%";
    }

    static String num(double v) {
        return Math.abs(v - Math.rint(v)) < 1e-9 ? String.valueOf((long) Math.rint(v)) : String.format("%.1f", v);
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String duration(long ms) {
        long s = ms / 1000;
        if (s < 90) {
            return s + " s";
        }
        long m = Math.round(s / 60.0);
        return m < 90 ? m + " min" : String.format("%.1f h", m / 60.0);
    }

    static JPanel row(Component... cs) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        for (Component c : cs) {
            p.add(c);
        }
        return p;
    }

    /** Label/field grid. */
    static final class Form extends JPanel {
        private int y;

        Form() {
            super(new GridBagLayout());
        }

        Form field(String label, Component field) {
            GridBagConstraints l = new GridBagConstraints();
            l.gridx = 0;
            l.gridy = y;
            l.anchor = GridBagConstraints.LINE_START;
            l.insets = new Insets(2, 4, 2, 8);
            add(new JLabel(label), l);
            GridBagConstraints f = new GridBagConstraints();
            f.gridx = 1;
            f.gridy = y++;
            f.anchor = GridBagConstraints.LINE_START;
            f.fill = GridBagConstraints.HORIZONTAL;
            f.weightx = 1;
            f.insets = new Insets(2, 0, 2, 4);
            add(field, f);
            return this;
        }
    }

    /** Read-only table backed by rows of objects. */
    static final class Rows extends AbstractTableModel {
        private final String[] cols;
        private List<Object[]> rows = List.of();

        Rows(String... cols) {
            this.cols = cols;
        }

        void set(List<Object[]> r) {
            rows = r;
            fireTableDataChanged();
        }

        Object[] row(int i) {
            return rows.get(i);
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int c) {
            return cols[c];
        }

        @Override
        public Object getValueAt(int r, int c) {
            Object[] row = rows.get(r);
            return c < row.length ? row[c] : "";
        }

        @Override
        public Class<?> getColumnClass(int c) {
            for (Object[] r : rows) {
                if (c < r.length && r[c] != null) {
                    return r[c] instanceof Number ? Number.class : Object.class;
                }
            }
            return Object.class;
        }
    }

    static JTable table(Rows m) {
        JTable t = new JTable(m);
        t.setAutoCreateRowSorter(true);
        t.setFillsViewportHeight(true);
        return t;
    }

    static JTextArea textArea(boolean editable) {
        JTextArea a = new JTextArea();
        a.setFont(MONO);
        a.setEditable(editable);
        return a;
    }

    /** Shows a gzip'd game log in its own window. */
    static void showLog(Component parent, Path file, String title) {
        String text;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            text = "Could not read " + file + ": " + e.getMessage();
        }
        JTextArea a = textArea(false);
        a.setText(text);
        a.setCaretPosition(0);
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), title, Dialog.ModalityType.MODELESS);
        d.add(new JScrollPane(a));
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setSize(900, 700);
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    static void openFolder(Component parent, Path dir) {
        try {
            Desktop.getDesktop().open(dir.toFile());
        } catch (Exception e) {
            JOptionPane.showMessageDialog(parent, "Results are in:\n" + dir, "Saved", JOptionPane.INFORMATION_MESSAGE);
        }
    }

    static void error(Component parent, String msg) {
        JOptionPane.showMessageDialog(parent, msg, "Commander Bench", JOptionPane.ERROR_MESSAGE);
    }
}
