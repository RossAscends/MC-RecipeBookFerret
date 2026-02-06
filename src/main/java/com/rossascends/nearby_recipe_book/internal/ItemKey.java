package com.rossascends.nearby_recipe_book.internal;

import net.minecraft.core.component.DataComponentMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Key that matches "same item + same components".
 * Also carries a safe prototype stack for recreating stacks during undo.
 */
public final class ItemKey {
    private final Item item;
    private final DataComponentMap components;
    private final int hash;

    // A stable prototype (count doesn't matter; we will copy & setCount as needed)
    private final ItemStack prototype;

    private ItemKey(Item item, DataComponentMap components, ItemStack prototype) {
        this.item = item;
        this.components = components;
        this.prototype = prototype;
        this.hash = 31 * System.identityHashCode(item) + components.hashCode();
    }

    public static ItemKey of(ItemStack stack) {
        // store a 1-count prototype with identical components
        ItemStack proto = stack.copy();
        proto.setCount(1);
        return new ItemKey(stack.getItem(), stack.getComponents(), proto);
    }

    public boolean matches(ItemStack stack) {
        return stack.getItem() == this.item && stack.getComponents().equals(this.components);
    }

    /** Returns a COPY so callers never mutate the stored prototype. */
    public ItemStack prototypeStack() {
        return this.prototype.copy();
    }

    public Item item() {
        return item;
    }

    public DataComponentMap components() {
        return components;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ItemKey other)) return false;
        return this.item == other.item && this.components.equals(other.components);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return "ItemKey{" + item + ", components=" + components + "}";
    }
}
