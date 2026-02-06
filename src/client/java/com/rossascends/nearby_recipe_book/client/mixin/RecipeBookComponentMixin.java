package com.rossascends.nearby_recipe_book.client.mixin;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import com.rossascends.nearby_recipe_book.mixin.accessor.AbstractHorseAccessor;
import com.rossascends.nearby_recipe_book.internal.BundleOps;


import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Environment(EnvType.CLIENT)
@Mixin(RecipeBookComponent.class)
public abstract class RecipeBookComponentMixin {

    @Unique private static long lastSnapshotMs = 0L;
    @Unique private static List<ItemStack> snapshotStacks = Collections.emptyList();
    @Unique private static boolean snapshotInFlight = false;

    @Unique private static final long SNAPSHOT_TTL_MS = 1000; // tweak if desired
    @Unique private static long lastAppliedSnapshotMs = 0L;

    // Track screen changes so we can force a refresh when the inventory screen opens.
    // In some cases (2x2 crafting), Minecraft doesn't populate craftable recipes until
    // the player clicks inside the inventory; forcing updateStackedContents once fixes that.
    @Unique private static int lastScreenIdentity = 0;

    @Shadow protected Minecraft minecraft;
    @Final @Shadow private StackedItemContents stackedContents;
    @Final @Shadow protected RecipeBookMenu menu;

    // ---- Config accessors (keep these tiny and safe) ----

    @Unique
    private static int radiusXZ() {
        return com.rossascends.nearby_recipe_book.config.NearbyRecipeBookConfig.get().radiusXZ;
    }

    @Unique
    private static int radiusY() {
        return com.rossascends.nearby_recipe_book.config.NearbyRecipeBookConfig.get().radiusY;
    }

    @Unique
    private static boolean includeEnderChest() {
        try {
            return com.rossascends.nearby_recipe_book.config.NearbyRecipeBookConfig.get().includeEnderChest;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- Apply snapshot after it arrives (tick) ----

    @Inject(method = "tick", at = @At("TAIL"))
    private void nearbyRecipeBook$tickApplySnapshot(CallbackInfo ci) {
        if (this.minecraft == null || this.minecraft.player == null) return;
        if (this.minecraft.screen == null) return;

        // On some screens (notably the 2x2 inventory crafting), the recipe book
        // doesn't refresh its stackedContents until the player clicks in the inventory.
        // Force one refresh when the screen instance changes.
        int screenId = System.identityHashCode(this.minecraft.screen);
        if (screenId != lastScreenIdentity) {
            lastScreenIdentity = screenId;
            // Triggers vanilla rebuild of stackedContents, then our updateStackedContents
            // injection will apply nearby snapshot logic.
            this.nearbyRecipeBook$invokeUpdateStackedContents();
        }

        if (lastSnapshotMs == 0L || lastSnapshotMs == lastAppliedSnapshotMs) return;

        int applied = 0;
        for (ItemStack s : snapshotStacks) {
            if (s == null || s.isEmpty()) continue;
            this.stackedContents.accountStack(s);
            applied++;
        }

        lastAppliedSnapshotMs = lastSnapshotMs;

        // Force the book to re-evaluate craftable recipes & rebuild lists
        this.nearbyRecipeBook$invokeSelectMatchingRecipes();
        this.nearbyRecipeBook$invokeUpdateCollections(false, this.nearbyRecipeBook$invokeIsFiltering());

        System.out.println("[NearbyRecipeBook] tick applied snapshot stacks=" + applied);
    }

    // ---- Hook where vanilla rebuilds stackedContents ----

    @Inject(
            method = "updateStackedContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/inventory/RecipeBookMenu;fillCraftSlotsStackedContents(Lnet/minecraft/world/entity/player/StackedItemContents;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void nearbyRecipeBook$addNearbyContainers(CallbackInfo ci) {
        if (this.minecraft == null || this.minecraft.player == null) return;
        if (this.minecraft.screen == null) return;

        long now = System.currentTimeMillis();

        // If cache is fresh, apply it immediately.
        if (now - lastSnapshotMs <= SNAPSHOT_TTL_MS) {
            int applied = 0;
            for (ItemStack s : snapshotStacks) {
                if (s == null || s.isEmpty()) continue;
                this.stackedContents.accountStack(s);
                applied++;
            }
            applied += BundleOps.addBundleContentsFromInventory(this.minecraft.player.getInventory(), this.stackedContents);
            // NOTE: vanilla calls selectMatchingRecipes/updateCollections later in this method chain,
            // but on some screens it can be safer to force refresh. You already do it in tick, so OK.
            System.out.println("[NearbyRecipeBook] applied snapshot stacks=" + applied);
            return;
        }

        BundleOps.addBundleContentsFromInventory(this.minecraft.player.getInventory(), this.stackedContents);

        // Otherwise request a new snapshot from the server thread (singleplayer only)
        requestServerSnapshotIfPossible(now);
    }

    // ---- Snapshot request (integrated server) ----

    @Unique
    private void requestServerSnapshotIfPossible(long nowMs) {
        var server = this.minecraft.getSingleplayerServer();
        if (server == null) {
            // Multiplayer: you *cannot* safely read real container contents client-side.
            // Ender chest also is not guaranteed to be synced unless opened (and even then, not reliable).
            System.out.println("[NearbyRecipeBook] no integrated server; cannot snapshot containers/ender");
            return;
        }

        if (snapshotInFlight) return;
        snapshotInFlight = true;

        var clientPlayer = this.minecraft.player;
        var dimension = clientPlayer.level().dimension();
        BlockPos center = clientPlayer.blockPosition();
        var playerUuid = clientPlayer.getUUID();

        server.execute(() -> {
            try {
                var serverLevel = server.getLevel(dimension);
                if (serverLevel == null) return;

                ArrayList<ItemStack> stacks = new ArrayList<>(256);

                int foundNearby = collectNearbyContainerStacks(serverLevel, center, stacks);

                int foundEnder = 0;
                if (includeEnderChest() && hasNearbyEnderChest(serverLevel, center)) {
                    ServerPlayer sp = server.getPlayerList().getPlayer(playerUuid);
                    if (sp != null) {
                        foundEnder = collectEnderChestStacks(sp, stacks);
                    }
                }

                snapshotStacks = stacks;
                lastSnapshotMs = nowMs;

                System.out.println("[NearbyRecipeBook] snapshot collected nearby=" + foundNearby + " ender=" + foundEnder);
            } finally {
                snapshotInFlight = false;
            }
        });
    }

    @Unique
    private static int collectNearbyContainerStacks(net.minecraft.server.level.ServerLevel level, BlockPos center, List<ItemStack> outStacks) {
        final int r = radiusXZ();
        final int y = radiusY();
        final int r2 = r * r;

        int nonEmpty = 0;

        for (int dy = -radiusY(); dy <= radiusY(); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dz * dz > r2) continue;

                    BlockPos p = center.offset(dx, dy, dz);
                    var be = level.getBlockEntity(p);
                    if (!(be instanceof Container container)) continue;

                    int size = container.getContainerSize();
                    for (int i = 0; i < size; i++) {
                        ItemStack stack = container.getItem(i);
                        if (stack.isEmpty()) continue;

                        outStacks.add(stack.copy()); // don’t leak live refs
                        nonEmpty++;
                    }
                }
            }
        }

        // 2) Entity containers (ChestBoat, MinecartChest, etc.)
        AABB box = new AABB(
                center.getX() - r, center.getY() - y, center.getZ() - r,
                center.getX() + r + 1, center.getY() + y + 1, center.getZ() + r + 1
        );

        java.util.List<Entity> entities = level.getEntities((Entity) null, box, e ->
                e instanceof Container || (e instanceof AbstractChestedHorse ch && ch.hasChest()));
        for (Entity e : entities) {
            if (e instanceof AbstractChestedHorse ch && ch.hasChest()) {
                System.out.println("[NearbyRecipeBook] found chested horse entity=" + e.getUUID());
            }
            Container c;
            if (e instanceof Container container) {
                c = container;
            } else if (e instanceof AbstractChestedHorse ch && ch.hasChest() && ch instanceof AbstractHorseAccessor accessor) {
                c = accessor.nearbyRecipeBook$getInventory();
            } else {
                continue;
            }

            int size = c.getContainerSize();
            for (int i = 0; i < size; i++) {
                ItemStack stack = c.getItem(i);
                if (stack.isEmpty()) continue;
                outStacks.add(stack.copy());
                nonEmpty++;
            }
        }

        return nonEmpty;
    }

    @Unique
    private static boolean hasNearbyEnderChest(net.minecraft.server.level.ServerLevel level, BlockPos center) {
        final int r = radiusXZ();
        final int y = radiusY();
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

    @Unique
    private static int collectEnderChestStacks(ServerPlayer player, List<ItemStack> outStacks) {
        int nonEmpty = 0;
        Container ender = player.getEnderChestInventory();
        int size = ender.getContainerSize();

        for (int i = 0; i < size; i++) {
            ItemStack stack = ender.getItem(i);
            if (stack.isEmpty()) continue;

            outStacks.add(stack.copy());
            nonEmpty++;
        }

        return nonEmpty;
    }

    // ---- Invokers into RecipeBookComponent internals ----

    @org.spongepowered.asm.mixin.gen.Invoker("selectMatchingRecipes")
    protected abstract void nearbyRecipeBook$invokeSelectMatchingRecipes();

    @org.spongepowered.asm.mixin.gen.Invoker("updateStackedContents")
    protected abstract void nearbyRecipeBook$invokeUpdateStackedContents();

    @org.spongepowered.asm.mixin.gen.Invoker("updateCollections")
    protected abstract void nearbyRecipeBook$invokeUpdateCollections(boolean bl, boolean filtering);

    @org.spongepowered.asm.mixin.gen.Invoker("isFiltering")
    protected abstract boolean nearbyRecipeBook$invokeIsFiltering();
}
