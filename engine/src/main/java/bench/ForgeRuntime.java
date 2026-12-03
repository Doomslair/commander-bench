package bench;

import java.io.File;

import forge.GuiDesktop;
import forge.StaticData;
import forge.gui.GuiBase;
import forge.model.FModel;
import forge.util.BuildInfo;

/**
 * One-time headless start-up of the Forge rules engine inside this JVM.
 *
 * Forge resolves its card scripts relative to the working directory ("res/cardsfolder"), so the JVM must be
 * started in {@code <forge checkout>/forge-gui}. scripts/run.sh does that.
 *
 * Unlike Forge's own desktop launcher, this does NOT initialise Sentry crash reporting: nothing leaves the machine.
 */
public final class ForgeRuntime {
    private static volatile boolean ready;

    private ForgeRuntime() { }

    public static synchronized void init() {
        if (ready) {
            return;
        }
        System.setProperty("java.awt.headless", "true");
        File cards = new File("res/cardsfolder");
        if (!cards.isDirectory()) {
            throw new IllegalStateException("Forge card scripts not found at " + cards.getAbsolutePath()
                    + ". Start the engine with the working directory set to <forge>/forge-gui (scripts/run.sh does this).");
        }
        GuiBase.setInterface(new GuiDesktop());
        FModel.initialize(null, null);
        ready = true;
    }

    /**
     * Use the Forge that is already running in this JVM (the desktop game, when the bench window is opened from it).
     * Forge's GUI has loaded the card database and preferences, so nothing is initialised twice.
     */
    public static synchronized void attachToRunningForge() {
        ready = true;
    }

    public static String forgeVersion() {
        return BuildInfo.getVersionString();
    }

    /** Number of distinct card names Forge has rules scripts for. */
    public static int cardCount() {
        init();
        return StaticData.instance().getCommonCards().getUniqueCards().size();
    }
}
