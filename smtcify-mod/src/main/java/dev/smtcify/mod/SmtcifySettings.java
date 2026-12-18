package dev.smtcify.mod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class SmtcifySettings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static boolean hudEnabled = true;
    public static boolean chatNotifications = true;
    public static int backgroundOpacity = 70;
    public static int hudX = 8;
    public static int hudY = 8;
    public static boolean hudLocked = true;

    private SmtcifySettings() {
    }

    private static Path file() {
        return FabricLoader.getInstance()
                .getConfigDir()
                .resolve("smtcify.json");
    }

    // Se llama una vez al iniciar el mod. Si el archivo no existe o est\u00e1
    // da\u00f1ado, se conservan los valores por defecto.
    public static void load() {
        Path file = file();

        if (!Files.isRegularFile(file)) {
            return;
        }

        try {
            JsonObject json = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)
            ).getAsJsonObject();

            hudEnabled = readBoolean(json, "hudEnabled", hudEnabled);
            chatNotifications = readBoolean(
                    json, "chatNotifications", chatNotifications);
            backgroundOpacity = Math.max(0, Math.min(100,
                    readInt(json, "backgroundOpacity", backgroundOpacity)));
            hudX = readInt(json, "hudX", hudX);
            hudY = readInt(json, "hudY", hudY);
            hudLocked = readBoolean(json, "hudLocked", hudLocked);
        } catch (Exception exception) {
            System.out.println("[SMTCify] No se pudo leer smtcify.json: "
                    + exception);
        }
    }

    public static void save() {
        Path file = file();
        Path temp = file.resolveSibling("smtcify.json.tmp");

        JsonObject json = new JsonObject();
        json.addProperty("hudEnabled", hudEnabled);
        json.addProperty("chatNotifications", chatNotifications);
        json.addProperty("backgroundOpacity", backgroundOpacity);
        json.addProperty("hudX", hudX);
        json.addProperty("hudY", hudY);
        json.addProperty("hudLocked", hudLocked);

        try {
            Files.writeString(temp, GSON.toJson(json) + System.lineSeparator(),
                    StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException exception) {
            System.out.println("[SMTCify] No se pudo guardar smtcify.json: "
                    + exception);
        }
    }

    private static boolean readBoolean(
            JsonObject json, String key, boolean fallback) {
        try {
            return json.has(key) ? json.get(key).getAsBoolean() : fallback;
        } catch (RuntimeException exception) {
            return fallback;
        }
    }

    private static int readInt(JsonObject json, String key, int fallback) {
        try {
            return json.has(key) ? json.get(key).getAsInt() : fallback;
        } catch (RuntimeException exception) {
            return fallback;
        }
    }
}
