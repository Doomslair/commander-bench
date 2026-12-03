package bench.ui;

import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;

import javax.swing.*;

import bench.DeckImport;
import bench.ForgeDeckImport;

/**
 * Deck input: paste a plain-text list (Moxfield/Archidekt "// Category" style, MTGA, Forge .dck) or load one of the
 * Commander decks saved in Forge. "Check" resolves every line against Forge's card database and lists what is not
 * supported; nothing is dropped silently.
 */
final class DeckPicker extends JPanel {
    private static final String PASTE = "Load a saved Forge Commander deck…";
    private final JComboBox<String> saved = new JComboBox<>();
    private final JTextField name = new JTextField(18);
    private final JTextArea text = Ui.textArea(true);
    private final JLabel status = new JLabel(" ");
    private final List<Path> savedFiles = new ArrayList<>();

    DeckPicker() {
        super(new BorderLayout(4, 4));
        setBorder(BorderFactory.createTitledBorder("Your deck"));
        JButton refresh = new JButton("↻");
        refresh.setToolTipText("Reload the list of saved Forge Commander decks");
        refresh.addActionListener(e -> reloadSaved());
        saved.addActionListener(e -> loadSelected());
        JButton check = new JButton("Check list");
        check.addActionListener(e -> check());
        JButton save = new JButton("Save to Forge decks");
        save.setToolTipText("Save this list as a Forge Commander deck, to playtest it in Forge's Constructed mode");
        save.addActionListener(e -> saveToForge());
        JPanel top = new JPanel(new GridLayout(0, 1));
        top.add(Ui.row(saved, refresh));
        top.add(Ui.row(new JLabel("Name"), name, check, save));
        add(top, BorderLayout.NORTH);
        text.setRows(20);
        text.setToolTipText("Paste a decklist: '// Commander' then the commander, then the other 99 (any '// Category' headings).");
        add(new JScrollPane(text), BorderLayout.CENTER);
        status.setVerticalAlignment(SwingConstants.TOP);
        add(status, BorderLayout.SOUTH);
        reloadSaved();
    }

    void reloadSaved() {
        Object keep = saved.getSelectedItem();
        saved.removeAllItems();
        savedFiles.clear();
        saved.addItem(PASTE);
        try (var s = Files.list(ForgeDeckImport.commanderDeckDir())) {
            s.filter(p -> p.toString().endsWith(".dck")).sorted().forEach(p -> {
                savedFiles.add(p);
                saved.addItem(p.getFileName().toString().replaceFirst("\\.dck$", ""));
            });
        } catch (IOException | RuntimeException ignored) {
            // no deck folder yet
        }
        if (keep != null) {
            saved.setSelectedItem(keep);
        }
    }

    private void loadSelected() {
        int i = saved.getSelectedIndex();
        if (i <= 0 || i - 1 >= savedFiles.size()) {
            return;
        }
        try {
            text.setText(Files.readString(savedFiles.get(i - 1), StandardCharsets.UTF_8));
            text.setCaretPosition(0);
            name.setText((String) saved.getSelectedItem());
            check();
        } catch (IOException e) {
            Ui.error(this, "Could not read " + savedFiles.get(i - 1) + ": " + e.getMessage());
        }
    }

    /** Parses the list; null (with a message) when it is empty. */
    DeckImport.Result resolve() {
        if (text.getText().isBlank()) {
            status.setText("<html><b>Paste a decklist or load a saved deck first.</b></html>");
            return null;
        }
        DeckImport.Result r = DeckImport.parse(text.getText());
        if (!name.getText().isBlank()) {
            r.name = name.getText().trim();
        } else if ("Imported deck".equals(r.name) && !r.commanders.isEmpty()) {
            r.name = String.join(" + ", r.commanders);
        }
        status.setText(describe(r));
        return r;
    }

    /** The decklist text as pasted or loaded. */
    String listText() {
        return text.getText();
    }

    DeckImport.Result check() {
        return resolve();
    }

    static String describe(DeckImport.Result r) {
        StringBuilder sb = new StringBuilder("<html><div style='width:380px'>");
        sb.append("<b>").append(Ui.esc(r.name)).append("</b> · commander: ")
                .append(r.commanders.isEmpty() ? "<font color='#c0392b'>none found</font>" : Ui.esc(String.join(" + ", r.commanders)))
                .append(" · ").append(r.cardCount()).append(" cards");
        if (r.unsupported.isEmpty()) {
            sb.append(" · all in Forge");
        } else {
            sb.append("<br><font color='#c0392b'><b>Not in Forge (").append(r.unsupported.size()).append("):</b> ");
            List<String> l = new ArrayList<>();
            for (DeckImport.Issue i : r.unsupported) {
                l.add("line " + i.lineNo() + " " + Ui.esc(i.text()));
            }
            sb.append(String.join("; ", l)).append("</font>");
        }
        for (String w : r.warnings) {
            sb.append("<br>").append(Ui.esc(w));
        }
        if (!r.aiLimited.isEmpty()) {
            sb.append("<br>Forge flags these as hard for its AI: ").append(Ui.esc(String.join(", ", r.aiLimited)));
        }
        return sb.append("</div></html>").toString();
    }

    private void saveToForge() {
        DeckImport.Result r = resolve();
        if (r == null) {
            return;
        }
        ForgeDeckImport.Outcome o = ForgeDeckImport.importText(text.getText(), r.name, null, false, null);
        if (o.refusal != null) {
            Ui.error(this, o.refusal);
            return;
        }
        reloadSaved();
        JOptionPane.showMessageDialog(this, (o.replaced ? "Replaced " : "Saved ") + o.written
                + "\nPlay it: Constructed > Format: Commander > Commander Decks > \"" + r.name + "\".\n"
                + "(Forge's deck lists refresh when you reopen that screen.)", "Saved", JOptionPane.INFORMATION_MESSAGE);
    }
}
