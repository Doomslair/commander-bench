package bench;

/** Simple, configurable pilot rules layered on top of Forge's AI. Field names are the JSON API. */
public class PilotPolicy {
    /**
     * A creature with a tap ability that deals damage (a "pinger") stays home to use the ability instead of
     * attacking.
     */
    public boolean preferPingOverAttack = true;
    /**
     * Goldfish only: attack with every creature that can attack (opponents never block or attack back). In pod
     * games Forge's attack AI decides unless this is set.
     */
    public boolean alwaysAttack = true;
    /** Forge AI profile for the pilot's own decisions (Default, Cautious, Reckless, Experimental). */
    public String aiProfile = "Default";

    public String describe() {
        return "Forge AI (" + aiProfile + " profile)"
                + (preferPingOverAttack ? ", pingers ping instead of attacking" : "")
                + (alwaysAttack ? ", attacks with every creature able" : ", Forge decides attacks");
    }
}
