package dev.smtcify.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.Command;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class SmtcifyCommands {
    private static final String COMMAND_URL =
            "http://127.0.0.1:17643/command/";

    private static final Path TOKEN_PATH = Path.of(
            System.getenv("LOCALAPPDATA"),
            "SMTCify",
            "bridge-token.txt"
    );

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "SMTCify-Commands");
                thread.setDaemon(true);
                return thread;
            });

    // Un solo comando de la tarjeta a la vez. Se libera siempre en finally.
    private static final AtomicBoolean HUD_COMMAND_BUSY =
            new AtomicBoolean(false);

    // Los errores de la tarjeta avisan en el chat como máximo cada 10 s.
    private static final AtomicLong LAST_HUD_ERROR_NOTICE =
            new AtomicLong(0L);

    private static final long HUD_ERROR_NOTICE_INTERVAL_MS = 10_000L;

    private SmtcifyCommands() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) ->
                        dispatcher.register(
                                ClientCommands.literal("smtcify")
                                        .then(ClientCommands.literal("play")
                                                .executes(context -> send("play")))
                                        .then(ClientCommands.literal("pause")
                                                .executes(context -> send("pause")))
                                        .then(ClientCommands.literal("toggle")
                                                .executes(context -> send("toggle")))
                                        .then(ClientCommands.literal("next")
                                                .executes(context -> send("next")))
                                        .then(ClientCommands.literal("previous")
                                                .executes(context -> send("previous")))
                                        .then(ClientCommands.literal("status")
                                                .executes(context -> showStatus()))
                        )
        );
    }

    // Comandos de chat: se comportan igual que antes.
    private static int send(String action) {
        if (SmtcifySettings.chatNotifications) {
            tell("Enviando comando multimedia: " + action + "...");
        }

        EXECUTOR.execute(() -> sendRequest(action, true));
        return Command.SINGLE_SUCCESS;
    }

    // Botones de la tarjeta: sin mensajes en el chat salvo errores, y como
    // máximo uno cada 10 s. Devuelve false si ya hay un comando de la
    // tarjeta en curso o si no se pudo encolar.
    public static boolean sendFromHud(String action) {
        if (!HUD_COMMAND_BUSY.compareAndSet(false, true)) {
            return false;
        }

        try {
            EXECUTOR.execute(() -> {
                try {
                    sendRequest(action, false);
                } finally {
                    HUD_COMMAND_BUSY.set(false);
                }
            });
            return true;
        } catch (RuntimeException exception) {
            HUD_COMMAND_BUSY.set(false);
            return false;
        }
    }

    // Errores: en el chat si viene de un comando; limitados en el tiempo si
    // viene de la tarjeta (y siempre a la consola).
    private static void reportError(boolean fromChat, String message) {
        if (fromChat) {
            tell(message);
            return;
        }

        System.out.println("[SMTCify] " + message);

        long now = System.currentTimeMillis();

        while (true) {
            long previous = LAST_HUD_ERROR_NOTICE.get();

            if (now - previous < HUD_ERROR_NOTICE_INTERVAL_MS) {
                return;
            }

            if (LAST_HUD_ERROR_NOTICE.compareAndSet(previous, now)) {
                if (SmtcifySettings.chatNotifications) {
                    tell(message);
                }

                return;
            }
        }
    }

    private static void sendRequest(String action, boolean fromChat) {
        HttpURLConnection connection = null;

        try {
            if (!Files.isRegularFile(TOKEN_PATH)) {
                reportError(fromChat,
                        "No se encontró el token del bridge: " + TOKEN_PATH);
                return;
            }

            String token = Files.readString(
                    TOKEN_PATH,
                    StandardCharsets.UTF_8
            ).replace("\uFEFF", "").trim();

            if (token.isEmpty()) {
                reportError(fromChat, "El token del bridge está vacío.");
                return;
            }

            connection = (HttpURLConnection) URI.create(
                    COMMAND_URL + action
            ).toURL().openConnection();

            connection.setRequestMethod("POST");
            connection.setRequestProperty("X-SMTCify-Token", token);
            connection.setConnectTimeout(1500);
            connection.setReadTimeout(3000);
            connection.setDoOutput(true);
            connection.setUseCaches(false);

            try (OutputStream output = connection.getOutputStream()) {
                output.write(new byte[0]);
            }

            int code = connection.getResponseCode();

            InputStream stream = code >= 200 && code < 400
                    ? connection.getInputStream()
                    : connection.getErrorStream();

            String body = "";

            if (stream != null) {
                try (InputStream input = stream) {
                    body = new String(
                            input.readAllBytes(),
                            StandardCharsets.UTF_8
                    );
                }
            }

            if (code >= 200 && code < 300) {
                if (!fromChat) {
                    // La tarjeta no escribe nada en el chat cuando todo sale bien.
                    return;
                }

                String message = "Comando enviado: " + action + ".";

                try {
                    JsonObject json = JsonParser.parseString(body)
                            .getAsJsonObject();

                    if (json.has("message")
                            && !json.get("message").isJsonNull()) {
                        message = json.get("message").getAsString();
                    }
                } catch (Exception ignored) {
                    // La respuesta HTTP basta si no viene en JSON.
                }

                if (SmtcifySettings.chatNotifications) {
                    tell(message);
                }
            } else {
                System.out.println("[SMTCify] Respuesta del bridge: "
                        + body);

                reportError(fromChat, "El bridge rechazó '" + action
                        + "' (HTTP " + code + ").");
            }
        } catch (Exception exception) {
            System.out.println("[SMTCify] Error al enviar '"
                    + action + "': " + exception);

            reportError(fromChat, "Error al enviar '" + action + "': "
                    + exception.getClass().getSimpleName() + ".");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static int showStatus() {
        SmtcifyMediaClient.MediaInfo media =
                SmtcifyMediaClient.getCurrent();

        if (!media.available) {
            tell("SMTCify: sin reproducción activa. " + media.message);
            return Command.SINGLE_SUCCESS;
        }

        tell("SMTCify: " + media.status + " | "
                + media.title + " — " + media.artist
                + " | Reproductor: " + media.player);

        return Command.SINGLE_SUCCESS;
    }

    private static void tell(String message) {
        Minecraft.getInstance().execute(() -> {
            Minecraft client = Minecraft.getInstance();

            if (client.player != null) {
                client.player.sendSystemMessage(
                        Component.literal("[SMTCify] " + message)
                );
            }
        });
    }
}
