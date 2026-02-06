package com.rossascends.nearby_recipe_book.internal;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class InventoryOps {
    private InventoryOps() {}

    public static boolean insertIntoPlayerInventory(Inventory inv, ItemStack stack) {
        // 1) merge into existing stacks
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack cur = inv.getItem(i);
            if (cur.isEmpty()) continue;
            if (!ItemStack.isSameItemSameComponents(cur, stack)) continue;

            int max = Math.min(cur.getMaxStackSize(), inv.getMaxStackSize());
            int space = max - cur.getCount();
            if (space <= 0) continue;

            int move = Math.min(space, stack.getCount());
            cur.grow(move);
            stack.shrink(move);
            if (stack.isEmpty()) return true;
        }

        // 2) empty slots
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty()) continue;

            inv.setItem(i, stack.copy());
            stack.setCount(0);
            return true;
        }

        return false;
    }

    public static int removeMatchingFromPlayerInventory(Inventory inv, ItemStack match, int want) {
        int removed = 0;

        // take from non-hotbar first, then hotbar (helps not mess with active slots as much)
        for (int pass = 0; pass < 2 && removed < want; pass++) {
            int start = (pass == 0) ? 9 : 0;
            int end = (pass == 0) ? inv.getContainerSize() : Math.min(9, inv.getContainerSize());

            for (int i = start; i < end && removed < want; i++) {
                ItemStack cur = inv.getItem(i);
                if (cur.isEmpty()) continue;
                if (!ItemStack.isSameItemSameComponents(cur, match)) continue;

                int take = Math.min(want - removed, cur.getCount());
                cur.shrink(take);
                removed += take;

                if (cur.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
            }
        }

        return removed;
    }

    public static boolean insertIntoContainer(Container c, ItemStack stack) {
        // 1) merge
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack cur = c.getItem(i);
            if (cur.isEmpty()) continue;
            if (!ItemStack.isSameItemSameComponents(cur, stack)) continue;

            int max = cur.getMaxStackSize();
            int space = max - cur.getCount();
            if (space <= 0) continue;

            int move = Math.min(space, stack.getCount());
            cur.grow(move);
            stack.shrink(move);
            if (stack.isEmpty()) {
                c.setChanged();
                return true;
            }
        }

        // 2) empty slots
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack cur = c.getItem(i);
            if (!cur.isEmpty()) continue;

            c.setItem(i, stack.copy());
            stack.setCount(0);
            c.setChanged();
            return true;
        }

        return false;
    }
}
