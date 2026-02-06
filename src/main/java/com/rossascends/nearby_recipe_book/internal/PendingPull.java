package com.rossascends.nearby_recipe_book.internal;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import com.rossascends.nearby_recipe_book.internal.BundleOps;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks items pulled from various sources into the player's inventory for a "place recipe" click,
 * so we can undo (return) those items back to their original containers if the craft grid is abandoned.
 */
public final class PendingPull {
    private final UUID playerId;
    // Dimension key at time this pending pull was created. Used to avoid undoing across dimension changes.
    private final ResourceKey<Level> dimension;

    // source -> (itemKey -> count pulled)
    private final Map<SourceContainer, Map<ItemKey, Integer>> pulled = new HashMap<>();

    public PendingPull(UUID playerId, ResourceKey<Level> dimension) {
        this.playerId = playerId;
        this.dimension = dimension;
    }

    /**
     * Legacy getter name used in earlier mixin versions.
     * Prefer {@link #dimensionKey()}.
     */
    public ResourceKey<Level> dimension() {
        return dimension;
    }

    /**
     * Getter name expected by ServerPlaceRecipeMixin.
     */
    public ResourceKey<Level> dimensionKey() {
        return dimension;
    }

    public void record(SourceContainer source, ItemStack takenFromContainer, int count) {
        if (count <= 0) return;
        ItemKey key = ItemKey.of(takenFromContainer);
        Map<ItemKey, Integer> byKey = pulled.computeIfAbsent(source, s -> new HashMap<>());
        byKey.put(key, byKey.getOrDefault(key, 0) + count);

        System.out.println("[NearbyRecipeBook][PendingPull] record player=" + playerId + " src=" + source + " key=" + key + " +" + count);
    }

    public boolean isEmpty() {
        for (Map<ItemKey, Integer> m : pulled.values()) {
            for (int v : m.values()) if (v > 0) return false;
        }
        return true;
    }

    public int totalCount() {
        int total = 0;
        for (Map<ItemKey, Integer> m : pulled.values()) {
            for (int v : m.values()) total += Math.max(v, 0);
        }
        return total;
    }

    public int lineCount() {
        int lines = 0;
        for (Map<ItemKey, Integer> m : pulled.values()) {
            for (int v : m.values()) if (v > 0) lines++;
        }
        return lines;
    }

    public String debugSummary() {
        return "sources=" + pulled.size() + " lines=" + lineCount() + " total=" + totalCount();
    }

    /** Undo everything recorded. */
    public void undo(ServerLevel level, Player player, Inventory inv) {
        undo(level, player, inv, null);
    }

    /**
     * Undo only a subset of items, limited by the provided allowed map.
     *
     * If allowed is null, this undoes everything recorded.
     *
     * allowed is mutated (decremented) as items are successfully moved back to containers.
     */
    public void undo(ServerLevel level, Player player, Inventory inv, Map<ItemKey, Integer> allowed) {
        // sanity: only undo for the same player
        if (!player.getUUID().equals(playerId)) return;
        if (pulled.isEmpty()) return;

        System.out.println("[NearbyRecipeBook][PendingPull] undo begin player=" + playerId
                + " dim=" + dimension
                + " " + debugSummary());

        Iterator<Map.Entry<SourceContainer, Map<ItemKey, Integer>>> itSrc = pulled.entrySet().iterator();
        while (itSrc.hasNext()) {
            Map.Entry<SourceContainer, Map<ItemKey, Integer>> srcEntry = itSrc.next();
            SourceContainer src = srcEntry.getKey();
            Map<ItemKey, Integer> items = srcEntry.getValue();
            if (items == null || items.isEmpty()) {
                itSrc.remove();
                continue;
            }

            if (src.kind() == SourceContainer.Kind.BUNDLE) {
                int slotIndex = src.bundleSlot();
                if (slotIndex < 0 || slotIndex >= inv.getContainerSize()) continue;
                ItemStack bundle = inv.getItem(slotIndex);
                if (!BundleOps.isBundle(bundle)) continue;

                Iterator<Map.Entry<ItemKey, Integer>> itKey = items.entrySet().iterator();
                while (itKey.hasNext()) {
                    Map.Entry<ItemKey, Integer> e = itKey.next();
                    ItemKey key = e.getKey();
                    int recorded = e.getValue() == null ? 0 : e.getValue();
                    if (recorded <= 0) {
                        itKey.remove();
                        continue;
                    }

                    int toMove = recorded;
                    if (allowed != null) {
                        int allow = allowed.getOrDefault(key, 0);
                        if (allow <= 0) continue;
                        toMove = Math.min(toMove, allow);
                    }

                    if (toMove <= 0) continue;

                    int removed = InventoryOps.removeMatchingFromPlayerInventory(inv, key.prototypeStack(), toMove);
                    if (removed <= 0) continue;

                    ItemStack returning = key.prototypeStack().copy();
                    returning.setCount(removed);

                    int inserted = BundleOps.insertIntoBundle(bundle, returning);
                    int leftover = returning.getCount();
                    if (leftover > 0) {
                        InventoryOps.insertIntoPlayerInventory(inv, returning);
                    }

                    if (allowed != null) {
                        int allowNow = allowed.getOrDefault(key, 0);
                        allowed.put(key, Math.max(allowNow - removed, 0));
                    }

                    recorded -= removed;
                    if (recorded <= 0) {
                        itKey.remove();
                    } else {
                        e.setValue(recorded);
                    }
                }

                inv.setChanged();
                if (items.isEmpty()) {
                    itSrc.remove();
                }
                continue;
            }

            Container container = src.resolve(level, player);
            if (container == null) {
                // source no longer exists; keep record so it can be retried later
                continue;
            }

            Iterator<Map.Entry<ItemKey, Integer>> itKey = items.entrySet().iterator();
            while (itKey.hasNext()) {
                Map.Entry<ItemKey, Integer> e = itKey.next();
                ItemKey key = e.getKey();
                int recorded = e.getValue() == null ? 0 : e.getValue();
                if (recorded <= 0) {
                    itKey.remove();
                    continue;
                }

                int toMove = recorded;
                if (allowed != null) {
                    int allow = allowed.getOrDefault(key, 0);
                    if (allow <= 0) continue;
                    toMove = Math.min(toMove, allow);
                }

                int remaining = toMove;
                while (remaining > 0) {
                    int removed = InventoryOps.removeMatchingFromPlayerInventory(inv, key.prototypeStack(), remaining);
                    if (removed <= 0) break;

                    ItemStack returning = key.prototypeStack().copy();
                    returning.setCount(removed);

                    // Try to insert into container; if it can't take everything, put leftovers back to player inv.
                    boolean fullyInserted = InventoryOps.insertIntoContainer(container, returning);
                    int movedToContainer = removed - returning.getCount();

                    if (!fullyInserted && returning.getCount() > 0) {
                        // Put leftovers back into player inv to avoid loss.
                        InventoryOps.insertIntoPlayerInventory(inv, returning);
                    }

                    if (movedToContainer <= 0) break;

                    recorded -= movedToContainer;
                    if (allowed != null) {
                        int allowNow = allowed.getOrDefault(key, 0);
                        allowed.put(key, Math.max(allowNow - movedToContainer, 0));
                    }

                    remaining -= movedToContainer;
                }

                if (recorded <= 0) {
                    itKey.remove();
                } else {
                    e.setValue(recorded);
                }

                System.out.println("[NearbyRecipeBook][PendingPull] undo src=" + src + " key=" + key
                        + " finished remaining=" + recorded + " (recorded=" + toMove + ")");
            }

            if (items.isEmpty()) {
                itSrc.remove();
            }
        }

        System.out.println("[NearbyRecipeBook][PendingPull] undo end player=" + playerId + " " + debugSummary());
    }
}
