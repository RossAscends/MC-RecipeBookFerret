package com.rossascends.nearby_recipe_book.mixin;

import com.rossascends.nearby_recipe_book.internal.ItemKey;
import com.rossascends.nearby_recipe_book.internal.PendingPullManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;

/**
 * Ensures that when the player closes their inventory screen with container-sourced items
 * still sitting in the 2x2 crafting grid, we return those items back to their original sources.
 *
 * We capture what is in the craft grid at HEAD (before vanilla moves it to inventory),
 * then perform the undo at TAIL (after vanilla has moved the craft grid contents into inventory).
 */
@Mixin(InventoryMenu.class)
public abstract class InventoryMenuMixin {

    @Unique
    private static final ThreadLocal<Map<ItemKey, Integer>> NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE = new ThreadLocal<>();

    // In InventoryMenu, slot 0 is the crafting result, slots 1..4 are the 2x2 crafting grid.
    @Unique private static final int CRAFT_START = 1;
    @Unique private static final int CRAFT_END_EXCLUSIVE = 5;

    @Inject(method = "removed", at = @At("HEAD"))
    private void nearbyRecipeBook$captureCraftGridOnClose(Player player, CallbackInfo ci) {
        if (!(player.level() instanceof ServerLevel)) return;

        InventoryMenu self = (InventoryMenu) (Object) this;
        Map<ItemKey, Integer> allowed = new HashMap<>();

        for (int slotIdx = CRAFT_START; slotIdx < CRAFT_END_EXCLUSIVE; slotIdx++) {
            Slot slot = self.getSlot(slotIdx);
            if (slot == null) continue;
            ItemStack s = slot.getItem();
            if (s.isEmpty()) continue;

            allowed.merge(ItemKey.of(s), s.getCount(), Integer::sum);
        }

        NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE.set(allowed);
    }

    @Inject(method = "removed", at = @At("TAIL"))
    private void nearbyRecipeBook$undoCraftGridOnClose(Player player, CallbackInfo ci) {
        if (!(player.level() instanceof ServerLevel level)) return;

        Map<ItemKey, Integer> allowed = NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE.get();
        NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE.remove();

        if (allowed == null || allowed.isEmpty()) return;

        // At this point vanilla has already moved craft-grid items into the player's inventory.
        // Undo only the items which were in the craft grid at close time.
        PendingPullManager.undoIfAnyWithAllowed(level, player, player.getInventory(), allowed);
    }
}
