package com.rossascends.nearby_recipe_book.mixin;

import com.rossascends.nearby_recipe_book.internal.ItemKey;
import com.rossascends.nearby_recipe_book.internal.PendingPullManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingMenu;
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
 * When the crafting table UI is closed, vanilla moves items from the crafting grid
 * back into the player's inventory. If those items originally came from nearby
 * containers (pulled by this mod), we want to return them to their original sources.
 */
@Mixin(CraftingMenu.class)
public abstract class CraftingMenuMixin {

    @Unique
    private static final ThreadLocal<Map<ItemKey, Integer>> NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE = new ThreadLocal<>();

    // In CraftingMenu, slot 0 is the crafting result, slots 1..9 are the 3x3 crafting grid.
    @Unique private static final int CRAFT_START = 1;
    @Unique private static final int CRAFT_END_EXCLUSIVE = 10;

    @Inject(method = "removed", at = @At("HEAD"))
    private void nearbyRecipeBook$captureCraftGridOnClose(Player player, CallbackInfo ci) {
        if (!(player.level() instanceof ServerLevel)) return;

        CraftingMenu self = (CraftingMenu) (Object) this;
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
    private void nearbyRecipeBook$onRemoved(Player player, CallbackInfo ci) {
        // At TAIL, vanilla has already returned the grid to player inventory.
        // Now undo our pending pulls back into their source containers.
        if (!(player.level() instanceof ServerLevel serverLevel)) return;

        Map<ItemKey, Integer> allowed = NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE.get();
        NEARBY_RECIPE_BOOK$ALLOWED_ON_CLOSE.remove();

        if (allowed == null || allowed.isEmpty()) return;

        PendingPullManager.undoIfAnyWithAllowed(serverLevel, player, player.getInventory(), allowed);
    }
}
