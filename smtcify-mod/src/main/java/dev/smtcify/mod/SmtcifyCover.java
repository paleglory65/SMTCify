package dev.smtcify.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

// Descarga la car\u00e1tula desde el helper (ya como PNG cuadrado del tama\u00f1o
// exacto en p\u00edxeles) y la registra como textura de Minecraft.
public final class SmtcifyCover {
    private static final String COVER_URL = "http://127.0.0.1:17643/cover?size=";
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_ATTEMPTS = 4;
    private static final long RETRY_DELAY_MS = 2500;
    private static final int MIN_SIZE = 32;
    private static final int MAX_SIZE = 256;

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "SMTCify-Cover");
                thread.setDaemon(true);
                return thread;
            });

    private static final AtomicBoolean BUSY = new AtomicBoolean();

    // Estado que solo toca el hilo de render (attempts tambi\u00e9n lo lee el
    // hilo de descarga, por eso es volatile).
    private static String wantedKey = "";
    private static int wantedSize;
    private static volatile int attempts;
    private static long lastAttempt;

    private static String shownKey = "";
    private static Identifier textureId;
    private static int textureSize;
    private static int counter;

    private SmtcifyCover() {
    }

    // Devuelve la textura de la canci\u00f3n actual, o null si todav\u00eda no hay
    // (el HUD dibuja entonces el marcador). Mientras llega la nueva se sigue
    // mostrando la anterior para evitar parpadeos.
    public static Identifier get(
            String title, String artist, String album, int coverGuiSize) {
        String key = title + "\n" + artist + "\n" + album;

        int scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        int size = Math.max(MIN_SIZE, Math.min(MAX_SIZE, coverGuiSize * scale));

        if (!key.equals(wantedKey) || size != wantedSize) {
            wantedKey = key;
            wantedSize = size;
            attempts = 0;
            lastAttempt = 0;
        }

        boolean upToDate = key.equals(shownKey) && size == textureSize;

        if (!upToDate && !BUSY.get()) {
            if (attempts >= MAX_ATTEMPTS) {
                // Sin car\u00e1tula para esta canci\u00f3n: se quita la anterior.
                clear();
            } else if (System.currentTimeMillis() - lastAttempt
                    >= RETRY_DELAY_MS) {
                start(key, size);
            }
        }

        return textureId;
    }

    // Lado en p\u00edxeles de la textura que devolvi\u00f3 el \u00faltimo get().
    public static int textureSize() {
        return textureSize;
    }

    private static void start(String key, int size) {
        attempts++;
        lastAttempt = System.currentTimeMillis();
        BUSY.set(true);

        try {
            EXECUTOR.execute(() -> {
                try {
                    fetch(key, size);
                } finally {
                    BUSY.set(false);
                }
            });
        } catch (RuntimeException exception) {
            BUSY.set(false);
        }
    }

    private static void fetch(String key, int size) {
        NativeImage image;

        try {
            byte[] data = download(size);

            if (data == null) {
                if (attempts >= MAX_ATTEMPTS) {
                    System.out.println(
                            "[SMTCify] Sin car\u00e1tula disponible para esta canci\u00f3n.");
                }

                return;
            }

            image = NativeImage.read(data);
        } catch (IOException | RuntimeException exception) {
            System.out.println(
                    "[SMTCify] No se pudo cargar la car\u00e1tula: " + exception);
            return;
        }

        Minecraft.getInstance().execute(() -> install(key, size, image));
    }

    private static byte[] download(int size) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                new URL(COVER_URL + size).openConnection();

        connection.setRequestMethod("GET");
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(5000);
        connection.setUseCaches(false);

        try {
            if (connection.getResponseCode() != 200) {
                return null;
            }

            try (InputStream stream = connection.getInputStream()) {
                byte[] data = stream.readNBytes(MAX_BYTES + 1);
                return data.length > MAX_BYTES ? null : data;
            }
        } finally {
            connection.disconnect();
        }
    }

    // Se ejecuta en el hilo de render.
    private static void install(String key, int size, NativeImage image) {
        // La canci\u00f3n (o el tama\u00f1o) pudo cambiar mientras se descargaba.
        if (!key.equals(wantedKey) || size != wantedSize) {
            image.close();
            return;
        }

        Minecraft client = Minecraft.getInstance();
        int width = image.getWidth();

        Identifier id = Identifier.fromNamespaceAndPath(
                "smtcify", "cover/" + (++counter));
        DynamicTexture texture = new DynamicTexture(() -> "SMTCify cover", image);
        texture.upload();
        client.getTextureManager().register(id, texture);

        if (textureId != null) {
            client.getTextureManager().release(textureId);
        }

        textureId = id;
        shownKey = key;
        textureSize = width;
    }

    private static void clear() {
        if (textureId != null) {
            Minecraft.getInstance().getTextureManager().release(textureId);
        }

        textureId = null;
        shownKey = "";
        textureSize = 0;
    }
}
