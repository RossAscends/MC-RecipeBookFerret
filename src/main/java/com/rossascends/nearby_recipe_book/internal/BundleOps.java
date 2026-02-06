package com.rossascends.nearby_recipe_book.internal;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.ArrayList;
import java.util.List;

public final class BundleOps {
    private BundleOps() {}

    public static boolean isBundle(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof BundleItem;
    }

    public static int addBundleContentsToStackedContents(ItemStack bundle, StackedItemContents out) {
        if (!isBundle(bundle)) return 0;
        BundleContents contents = bundle.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
        int added = 0;
        for (ItemStack s : contents.items()) {
            if (s.isEmpty()) continue;
            out.accountStack(s);
            added++;
        }
        return added;
    }

    public static int addBundleContentsFromInventory(Inventory inv, StackedItemContents out) {
        int added = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!isBundle(stack)) continue;
            added += addBundleContentsToStackedContents(stack, out);
        }
        return added;
    }

    public static int countMatchingInBundle(ItemStack bundle, Ingredient ing) {
        if (!isBundle(bundle)) return 0;
        BundleContents contents = bundle.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
        int count = 0;
        for (ItemStack s : contents.items()) {
            if (s.isEmpty()) continue;
            if (ing.test(s)) count += s.getCount();
        }
        return count;
    }

    public static int countMatchingInBundlesInInventory(Inventory inv, Ingredient ing) {
        int count = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!isBundle(stack)) continue;
            count += countMatchingInBundle(stack, ing);
        }
        return count;
    }

    public static List<ItemStack> listBundleItemsCopy(ItemStack bundle) {
        if (!isBundle(bundle)) return List.of();
        BundleContents contents = bundle.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
        ArrayList<ItemStack> out = new ArrayList<>();
        for (ItemStack s : contents.items()) {
            if (s.isEmpty()) continue;
            out.add(s.copy());
        }
        return out;
    }

    public static int removeMatchingFromBundle(ItemStack bundle, ItemStack match, int want) {
        if (!isBundle(bundle) || want <= 0) return 0;
        BundleContents contents = bundle.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
        if (contents.isEmpty()) return 0;

        int remaining = want;
        List<ItemStack> newItems = new ArrayList<>();
        for (ItemStack s : contents.items()) {
            if (remaining > 0 && ItemStack.isSameItemSameComponents(s, match)) {
                int take = Math.min(remaining, s.getCount());
                int left = s.getCount() - take;
                if (left > 0) newItems.add(s.copyWithCount(left));
                remaining -= take;
            } else {
                newItems.add(s.copy());
            }
        }

        int removed = want - remaining;
        if (removed <= 0) return 0;

        BundleContents newContents = new BundleContents(newItems);
        ItemStack selected = BundleItem.getSelectedItemStack(bundle);
        if (!selected.isEmpty()) {
            int idx = indexOfMatching(newItems, selected);
            if (idx >= 0) {
                BundleContents.Mutable mutable = new BundleContents.Mutable(newContents);
                mutable.toggleSelectedItem(idx);
                bundle.set(DataComponents.BUNDLE_CONTENTS, mutable.toImmutable());
                return removed;
            }
        }

        bundle.set(DataComponents.BUNDLE_CONTENTS, newContents);
        return removed;
    }

    public static int insertIntoBundle(ItemStack bundle, ItemStack stack) {
        if (!isBundle(bundle) || stack.isEmpty()) return 0;
        BundleContents contents = bundle.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
        BundleContents.Mutable mutable = new BundleContents.Mutable(contents);
        int before = stack.getCount();
        int inserted = mutable.tryInsert(stack);
        if (inserted > 0) {
            bundle.set(DataComponents.BUNDLE_CONTENTS, mutable.toImmutable());
        }
        return Math.min(before, inserted);
    }

    private static int indexOfMatching(List<ItemStack> items, ItemStack match) {
        for (int i = 0; i < items.size(); i++) {
            if (ItemStack.isSameItemSameComponents(items.get(i), match)) return i;
        }
        return -1;
    }
}
