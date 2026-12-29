package dev.totem.automata.menu;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CopperGolemMenuLayoutTest {
    @Test void menuStartsAtTheCompactPanelCoordinatesUsedByVanillaSlotWidgets() {
        assertEquals(119, CopperGolemMenuLayout.FUEL_SLOT_X);
        assertEquals(71, CopperGolemMenuLayout.FUEL_SLOT_Y);
        assertEquals(96, CopperGolemMenuLayout.GATHERING_TOOL_SLOT_X);
        assertEquals(42, CopperGolemMenuLayout.GATHERING_TOOL_SLOT_Y);
        assertEquals(8, CopperGolemMenuLayout.PLAYER_INVENTORY_X);
        assertEquals(139, CopperGolemMenuLayout.PLAYER_INVENTORY_Y);
        assertEquals(197, CopperGolemMenuLayout.PLAYER_HOTBAR_Y);
    }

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
