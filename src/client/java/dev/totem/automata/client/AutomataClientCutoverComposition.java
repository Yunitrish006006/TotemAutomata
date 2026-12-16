package dev.totem.automata.client;

/**
 * Single client activation point for the standalone Automata module.
 */
public final class AutomataClientCutoverComposition {
    private static boolean activated;

    private AutomataClientCutoverComposition() {
    }

    public static synchronized void activate() {
        if (activated) {
            return;
        }
        CopperGolemMenuClientCutover.install();
        CopperGolemVisualizationClient.initialize();
        activated = true;
    }
}
