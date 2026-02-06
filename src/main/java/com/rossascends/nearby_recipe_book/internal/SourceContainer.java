package com.rossascends.nearby_recipe_book.internal;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.rossascends.nearby_recipe_book.mixin.accessor.AbstractHorseAccessor;

import java.util.UUID;

/**
 * A stable reference to a container source:
 *  - a BlockEntity container at a BlockPos
 *  - an Entity container by UUID (chest boat, chest minecart, etc.)
 *  - the player's Ender Chest
 */
public final class SourceContainer {
    public enum Kind { BLOCK, ENTITY, ENDER }

    private final Kind kind;
    private final BlockPos pos;
    private final UUID entityId;

    private SourceContainer(Kind kind, BlockPos pos, UUID entityId) {
        this.kind = kind;
        this.pos = pos;
        this.entityId = entityId;
    }

    public static SourceContainer block(BlockPos pos) {
        return new SourceContainer(Kind.BLOCK, pos.immutable(), null);
    }

    public static SourceContainer entity(UUID entityId) {
        return new SourceContainer(Kind.ENTITY, null, entityId);
    }

    public static SourceContainer ender() {
        return new SourceContainer(Kind.ENDER, null, null);
    }

    public Kind kind() { return kind; }

    /**
     * Resolve into a live Container. Returns null if missing/unloaded.
     */
    public Container resolve(ServerLevel level, Player player) {
        return switch (kind) {
            case BLOCK -> {
                if (pos == null) yield null;
                BlockEntity be = level.getBlockEntity(pos);
                yield (be instanceof Container c) ? c : null;
            }
            case ENTITY -> {
                if (entityId == null) yield null;
                Entity e = level.getEntity(entityId);
                if (e instanceof Container c) yield c;
                if (e instanceof AbstractChestedHorse ch && ch.hasChest()) {
                    if (ch instanceof AbstractHorseAccessor accessor) {
                        yield accessor.nearbyRecipeBook$getInventory();
                    }
                }
                yield null;
            }
            case ENDER -> {
                if (player == null) yield null;
                yield player.getEnderChestInventory();
            }
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SourceContainer other)) return false;
        if (this.kind != other.kind) return false;
        return switch (kind) {
            case BLOCK -> this.pos.equals(other.pos);
            case ENTITY -> this.entityId.equals(other.entityId);
            case ENDER -> true;
        };
    }

    @Override
    public int hashCode() {
        return switch (kind) {
            case BLOCK -> 31 * kind.hashCode() + pos.hashCode();
            case ENTITY -> 31 * kind.hashCode() + entityId.hashCode();
            case ENDER -> kind.hashCode();
        };
    }

    @Override
    public String toString() {
        return switch (kind) {
            case BLOCK -> "SourceContainer{BLOCK " + pos + "}";
            case ENTITY -> "SourceContainer{ENTITY " + entityId + "}";
            case ENDER -> "SourceContainer{ENDER}";
        };
    }
}
