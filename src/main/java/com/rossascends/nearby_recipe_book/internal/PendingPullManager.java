package com.rossascends.nearby_recipe_book.internal;

import com.rossascends.nearby_recipe_book.internal.ItemKey;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Central registry for per-player PendingPull state.
 * Both ServerPlaceRecipeMixin (recipe clicks) and CraftingMenuMixin (menu close) use this.
 */
public final class PendingPullManager {
    private PendingPullManager() {}

    private static final Map<UUID, PendingPull> PENDING = new HashMap<>();

    /** Replace current pending with a fresh one for this click; returns previous pending (may be null). */
    public static PendingPull swapAndStartNew(Player player, ServerLevel level) {
        UUID id = player.getUUID();
        PendingPull prev = PENDING.get(id);
        PENDING.put(id, new PendingPull(id, level.dimension()));
        return prev;
    }

    public static PendingPull get(Player player) {
        return PENDING.get(player.getUUID());
    }

    public static PendingPull getOrCreate(Player player, ServerLevel level) {
        return PENDING.computeIfAbsent(player.getUUID(), id -> new PendingPull(id, level.dimension()));
    }

    public static void clear(Player player) {
        PENDING.remove(player.getUUID());
    }

    /** Undo current pending back to sources (if any), then clear if empty. */
    public static void undoIfAny(ServerLevel level, Player player, Inventory inv) {
        PendingPull pending = PENDING.get(player.getUUID());
        if (pending == null) return;

        if (!pending.dimension().equals(level.dimension())) {
            // Dimension mismatch => safest is to drop the record.
            clear(player);
            return;
        }

        pending.undo(level, player, inv, null);

        // Ensure the client gets an immediate inventory update even though the menu is closing.
        // We need a *forced* resync here; broadcastChanges() alone often won't reach the client
        // after the close-container sequence, causing ghost items / duplication.
        if (player instanceof ServerPlayer sp) {
            forceInventoryResync(level, sp);
        }

        if (pending.isEmpty()) {
            clear(player);
        }
    }

    /**
     * Undo, but ONLY for item stacks which were present in the crafting grid at close-time.
     * The map values are "allowed" counts per ItemKey.
     */
    public static void undoIfAny(ServerLevel level, Player player, Inventory inv, Map<ItemKey, Integer> allowed) {
        PendingPull pending = PENDING.get(player.getUUID());
        if (pending == null) return;

        if (!pending.dimension().equals(level.dimension())) {
            // Dimension mismatch => safest is to drop the record.
            clear(player);
            return;
        }

        pending.undo(level, player, inv, allowed);

        // Force an inventory/menu resync (same reasoning as the non-allowed version).
        if (player instanceof ServerPlayer sp) {
            forceInventoryResync(level, sp);
        }

        if (pending.isEmpty()) clear(player);
    }

    /**
     * Compatibility wrapper: older call-sites may refer to this name.
     */
    public static void undoIfAnyWithAllowed(ServerLevel level, Player player, Inventory inv, Map<ItemKey, Integer> allowed) {
        undoIfAny(level, player, inv, allowed);
    }

    /**
     * Force an inventory/menu resync now, and also schedule a follow-up sync on the next tick.
     * This fixes the "items stay in hotbar until I open any container" desync.
     */
    private static void forceInventoryResync(ServerLevel level, ServerPlayer sp) {
        try {
            sp.getInventory().setChanged();

            // Best case: sendAllDataToRemote exists (depends on MC version/mappings).
            tryInvokeSendAll(sp.inventoryMenu);
            tryInvokeSendAll(sp.containerMenu);

            // Strong fallback: explicitly send full slot contents packets.
            // This is the most reliable way we've found to eliminate "ghost" inventory items
            // after a close/swap sequence where the client misses delta updates.
            trySendFullContainerContents(sp, sp.inventoryMenu);
            trySendFullContainerContents(sp, sp.containerMenu);

            // Fallback: broadcast deltas.
            sp.inventoryMenu.broadcastChanges();
            sp.containerMenu.broadcastChanges();
        } catch (Throwable ignored) {
            // best-effort
        }

        // Follow-up next tick to catch cases where the close packet suppresses immediate updates.
        try {
            level.getServer().execute(() -> {
                try {
                    sp.getInventory().setChanged();
                    tryInvokeSendAll(sp.inventoryMenu);
                    trySendFullContainerContents(sp, sp.inventoryMenu);
                    sp.inventoryMenu.broadcastChanges();
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void tryInvokeSendAll(Object menu) {
        if (menu == null) return;
        try {
            // Method name in many versions: sendAllDataToRemote()
            menu.getClass().getMethod("sendAllDataToRemote").invoke(menu);
        } catch (Throwable ignored) {
            // method may not exist; caller falls back to broadcastChanges
        }
    }

    /**
     * Reflectively build and send a ClientboundContainerSetContentPacket for a menu.
     * Using reflection keeps us resilient to minor mapping/constructor differences.
     */
    private static void trySendFullContainerContents(ServerPlayer sp, AbstractContainerMenu menu) {
        if (sp == null || menu == null || sp.connection == null) return;
        try {
            int containerId = menu.containerId;
            int stateId;
            try {
                stateId = menu.getStateId();
            } catch (Throwable t) {
                stateId = 0;
            }

            Object items = menu.getItems(); // NonNullList<ItemStack>, also a List
            ItemStack carried = menu.getCarried();

            Object packet = null;
            for (var ctor : ClientboundContainerSetContentPacket.class.getConstructors()) {
                Class<?>[] p = ctor.getParameterTypes();
                try {
                    if (p.length == 4 && p[0] == int.class && p[1] == int.class && ItemStack.class.isAssignableFrom(p[3])) {
                        // (int containerId, int stateId, List/NonNullList items, ItemStack carried)
                        packet = ctor.newInstance(containerId, stateId, items, carried);
                        break;
                    }
                    if (p.length == 5 && p[0] == int.class && p[1] == int.class && ItemStack.class.isAssignableFrom(p[4])) {
                        // Some versions add an extra argument (e.g., revision flag). Use a sensible default.
                        Object extra;
                        if (p[2] == boolean.class) extra = false;
                        else if (p[2] == int.class) extra = 0;
                        else extra = null;
                        packet = ctor.newInstance(containerId, stateId, extra, items, carried);
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (packet == null) return;

            if (packet instanceof Packet<?> pkt) {
                sp.connection.send(pkt);
            }
        } catch (Throwable ignored) {
            // best-effort
        }
    }
}
