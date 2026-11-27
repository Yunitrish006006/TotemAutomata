package dev.totem.automata.bootstrap;

import dev.totem.automata.advancement.AutomataCriteria;
import dev.totem.automata.copper.CopperGolemController;
import dev.totem.automata.copper.CopperGolemLifecycleRegistration;
import dev.totem.automata.copper.GolemAreaJobManager;
import dev.totem.automata.copper.CopperWrenchCallbackRegistration;
import dev.totem.automata.copper.PersistedCopperGolemRuntime;
import dev.totem.automata.copper.PersistedCopperWrenchInteractionAuthority;
import dev.totem.automata.menu.PersistedCopperGolemMenuOpener;
import dev.totem.automata.network.CopperGolemPayloadRegistration;
import dev.totem.automata.network.PersistedCopperGolemPayloadHandler;
import dev.totem.automata.network.PersistedCopperGolemSnapshotSender;
import dev.totem.automata.registry.AutomataRegistries;

/**
 * The single server-side activation point for the standalone Automata module.
 */
public final class AutomataServerCutoverComposition {
    private static boolean activated;

    private AutomataServerCutoverComposition() {
    }

    public static synchronized void activate() {
        if (activated) {
            return;
        }

        AutomataRegistries.registerCriteria();
        AutomataRegistries.registerMenus();
        AutomataRegistries.registerItems();
        AutomataRegistries.registerCreativeTabEntry();

        PersistedCopperGolemSnapshotSender snapshots = new PersistedCopperGolemSnapshotSender();
        GolemAreaJobManager areaJobs = new GolemAreaJobManager();
        CopperGolemPayloadRegistration.registerClientboundTypes();
        CopperGolemPayloadRegistration.register(new PersistedCopperGolemPayloadHandler(snapshots, areaJobs::cancel));
        CopperWrenchCallbackRegistration.register(new PersistedCopperWrenchInteractionAuthority(
                new PersistedCopperGolemMenuOpener(snapshots),
                AutomataCriteria.FIRST_COPPER_GOLEM_BINDING::trigger));
        CopperGolemLifecycleRegistration.register(
                new CopperGolemController(areaJobs),
                new PersistedCopperGolemRuntime(areaJobs));
        activated = true;
    }
}
