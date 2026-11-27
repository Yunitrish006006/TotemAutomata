package dev.totem.automata.menu;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CopperGolemMenuLayoutTest {
    @Test void preservesTheThreeLegacyGolemSlotIndices() {
        assertEquals(0, CopperGolemMenuLayout.SLOT_FUEL);
        assertEquals(1, CopperGolemMenuLayout.SLOT_GATHERING_TOOL);
        assertEquals(2, CopperGolemMenuLayout.SLOT_GATHERING_STORAGE);
    }

    @Test void exposesFourBoundedPagesForAllStorageEntries() {
        assertEquals(64, CopperGolemMenuLayout.GATHERING_STORAGE_SLOT_COUNT);
        assertEquals(4, CopperGolemMenuLayout.GATHERING_STORAGE_PAGE_COUNT);
        assertEquals(66, CopperGolemMenuLayout.GOLEM_SLOT_COUNT);
        assertEquals(CopperGolemMenuLayout.gatheringStorageX(0), CopperGolemMenuLayout.gatheringStorageX(16));
        assertEquals(CopperGolemMenuLayout.gatheringStorageY(0), CopperGolemMenuLayout.gatheringStorageY(16));
    }
}
