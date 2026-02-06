package com.rossascends.nearby_recipe_book.mixin;

import com.rossascends.nearby_recipe_book.config.NearbyRecipeBookConfig;
import com.rossascends.nearby_recipe_book.internal.BundleOps;
import com.rossascends.nearby_recipe_book.internal.PendingPull;
import com.rossascends.nearby_recipe_book.internal.PendingPullManager;
import com.rossascends.nearby_recipe_book.internal.SourceContainer;
import com.rossascends.nearby_recipe_book.internal.ItemKey;
import com.rossascends.nearby_recipe_book.mixin.accessor.ShapelessRecipeAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.recipebook.ServerPlaceRecipe;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.*;

@Mixin(ServerPlaceRecipe.class)
public abstract class ServerPlaceRecipeMixin {

    @Unique private static final int RADIUS_XZ = 10;
    @Unique private static final int RADIUS_Y  = 10;
    @Unique private static final int RADIUS_MAX = 32;

    /**
     * At the start of a recipe click, capture what is currently in the crafting grid.
     * On recipe swap, vanilla dumps the old grid into inventory; we only want to undo
     * (return-to-source) the portion that was actually still in the grid at swap-time.
     * Anything the user manually moved from grid -> inventory should NOT be undone.
     */
    @Unique
    private static final ThreadLocal<Map<ItemKey, Integer>> NEARBYRB_ALLOWED_UNDO = new ThreadLocal<>();

    // NOTE: Pending undo is managed globally in PendingPullManager.

    @Unique
    private static void log(String msg) {
        System.out.println("[NearbyRecipeBook][Server] " + msg);
    }

    @Unique
    private static int getRadiusXZ() {
        try {
            return clampRadius(NearbyRecipeBookConfig.get().radiusXZ, RADIUS_XZ);
        } catch (Throwable t) {
            return RADIUS_XZ;
        }
    }

    @Unique
    private static int getRadiusY() {
        try {
            return clampRadius(NearbyRecipeBookConfig.get().radiusY, RADIUS_Y);
        } catch (Throwable t) {
            return RADIUS_Y;
        }
    }

    @Unique
    private static int clampRadius(int value, int fallback) {
        if (value < 0) return Math.max(fallback, 0);
        return Math.min(Math.max(value, 0), RADIUS_MAX);
    }

    @Unique
    private static List<Slot> collectCraftGridSlots(List<Slot> list, List<Slot> list2, int gridW, int gridH) {
        int gridSize = Math.max(gridW * gridH, 0);
        Set<Slot> out = Collections.newSetFromMap(new IdentityHashMap<>());

        addCraftGridSlots(out, list, gridSize);
        addCraftGridSlots(out, list2, gridSize);

        if (!out.isEmpty()) {
            return new ArrayList<>(out);
        }

        // Fallback: choose the smaller list (typically the craft grid) to avoid undoing inventory.
        List<Slot> craftSlots = list;
        if (list2 != null && (craftSlots == null || list2.size() < craftSlots.size())) {
            craftSlots = list2;
        }
        return craftSlots == null ? Collections.emptyList() : craftSlots;
    }

    @Unique
    private static void addCraftGridSlots(Set<Slot> out, List<Slot> slots, int gridSize) {
        if (slots == null || gridSize <= 0) return;

        for (Slot s : slots) {
            if (s == null) continue;
            Container c = s.container;
            if (c == null) continue;
            if (c.getContainerSize() != gridSize) continue;
            out.add(s);
        }
    }

    // -------------------------------------------------------------------------
    // Main injection: BEFORE tryPlaceRecipe (after vanilla cleared grid)
    // -------------------------------------------------------------------------

    @Inject(method = "placeRecipe", at = @At("HEAD"))
    private static <I extends RecipeInput, R extends Recipe<I>> void nearbyRecipeBook$captureAllowedUndoCounts(
            ServerPlaceRecipe.CraftingMenuAccess<R> craftingMenuAccess,
            int i,
            int j,
            List<Slot> list,
            List<Slot> list2,
            Inventory inventory,
            RecipeHolder<R> recipeHolder,
            boolean useMaxItems,
            boolean bl2,
            CallbackInfoReturnable<RecipeBookMenu.PostPlaceAction> cir
    ) {
        // Capture what is currently in the crafting INPUT grid prior to vanilla dumping it.
        // We only want to undo (return-to-source) the portion that was actually still in the grid
        // at swap-time. Anything the user manually moved from grid -> inventory should NOT be undone.
        try {
            Map<ItemKey, Integer> allowed = new HashMap<>();

            List<Slot> craftSlots = collectCraftGridSlots(list, list2, i, j);

            // Some menus include the result slot in this list (size == grid + 1). If so, skip index 0.
            int skip = (craftSlots.size() == (i * j) + 1) ? 1 : 0;
            for (int idx = skip; idx < craftSlots.size(); idx++) {
                Slot s = craftSlots.get(idx);
                if (s == null) continue;
                ItemStack st = s.getItem();
                if (st == null || st.isEmpty()) continue;
                ItemKey key = ItemKey.of(st);
                allowed.merge(key, st.getCount(), Integer::sum);
            }

            NEARBYRB_ALLOWED_UNDO.set(allowed);
        } catch (Throwable t) {
            // Best-effort; if anything goes wrong, fall back to unrestricted undo.
            NEARBYRB_ALLOWED_UNDO.remove();
        }
    }

    @Inject(
            method = "placeRecipe",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/recipebook/ServerPlaceRecipe;tryPlaceRecipe(Lnet/minecraft/world/item/crafting/RecipeHolder;Lnet/minecraft/world/entity/player/StackedItemContents;)Lnet/minecraft/world/inventory/RecipeBookMenu$PostPlaceAction;",
                    shift = At.Shift.BEFORE
            ),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private static <I extends RecipeInput, R extends Recipe<I>> void nearbyRecipeBook$augmentAndPull(
            ServerPlaceRecipe.CraftingMenuAccess<R> craftingMenuAccess,
            int i,
            int j,
            List<Slot> list,
            List<Slot> list2,
            Inventory inventory,
            RecipeHolder<R> recipeHolder,
            boolean useMaxItems,
            boolean bl2,
            CallbackInfoReturnable<RecipeBookMenu.PostPlaceAction> cir,
            ServerPlaceRecipe<R> serverPlaceRecipe,
            StackedItemContents stackedItemContents
    ) {
        Player player = inventory.player;
        if (!(player.level() instanceof ServerLevel level)) return;

        boolean enderNearby = isEnderChestEnabled() && hasNearbyEnderChest(level, player.blockPosition());

        // Ensure we have a pending record (per-player) to accumulate all pulls from containers.
        // We intentionally DO NOT "swap" or reset this record per click because users can:
        //  - press the same recipe multiple times (bulk-stacking)
        //  - swap recipes repeatedly
        // Vanilla may dump and then immediately reuse grid items; returning to sources must
        // be driven by what actually ends up in the player's inventory.
        PendingPullManager.getOrCreate(player, level);

        // 1) Add nearby containers (world entities + block entities) to craft-ability test
        int addedWorld = addNearbyContainersToStackedItemContents(level, player.blockPosition(), player, stackedItemContents);

        // 1b) Add bundle contents from player inventory to craft-ability test
        int addedBundles = BundleOps.addBundleContentsFromInventory(inventory, stackedItemContents);

        // 2) Optionally add Ender Chest contents to craft-ability test
        int addedEnder = 0;
        if (enderNearby) {
            addedEnder = addEnderChestToStackedItemContents(player, stackedItemContents);
        }

        var recipe = recipeHolder.value();
        if (!stackedItemContents.canCraft(recipe, null)) {
            return;
        }

        if (!canSatisfyOneCraftFromInvPlusSources(level, player.blockPosition(), player, inventory, recipe, i, j, enderNearby)) {
            return;
        }

        // Pending record that accumulates pulls until they're either consumed by crafting
        // or returned to their original sources.
        PendingPull pending = PendingPullManager.getOrCreate(player, level);

        // Pull exact ingredients for ONE craft (bulk) + record what we pulled.
        pullExactIngredientsForOneCraftBulk(level, player.blockPosition(), player, inventory, recipe, i, j, pending, enderNearby);

        // Vanilla continues, places recipe into grid using inventory, etc.
    }

    // -------------------------------------------------------------------------
    // NEW: TAIL injection — undo leftovers after vanilla placed the recipe
    // -------------------------------------------------------------------------

    @Inject(method = "placeRecipe", at = @At("TAIL"))
    private static <I extends RecipeInput, R extends Recipe<I>> void nearbyRecipeBook$undoLeftoversAfterPlace(
            ServerPlaceRecipe.CraftingMenuAccess<R> craftingMenuAccess,
            int i,
            int j,
            List<Slot> list,
            List<Slot> list2,
            Inventory inventory,
            RecipeHolder<R> recipeHolder,
            boolean useMaxItems,
            boolean bl2,
            CallbackInfoReturnable<RecipeBookMenu.PostPlaceAction> cir
    ) {
        Player player = inventory.player;
        if (!(player.level() instanceof ServerLevel level)) return;

        // We staged the previous pending pull at the start of this placeRecipe call.
        // At TAIL, vanilla has now:
        //  1) dumped old grid -> player inventory
        //  2) consumed whatever it needs from player inventory for the newly-selected recipe
        // Any leftovers from step (1) that were NOT reused by step (2) remain in player inventory.
        // Those leftovers should be returned to their original sources.
        PendingPull pending = PendingPullManager.get(player);
        if (pending == null || pending.isEmpty()) return;

        if (!pending.dimensionKey().equals(level.dimension())) {
            log("TAIL undo: dimension changed; dropping pending for " + player.getScoreboardName());
            PendingPullManager.clear(player);
            return;
        }

        log("TAIL undo starting: player=" + player.getScoreboardName() + " pending=" + pending.debugSummary());
        // Vanilla has already dumped the old grid into inventory and then re-consumed what it needs.
        // Return any leftover container-sourced items from inventory back to their source containers.
        // IMPORTANT: only undo the portion that was actually in the crafting grid at swap-time.
        // If the user manually moved pulled items from grid -> inventory, those should remain.
        Map<ItemKey, Integer> allowed = NEARBYRB_ALLOWED_UNDO.get();
        try {
            if (allowed != null) {
                PendingPullManager.undoIfAny(level, player, inventory, allowed);
            } else {
                PendingPullManager.undoIfAny(level, player, inventory);
            }
        } finally {
            NEARBYRB_ALLOWED_UNDO.remove();
        }
        PendingPull after = PendingPullManager.get(player);
        log("TAIL undo complete: pendingNow=" + (after == null ? "<cleared>" : after.debugSummary()));
    }

    // -------------------------------------------------------------------------
    // Config
    // -------------------------------------------------------------------------

    @Unique
    private static boolean isEnderChestEnabled() {
        try {
            return NearbyRecipeBookConfig.get().includeEnderChest;
        } catch (Throwable t) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Ingredient slot extraction (one craft)
    // -------------------------------------------------------------------------

    @Unique
    private static <I extends RecipeInput> ArrayList<Ingredient> getOneCraftIngredientSlots(Recipe<I> recipe, int gridW, int gridH) {
        ArrayList<Ingredient> slots = new ArrayList<>();

        if (recipe instanceof net.minecraft.world.item.crafting.ShapedRecipe shaped) {
            int w = shaped.getWidth();
            int h = shaped.getHeight();
            if (w > gridW || h > gridH) return slots;

            List<Optional<Ingredient>> ings = shaped.getIngredients();
            for (Optional<Ingredient> opt : ings) {
                if (opt.isEmpty()) continue;
                Ingredient ing = opt.get();
                if (ing.isEmpty()) continue;
                slots.add(ing);
            }
            return slots;
        }

        if (recipe instanceof net.minecraft.world.item.crafting.ShapelessRecipe shapeless) {
            List<Ingredient> ings = ((ShapelessRecipeAccessor) shapeless).nearbyRecipeBook$getIngredients();
            for (Ingredient ing : ings) {
                if (ing == null || ing.isEmpty()) continue;
                slots.add(ing);
            }
            return slots;
        }

        return slots;
    }

    // -------------------------------------------------------------------------
    // Counting helpers
    // -------------------------------------------------------------------------

    @Unique
    private static int countMatchingInInventory(Inventory inv, Ingredient ing) {
        int count = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            if (ing.test(s)) count += s.getCount();
        }
        return count;
    }

    @Unique
    private static int countMatchingInContainer(Container c, Ingredient ing) {
        int count = 0;
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack s = c.getItem(i);
            if (s.isEmpty()) continue;
            if (ing.test(s)) count += s.getCount();
        }
        return count;
    }

    @Unique
    private static int countMatchingInNearby(ServerLevel level, BlockPos center, Player player, Ingredient ing) {
        int count = 0;
        for (SourceContainer sc : getNearbyWorldContainers(level, center)) {
            Container c = sc.resolve(level, player);
            if (c != null) count += countMatchingInContainer(c, ing);
        }
        return count;
    }

    @Unique
    private static int countMatchingInEnderChest(Player player, Ingredient ing) {
        return countMatchingInContainer(player.getEnderChestInventory(), ing);
    }

    // -------------------------------------------------------------------------
    // Inventory insertion
    // -------------------------------------------------------------------------

    @Unique
    private static boolean insertIntoPlayerInventory(Inventory inv, ItemStack stack) {
        // merge into existing stacks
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

        // empty slots
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty()) continue;

            inv.setItem(i, stack.copy());
            stack.setCount(0);
            return true;
        }

        return false;
    }

    // -------------------------------------------------------------------------
    // Satisfy check: inv + nearby (+ ender)
    // -------------------------------------------------------------------------

    @Unique
    private static <I extends RecipeInput> boolean canSatisfyOneCraftFromInvPlusSources(
            ServerLevel level,
            BlockPos center,
            Player player,
            Inventory inv,
            Recipe<I> recipe,
            int gridW,
            int gridH,
            boolean allowEnder
    ) {
        ArrayList<Ingredient> slots = getOneCraftIngredientSlots(recipe, gridW, gridH);
        if (slots.isEmpty()) return false;

        IdentityHashMap<Ingredient, Integer> required = new IdentityHashMap<>();
        for (Ingredient ing : slots) {
            required.put(ing, required.getOrDefault(ing, 0) + 1);
        }

        for (Map.Entry<Ingredient, Integer> e : required.entrySet()) {
            Ingredient ing = e.getKey();
            int req = e.getValue();

            int available = countMatchingInInventory(inv, ing)
                    + BundleOps.countMatchingInBundlesInInventory(inv, ing)
                    + countMatchingInNearby(level, center, player, ing);

            if (allowEnder) {
                available += countMatchingInEnderChest(player, ing);
            }
            if (available < req) return false;
        }

        return true;
    }

    // -------------------------------------------------------------------------
    // Bulk pull + record into PendingPull
    // -------------------------------------------------------------------------

    @Unique
    private static <I extends RecipeInput> void pullExactIngredientsForOneCraftBulk(
            ServerLevel level,
            BlockPos center,
            Player player,
            Inventory inv,
            Recipe<I> recipe,
            int gridW,
            int gridH,
            PendingPull pending,
            boolean allowEnder
    ) {
        ArrayList<Ingredient> slots = getOneCraftIngredientSlots(recipe, gridW, gridH);
        if (slots.isEmpty()) return;

        IdentityHashMap<Ingredient, Integer> need = new IdentityHashMap<>();
        for (Ingredient ing : slots) {
            need.put(ing, need.getOrDefault(ing, 0) + 1);
        }

        // Reduce by existing inventory (this includes dumped old-grid items, which is desired)
        for (Map.Entry<Ingredient, Integer> e : new ArrayList<>(need.entrySet())) {
            Ingredient ing = e.getKey();
            int req = e.getValue();
            int have = countMatchingInInventory(inv, ing);
            need.put(ing, Math.max(req - have, 0));
        }

        if (allNeedsSatisfied(need)) return;

        if (!pullFromBundlesInInventory(inv, need, pending)) return;

        // Sources: ender first (optional), then nearby world containers
        List<SourceContainer> sources = new ArrayList<>();
        if (allowEnder) sources.add(SourceContainer.ender());
        sources.addAll(getNearbyWorldContainers(level, center));

        for (SourceContainer sc : sources) {
            if (allNeedsSatisfied(need)) break;
            if (!pullFromContainerOnce(sc, level, player, inv, need, pending)) return;
        }
    }

    @Unique
    private static boolean allNeedsSatisfied(IdentityHashMap<Ingredient, Integer> need) {
        for (int v : need.values()) {
            if (v > 0) return false;
        }
        return true;
    }

    /**
     * Pull as much as needed from this source in one pass.
     * RECORDS pulled amounts into PendingPull for later undo of leftovers.
     */
    @Unique
    private static boolean pullFromContainerOnce(
            SourceContainer source,
            ServerLevel level,
            Player player,
            Inventory inv,
            IdentityHashMap<Ingredient, Integer> need,
            PendingPull pending
    ) {
        Container c = source.resolve(level, player);
        if (c == null) return true;

        boolean changed = false;

        for (int slot = 0; slot < c.getContainerSize(); slot++) {
            ItemStack stack = c.getItem(slot);
            if (stack.isEmpty()) continue;

            Ingredient matched = null;
            int neededCount = 0;

            for (Map.Entry<Ingredient, Integer> e : need.entrySet()) {
                int n = e.getValue();
                if (n <= 0) continue;
                Ingredient ing = e.getKey();
                if (!ing.test(stack)) continue;

                if (n > neededCount) {
                    matched = ing;
                    neededCount = n;
                }
            }

            if (matched == null) continue;

            int take = Math.min(neededCount, stack.getCount());
            if (take <= 0) continue;

            ItemStack moving = stack.copy();
            moving.setCount(take);

            if (!insertIntoPlayerInventory(inv, moving.copy())) {
                return false;
            }

            log("PULL take=" + take + " item=" + moving.getItem() + " cntSrc=" + source
                    + " (slot=" + slot + ")");

            // IMPORTANT: record using the MOVED stack identity (not the live container stack reference)
            pending.record(source, moving, take);

            stack.shrink(take);
            c.setItem(slot, stack);

            need.put(matched, neededCount - take);
            changed = true;

            if (allNeedsSatisfied(need)) break;
        }

        if (changed) c.setChanged();
        return true;
    }

    @Unique
    private static boolean pullFromBundlesInInventory(
            Inventory inv,
            IdentityHashMap<Ingredient, Integer> need,
            PendingPull pending
    ) {
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack bundle = inv.getItem(slot);
            if (!BundleOps.isBundle(bundle)) continue;
            if (!pullFromBundleOnce(bundle, inv, need, pending, slot)) return false;
            if (allNeedsSatisfied(need)) break;
        }
        return true;
    }

    @Unique
    private static boolean pullFromBundleOnce(
            ItemStack bundle,
            Inventory inv,
            IdentityHashMap<Ingredient, Integer> need,
            PendingPull pending,
            int slotIndex
    ) {
        List<ItemStack> items = BundleOps.listBundleItemsCopy(bundle);
        if (items.isEmpty()) return true;

        boolean changed = false;

        for (ItemStack stack : items) {
            if (stack.isEmpty()) continue;

            Ingredient matched = null;
            int neededCount = 0;

            for (Map.Entry<Ingredient, Integer> e : need.entrySet()) {
                int n = e.getValue();
                if (n <= 0) continue;
                Ingredient ing = e.getKey();
                if (!ing.test(stack)) continue;

                if (n > neededCount) {
                    matched = ing;
                    neededCount = n;
                }
            }

            if (matched == null) continue;

            int take = Math.min(neededCount, stack.getCount());
            if (take <= 0) continue;

            ItemStack moving = stack.copy();
            moving.setCount(take);

            int removed = BundleOps.removeMatchingFromBundle(bundle, stack, take);
            if (removed <= 0) continue;
            moving.setCount(removed);

            if (!insertIntoPlayerInventory(inv, moving.copy())) {
                BundleOps.insertIntoBundle(bundle, moving);
                return false;
            }

            pending.record(SourceContainer.bundle(slotIndex), moving, moving.getCount());

            need.put(matched, neededCount - removed);
            changed = true;

            if (allNeedsSatisfied(need)) break;
        }

        if (changed) inv.setChanged();
        return true;
    }

    // -------------------------------------------------------------------------
    // Add to StackedItemContents (craftability)
    // -------------------------------------------------------------------------

    @Unique
    private static int addNearbyContainersToStackedItemContents(ServerLevel level, BlockPos center, Player player, StackedItemContents out) {
        int count = 0;
        for (SourceContainer sc : getNearbyWorldContainers(level, center)) {
            Container c = sc.resolve(level, player);
            if (c == null) continue;
            for (int i = 0; i < c.getContainerSize(); i++) {
                ItemStack s = c.getItem(i);
                if (s.isEmpty()) continue;
                out.accountStack(s);
                count++;
            }
        }
        return count;
    }

    @Unique
    private static int addEnderChestToStackedItemContents(Player player, StackedItemContents out) {
        int count = 0;
        Container ender = player.getEnderChestInventory();
        for (int i = 0; i < ender.getContainerSize(); i++) {
            ItemStack stack = ender.getItem(i);
            if (stack.isEmpty()) continue;
            out.accountStack(stack);
            count++;
        }
        return count;
    }

    // -------------------------------------------------------------------------
    // Nearby container discovery
    // -------------------------------------------------------------------------

    @Unique
    private static List<SourceContainer> getNearbyWorldContainers(ServerLevel level, BlockPos center) {
        final int r = getRadiusXZ();
        final int y = getRadiusY();

        Set<SourceContainer> out = new LinkedHashSet<>();

        // 1) BlockEntity containers
        final int r2 = r * r;
        for (int dy = -y; dy <= y; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dz * dz > r2) continue;

                    BlockPos p = center.offset(dx, dy, dz);
                    BlockEntity be = level.getBlockEntity(p);
                    if (be instanceof Container) {
                        out.add(SourceContainer.block(p));
                    }
                }
            }
        }

        // 2) Entity containers (ChestBoat, MinecartChest, etc.)
        AABB box = new AABB(
                center.getX() - r, center.getY() - y, center.getZ() - r,
                center.getX() + r + 1, center.getY() + y + 1, center.getZ() + r + 1
        );

        List<Entity> entities = level.getEntities((Entity) null, box, e ->
                e instanceof Container || (e instanceof AbstractChestedHorse ch && ch.hasChest()));
        for (Entity e : entities) {
            if (e instanceof AbstractChestedHorse ch && ch.hasChest()) {
                log("found chested horse entity=" + e.getUUID());
            }
            out.add(SourceContainer.entity(e.getUUID()));
        }

        return new ArrayList<>(out);
    }

    @Unique
    private static boolean hasNearbyEnderChest(ServerLevel level, BlockPos center) {
        final int r = getRadiusXZ();
        final int y = getRadiusY();
        final int r2 = r * r;

        for (int dy = -y; dy <= y; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dz * dz > r2) continue;
                    BlockPos p = center.offset(dx, dy, dz);
                    if (level.getBlockState(p).is(Blocks.ENDER_CHEST)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
