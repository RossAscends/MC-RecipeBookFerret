package com.rossascends.nearby_recipe_book.config;

import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.BooleanControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class NearbyRecipeBookConfigScreen {

    private static final String MOD_ID = "nearby_recipe_book";

    public static Screen create(Screen parent) {
        NearbyRecipeBookConfig cfg = NearbyRecipeBookConfig.get();

        // We'll build options bound to the current config instance, and save on close.
        return YetAnotherConfigLib.createBuilder()
                .title(Component.translatable("config." + MOD_ID + ".title"))
                .category(ConfigCategory.createBuilder()
                        .name(Component.translatable("config." + MOD_ID + ".category.general"))
                        .option(Option.<Boolean>createBuilder()
                                .name(Component.translatable("config." + MOD_ID + ".includeEnderChest"))
                                .description(OptionDescription.of(
                                        Component.translatable("config." + MOD_ID + ".includeEnderChest.desc")
                                ))
                                .binding(
                                        false,
                                        () -> NearbyRecipeBookConfig.get().includeEnderChest,
                                        v -> NearbyRecipeBookConfig.get().includeEnderChest = v
                                )
                                .controller(BooleanControllerBuilder::create)
                                .build())
                        .option(Option.<Integer>createBuilder()
                                .name(Component.translatable("config." + MOD_ID + ".radiusXZ"))
                                .description(OptionDescription.of(
                                        Component.translatable("config." + MOD_ID + ".radiusXZ.desc")
                                ))
                                .binding(
                                        10,
                                        () -> NearbyRecipeBookConfig.get().radiusXZ,
                                        v -> NearbyRecipeBookConfig.get().radiusXZ = v
                                )
                                .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                        .range(1, 32)
                                        .step(1))
                                .build())
                        .option(Option.<Integer>createBuilder()
                                .name(Component.translatable("config." + MOD_ID + ".radiusY"))
                                .description(OptionDescription.of(
                                        Component.translatable("config." + MOD_ID + ".radiusY.desc")
                                ))
                                .binding(
                                        10,
                                        () -> NearbyRecipeBookConfig.get().radiusY,
                                        v -> NearbyRecipeBookConfig.get().radiusY = v
                                )
                                .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                        .range(0, 32)
                                        .step(1))
                                .build())
                        .build())
                .save(() -> {
                    NearbyRecipeBookConfig.get().save();
                    // Optional: reload singleton, so changes apply immediately if your code caches values.
                    NearbyRecipeBookConfig.invalidateAndReload();
                })
                .build()
                .generateScreen(parent);
    }
}
