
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

    private static int send(String action) {
        tell("Enviando comando multimedia: " + action + "...");
        EXECUTOR.execute(() -> sendRequest(action));
        return Command.SINGLE_SUCCESS;
    }

    private static void sendRequest(String action) {
        HttpURLConnection connection = null;

        try {
            if (!Files.isRegularFile(TOKEN_PATH)) {
                tell("No se encontró el token del bridge: " + TOKEN_PATH);
                return;
            }

            String token = Files.readString(
                    TOKEN_PATH,
                    StandardCharsets.UTF_8
            ).replace("\uFEFF", "").trim();

            System.out.println("[SMTCify Debug] Ruta del token: "
                    + TOKEN_PATH.toAbsolutePath());
            System.out.println("[SMTCify Debug] Longitud del token: "
                    + token.length());
            System.out.println("[SMTCify Debug] Token vacío: "
                    + token.isEmpty());

            if (token.isEmpty()) {
                tell("El token del bridge está vacío.");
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

            System.out.println("[SMTCify Debug] URL: "
                    + connection.getURL());
            System.out.println("[SMTCify Debug] HTTP: " + code);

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

                tell(message);
            } else {
                System.out.println("[SMTCify Debug] Respuesta del bridge: "
                        + body);

                tell("El bridge rechazó '" + action
                        + "' (HTTP " + code + ").");
            }
        } catch (Exception exception) {
            System.out.println("[SMTCify Debug] Error al enviar '"
                    + action + "': " + exception);

            tell("Error al enviar '" + action + "': "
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
