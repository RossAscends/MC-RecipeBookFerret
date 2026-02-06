package com.rossascends.nearby_recipe_book.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

public final class NearbyRecipeBookConfig {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .create();

    private static final String FILE_NAME = "nearby_recipe_book.json";

    // Singleton-ish instance
    private static NearbyRecipeBookConfig instance;

    // ====== CONFIG VALUES ======
    public boolean includeEnderChest = false;
    public int radiusXZ = 10;
    public int radiusY = 10;

    // ====== LOAD/SAVE ======
    public static NearbyRecipeBookConfig get() {
        if (instance == null) {
            instance = load();
        }
        return instance;
    }

    public static void invalidateAndReload() {
        instance = load();
    }

    public static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    public static NearbyRecipeBookConfig load() {
        Path path = configPath();
        if (!Files.exists(path)) {
            NearbyRecipeBookConfig cfg = new NearbyRecipeBookConfig();
            cfg.save();
            return cfg;
        }

        try (Reader r = Files.newBufferedReader(path)) {
            NearbyRecipeBookConfig cfg = GSON.fromJson(r, NearbyRecipeBookConfig.class);
            if (cfg == null) cfg = new NearbyRecipeBookConfig();
            cfg.sanitize();
            return cfg;
        } catch (Exception e) {
            // If config is broken, fall back safely
            NearbyRecipeBookConfig cfg = new NearbyRecipeBookConfig();
            cfg.save();
            return cfg;
        }
    }

    public void save() {
        sanitize();
        Path path = configPath();
        try {
            Files.createDirectories(path.getParent());
            try (Writer w = Files.newBufferedWriter(path)) {
                GSON.toJson(this, w);
            }
        } catch (IOException ignored) {
        }
    }

    private void sanitize() {
        // Clamp to reasonable ranges so users can't break the game/UI
        if (radiusXZ < 1) radiusXZ = 1;
        if (radiusXZ > 32) radiusXZ = 32;

        if (radiusY < 0) radiusY = 0;
        if (radiusY > 32) radiusY = 32;
    }
}
