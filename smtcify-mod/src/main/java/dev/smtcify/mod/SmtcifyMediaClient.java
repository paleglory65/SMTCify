package dev.smtcify.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class SmtcifyMediaClient {
    private static final String STATUS_URL =
            "http://127.0.0.1:17643/status";

    private static final int CONNECT_TIMEOUT_MS = 1500;
    private static final int READ_TIMEOUT_MS = 2000;

    // Fallos seguidos antes de marcar el bridge como desconectado.
    private static final int MAX_FAILURES = 4;

    // Consultas seguidas en "Stopped" que se ignoran (cambio de pista).
    private static final int STOPPED_GRACE_POLLS = 2;

    private static final ScheduledExecutorService EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "SMTCify-Media-Poll");
                thread.setDaemon(true);
                return thread;
            });

    private static volatile MediaInfo current = MediaInfo.disconnected();
    private static boolean started;

    // Solo se tocan desde el hilo del executor.
    private static int failures;
    private static int stoppedPolls;
    private static boolean bridgeUp;

    // Aviso de cambio de canción: última anunciada y candidata por confirmar.
    private static String announcedKey;
    private static String candidateKey;

    private SmtcifyMediaClient() {
    }

    public static synchronized void start() {
        if (started) {
            return;
        }

        started = true;
        EXECUTOR.scheduleWithFixedDelay(
                SmtcifyMediaClient::update,
                0,
                1,
                TimeUnit.SECONDS
        );
    }

    public static MediaInfo getCurrent() {
        return current;
    }

    private static void update() {
        HttpURLConnection connection = null;

        try {
            connection = (HttpURLConnection) URI.create(STATUS_URL)
                    .toURL()
                    .openConnection();

            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setUseCaches(false);

            int code = connection.getResponseCode();

            if (code != 200) {
                markFailure("HTTP " + code);
                return;
            }

            String response;

            try (InputStream input = connection.getInputStream()) {
                response = new String(
                        input.readAllBytes(),
                        StandardCharsets.UTF_8
                );
            }

            JsonObject json = JsonParser.parseString(response)
                    .getAsJsonObject();

            markUp();
            applyStatus(json);
        } catch (Exception exception) {
            markFailure(exception.getClass().getSimpleName());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void markUp() {
        failures = 0;

        if (!bridgeUp) {
            bridgeUp = true;
            System.out.println("[SMTCify] Bridge conectado.");
        }
    }

    private static void markFailure(String reason) {
        failures++;

        if (failures < MAX_FAILURES) {
            // Un fallo suelto no borra lo que ya se estaba mostrando.
            return;
        }

        current = MediaInfo.disconnected();
        announcedKey = null;
        candidateKey = null;

        if (bridgeUp) {
            bridgeUp = false;
            System.out.println("[SMTCify] Bridge desconectado: " + reason);
        }
    }

    private static void applyStatus(JsonObject json) {
        boolean available = json.has("available")
                && json.get("available").getAsBoolean();

        if (!available) {
            stoppedPolls = 0;
            announcedKey = null;
            candidateKey = null;

            current = MediaInfo.noSession(getString(
                    json, "message",
                    "No hay una sesión multimedia activa."
            ));
            return;
        }

        String source = getString(json, "source", "Multimedia");

        MediaInfo next = new MediaInfo(
                true,
                true,
                source,
                getString(json, "player", source),
                getString(json, "title", "Título desconocido"),
                getString(json, "artist", "Artista desconocido"),
                getString(json, "album", ""),
                getString(json, "status", "Desconocido"),
                "",
                getDouble(json, "positionSeconds", 0.0),
                getDouble(json, "durationSeconds", 0.0)
        );

        if (next.isStopped() && current.available && !current.isStopped()) {
            stoppedPolls++;

            if (stoppedPolls <= STOPPED_GRACE_POLLS) {
                return;
            }
        } else if (!next.isStopped()) {
            stoppedPolls = 0;
        }

        maybeNotify(next);
        current = next;
    }

    // Avisa en el chat cuando cambia la canción. La primera tras conectar no
    // avisa, y la nueva debe repetirse en 2 consultas seguidas (SMTC a veces
    // actualiza el título antes que el artista).
    private static void maybeNotify(MediaInfo next) {
        if (!next.available || !"Playing".equalsIgnoreCase(next.status)) {
            return;
        }

        String key = next.title + "\n" + next.artist;

        if (announcedKey == null) {
            announcedKey = key;
            return;
        }

        if (key.equals(announcedKey)) {
            candidateKey = null;
            return;
        }

        if (!key.equals(candidateKey)) {
            candidateKey = key;
            return;
        }

        announcedKey = key;
        candidateKey = null;

        if (SmtcifySettings.chatNotifications) {
            sendChat(next);
        }
    }

    private static void sendChat(MediaInfo media) {
        Component message = Component.literal("\u266A ")
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal(media.title)
                        .withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" \u2014 " + media.artist)
                        .withStyle(ChatFormatting.GRAY));

        Minecraft minecraft = Minecraft.getInstance();

        minecraft.execute(() -> {
            if (minecraft.player != null) {
                minecraft.player.sendSystemMessage(message);
            }
        });
    }

    private static String getString(
            JsonObject json,
            String key,
            String fallback
    ) {
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return fallback;
        }

        return json.get(key).getAsString();
    }

    private static double getDouble(
            JsonObject json,
            String key,
            double fallback
    ) {
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return fallback;
        }

        try {
            double value = json.get(key).getAsDouble();
            return Double.isFinite(value) ? value : fallback;
        } catch (RuntimeException exception) {
            return fallback;
        }
    }

    public static final class MediaInfo {
        // true si el puente respondió; false si está desconectado.
        public final boolean connected;

        // true si además hay una sesión multimedia con datos.
        public final boolean available;
        public final String source;
        public final String player;
        public final String title;
        public final String artist;
        public final String album;
        public final String status;
        public final String message;
        public final double positionSeconds;
        public final double durationSeconds;

        private MediaInfo(
                boolean connected,
                boolean available,
                String source,
                String player,
                String title,
                String artist,
                String album,
                String status,
                String message,
                double positionSeconds,
                double durationSeconds
        ) {
            this.connected = connected;
            this.available = available;
            this.source = source;
            this.player = player;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.status = status;
            this.message = message;
            this.positionSeconds = positionSeconds;
            this.durationSeconds = durationSeconds;
        }

        private boolean isStopped() {
            return "Stopped".equalsIgnoreCase(status);
        }

        private static MediaInfo disconnected() {
            return new MediaInfo(
                    false, false, "", "", "", "", "", "",
                    "Bridge desconectado", 0.0, 0.0
            );
        }

        private static MediaInfo noSession(String message) {
            return new MediaInfo(
                    true, false, "", "", "", "", "", "",
                    message, 0.0, 0.0
            );
        }
    }
}
