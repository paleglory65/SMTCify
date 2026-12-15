
package dev.smtcify.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SmtcifyCover {
    private static final String COVER_URL = "http://127.0.0.1:17643/cover?size=";
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_ATTEMPTS = 8;
    private static final long RETRY_DELAY_MS = 2500;
    private static final long STALE_RETRY_DELAY_MS = 700;
    private static final int MIN_SIZE = 32;
    private static final int MAX_SIZE = 256;

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "SMTCify-Cover");
                thread.setDaemon(true);
                return thread;
            });

    private static final AtomicBoolean BUSY = new AtomicBoolean();

    // State accessed by the render thread (attempts is also read by the
    // download thread, so it is volatile).
    private static String wantedKey = "";
    private static int wantedSize;
    private static volatile int attempts;
    private static volatile boolean lastStale;
    private static long lastAttempt;

    private static String shownKey = "";
    private static Identifier textureId;
    private static int textureSize;
    private static int counter;

    private SmtcifyCover() {
    }

    // Returns the current track's texture, or null if it is not available yet.
    // The previous cover remains visible while the new one is being fetched
    // to prevent flickering. The HUD displays a placeholder when unavailable.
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
                clear();
            } else if (System.currentTimeMillis() - lastAttempt
                    >= (lastStale ? STALE_RETRY_DELAY_MS : RETRY_DELAY_MS)) {
                start(key, size, title);
            }
        }

        return textureId;
    }

    // Returns the pixel size of the texture from the last get() call.
    public static int textureSize() {
        return textureSize;
    }

    private static void start(String key, int size, String title) {
        attempts++;
        lastAttempt = System.currentTimeMillis();
        BUSY.set(true);

        try {
            EXECUTOR.execute(() -> {
                try {
                    fetch(key, size, title);
                } finally {
                    BUSY.set(false);
                }
            });
        } catch (RuntimeException exception) {
            BUSY.set(false);
        }
    }

    private static void fetch(String key, int size, String title) {
        NativeImage image;

        try {
            byte[] data = download(size, title);

            if (data == null) {
                if (attempts >= MAX_ATTEMPTS) {
                    System.out.println(
                            "[SMTCify] No cover available for this track.");
                }

                return;
            }

            image = NativeImage.read(data);
        } catch (IOException | RuntimeException exception) {
            System.out.println(
                    "[SMTCify] Failed to load cover: " + exception);
            return;
        }

        Minecraft.getInstance().execute(() -> install(key, size, image));
    }

    private static byte[] download(int size, String title) throws IOException {
        String url = COVER_URL + size + "&title="
                + URLEncoder.encode(title, StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection)
                new URL(url).openConnection();

        connection.setRequestMethod("GET");
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(5000);
        connection.setUseCaches(false);

        try {
            int code = connection.getResponseCode();
            lastStale = code == 409;

            if (code != 200) {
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

    // Runs on the render thread.
    private static void install(String key, int size, NativeImage image) {
        // The track or requested size may have changed during the download.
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
