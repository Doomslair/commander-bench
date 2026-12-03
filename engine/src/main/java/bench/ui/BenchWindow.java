package bench.ui;

import java.awt.*;

import javax.swing.*;

import bench.ForgeRuntime;

/**
 * Commander Bench inside Forge's desktop game: opened from the "Commander Bench" button on Forge's home screen
 * (patches/forge/0002). It runs in Forge's own JVM and uses the card database Forge already loaded; there is no
 * server and no browser. Closing the window keeps a running test going; reopen it from the home screen.
 */
public final class BenchWindow extends JFrame {
    private static BenchWindow instance;

    private BenchWindow() {
        super("Commander Bench");
        setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Test vs precons", new PreconTab());
        tabs.addTab("Goldfish", new GoldfishTab());
        tabs.addTab("Tournament", new TournamentTab());
        add(tabs, BorderLayout.CENTER);
        setSize(1280, 860);
        setLocationRelativeTo(null);
    }

    /** Called by Forge's home screen button. */
    public static void open() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(BenchWindow::open);
            return;
        }
        ForgeRuntime.attachToRunningForge();
        if (instance == null) {
            instance = new BenchWindow();
        }
        instance.setVisible(true);
        instance.setExtendedState(instance.getExtendedState() & ~Frame.ICONIFIED);
        instance.toFront();
    }
}
