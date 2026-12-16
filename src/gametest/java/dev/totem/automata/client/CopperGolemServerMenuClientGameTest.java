package dev.totem.automata.client;

import dev.totem.automata.copper.CopperWrenchSelection;
import dev.totem.automata.menu.CopperGolemMenu;
import dev.totem.automata.menu.CopperGolemMenuRegistration;
import dev.totem.automata.menu.PersistedCopperGolemMenuOpener;
import dev.totem.automata.network.PersistedCopperGolemSnapshotSender;
import dev.totem.automata.registry.AutomataRegistries;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.golem.CopperGolem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the server's extended-menu packet and the production screen registration. */
@SuppressWarnings("UnstableApiUsage")
public final class CopperGolemServerMenuClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            world.getServer().runCommand("fill -2 79 -2 2 79 2 minecraft:stone");
            world.getServer().runCommand("tp @a 0.5 80 0.5");
            world.getServer().runCommand("summon minecraft:copper_golem 1.5 80 0.5 {NoAI:1b,PersistenceRequired:1b,Tags:[\"automata_menu_test\"]}");
            AtomicReference<UUID> golemId = new AtomicReference<>();
            AtomicInteger containerId = new AtomicInteger(-1);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                CopperGolem golem = player.level().getEntitiesOfClass(CopperGolem.class,
                        new AABB(new BlockPos(1, 80, 0)).inflate(3),
                        entity -> entity.entityTags().contains("automata_menu_test")).stream().findFirst().orElseThrow();
                golemId.set(golem.getUUID());
                ItemStack wrench = new ItemStack(AutomataRegistries.COPPER_WRENCH);
                if (!CopperWrenchSelection.select(wrench, golem.getUUID())) {
                    throw new AssertionError("Could not bind the test wrench to the golem");
                }
                player.setItemInHand(InteractionHand.MAIN_HAND, wrench);
                new PersistedCopperGolemMenuOpener(new PersistedCopperGolemSnapshotSender()).open(player, golem);
                if (!(player.containerMenu instanceof CopperGolemMenu menu)
                        || menu.getType() != CopperGolemMenuRegistration.TYPE
                        || !menu.golemId().equals(golem.getUUID())) {
                    throw new AssertionError("Server did not open the expected golem menu");
                }
                containerId.set(menu.containerId);
            });
            context.waitForScreen(CopperGolemMenuScreen.class);
            context.runOnClient(client -> {
                CopperGolemMenuScreen screen = (CopperGolemMenuScreen) client.gui.screen();
                CopperGolemMenu menu = screen.getMenu();
                if (client.player == null || client.player.containerMenu != menu
                        || menu.getType() != CopperGolemMenuRegistration.TYPE
                        || menu.containerId != containerId.get() || !menu.golemId().equals(golemId.get())) {
                    throw new AssertionError("Server-opened screen has the wrong menu, container ID or golem ID");
                }
            });
            context.waitFor(client -> {
                if (!(client.gui.screen() instanceof CopperGolemMenuScreen screen)) return false;
                try {
                    var field = CopperGolemMenuScreen.class.getDeclaredField("lifecycle");
                    field.setAccessible(true);
                    var lifecycle = (CopperGolemMenuScreenLifecycle) field.get(screen);
                    return lifecycle.session().controller().snapshot()
                            .filter(snapshot -> snapshot.golemId().equals(golemId.get())).isPresent();
                } catch (ReflectiveOperationException exception) {
                    throw new AssertionError("Could not inspect the menu snapshot", exception);
                }
            });
            context.waitTicks(2);
            context.takeScreenshot("automata-server-opened-menu");
            context.runOnClient(client -> client.player.closeContainer());
            context.waitFor(client -> client.gui.screen() == null);
            world.getServer().waitFor(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                return player.containerMenu == player.inventoryMenu;
            });
        }
    }
}
