package dev.smtcify.mod;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.Locale;

public final class SmtcifyHud {
    private static final int X = 8;
    private static final int Y = 8;
    private static final int HEIGHT = 36;

    private static final int ACCENT_WIDTH = 3;
    private static final int TEXT_LEFT = 11;
    private static final int PADDING_RIGHT = 7;
    private static final int LINE_1_Y = 7;
    private static final int LINE_2_Y = 20;

    // El cuadro tiene un ancho fijo: no cambia con cada canción.
    // Solo se limita según el ancho de la interfaz de la ventana.
    private static final int MAX_WIDTH = 240;
    private static final int WINDOW_PERCENT = 45;
    private static final int MIN_CONTENT_WIDTH = 24;
    private static final int STATUS_GAP = 8;

    private static final int ACCENT = 0xFF55AAFF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int MUTED = 0xFFB8B8B8;

    private static final String ELLIPSIS = "\u2026";

    private static final String DISCONNECTED_TITLE = "Puente desconectado";
    private static final String DISCONNECTED_HINT = "Inicia SMTCify-Bridge";
    private static final String NO_SESSION_TITLE = "Sin sesi\u00f3n multimedia";
    private static final String NO_SESSION_HINT = "Abre un reproductor";

    // Solo se usan desde el hilo de render.
    private static Layout layout;
    private static String lastRawStatus;
    private static String lastStatusText = "";

    private SmtcifyHud() {
    }

    public static void register() {
        SmtcifyMediaClient.start();

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("smtcify", "media_hud"),
                SmtcifyHud::render
        );
    }

    private static void render(
            GuiGraphicsExtractor graphics,
            DeltaTracker deltaTracker
    ) {
        if (!SmtcifySettings.hudEnabled) {
            return;
        }

        Font font = Minecraft.getInstance().font;

        if (font == null) {
            return;
        }

        SmtcifyMediaClient.MediaInfo media = SmtcifyMediaClient.getCurrent();

        String first;
        String second;
        String status;
        boolean hasTrack;

        if (!media.connected) {
            first = DISCONNECTED_TITLE;
            second = DISCONNECTED_HINT;
            status = "";
            hasTrack = false;
        } else if (!media.available) {
            first = NO_SESSION_TITLE;
            second = NO_SESSION_HINT;
            status = "";
            hasTrack = false;
        } else {
            first = nonNull(media.title);
            second = nonNull(media.artist);
            status = statusText(media.status);
            hasTrack = true;
        }

        int width = Math.min(
                MAX_WIDTH,
                graphics.guiWidth() * WINDOW_PERCENT / 100
        );

        width = Math.max(
                width,
                TEXT_LEFT + PADDING_RIGHT + MIN_CONTENT_WIDTH
        );

        int contentWidth = width - TEXT_LEFT - PADDING_RIGHT;

        if (layout == null
                || !layout.matches(first, second, status, contentWidth)) {
            layout = Layout.build(font, first, second, status, contentWidth);
        }

        Layout current = layout;

        int opacity = Math.max(
                0,
                Math.min(100, SmtcifySettings.backgroundOpacity)
        );

        int alpha = Math.round(opacity * 255.0f / 100.0f);
        int background = alpha << 24;

        graphics.fill(X, Y, X + width, Y + HEIGHT, background);
        graphics.fill(X, Y, X + ACCENT_WIDTH, Y + HEIGHT, ACCENT);

        graphics.text(
                font,
                current.first(),
                X + TEXT_LEFT,
                Y + LINE_1_Y,
                WHITE
        );

        graphics.text(
                font,
                current.second(),
                X + TEXT_LEFT,
                Y + LINE_2_Y,
                MUTED
        );

        if (hasTrack && !current.status().isEmpty()) {
            graphics.text(
                    font,
                    current.status(),
                    X + width - PADDING_RIGHT - current.statusWidth(),
                    Y + LINE_1_Y,
                    MUTED
            );
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    // Traduce una sola vez por cambio de estado, no en cada fotograma.
    private static String statusText(String raw) {
        String value = nonNull(raw);

        if (!value.equals(lastRawStatus)) {
            lastRawStatus = value;
            lastStatusText = translateStatus(value);
        }

        return lastStatusText;
    }

    private static String translateStatus(String status) {
        if (status.isBlank()) {
            return "";
        }

        return switch (status.trim().toLowerCase(Locale.ROOT)) {
            case "playing" -> "Reproduciendo";
            case "paused" -> "En pausa";
            case "stopped" -> "Detenido";
            case "opened" -> "Abierto";
            case "changing" -> "Cambiando";
            case "closed" -> "Cerrado";
            default -> status;
        };
    }

    private static String truncate(Font font, String text, int maxWidth) {
        if (text.isEmpty() || maxWidth <= 0) {
            return "";
        }

        if (font.width(text) <= maxWidth) {
            return text;
        }

        int ellipsisWidth = font.width(ELLIPSIS);

        if (ellipsisWidth >= maxWidth) {
            return "";
        }

        return font.plainSubstrByWidth(text, maxWidth - ellipsisWidth, false)
                .stripTrailing() + ELLIPSIS;
    }

    // Textos ya recortados. Se recalculan solo si cambian los textos o el ancho.
    private record Layout(
            String rawFirst,
            String rawSecond,
            String rawStatus,
            int contentWidth,
            String first,
            String second,
            String status,
            int statusWidth
    ) {
        boolean matches(
                String first,
                String second,
                String status,
                int contentWidth
        ) {
            return this.contentWidth == contentWidth
                    && rawFirst.equals(first)
                    && rawSecond.equals(second)
                    && rawStatus.equals(status);
        }

        static Layout build(
                Font font,
                String first,
                String second,
                String status,
                int contentWidth
        ) {
            String shownStatus = truncate(font, status, contentWidth / 3);
            int statusWidth = shownStatus.isEmpty() ? 0 : font.width(shownStatus);

            int firstMax = shownStatus.isEmpty()
                    ? contentWidth
                    : Math.max(0, contentWidth - statusWidth - STATUS_GAP);

            return new Layout(
                    first,
                    second,
                    status,
                    contentWidth,
                    truncate(font, first, firstMax),
                    truncate(font, second, contentWidth),
                    shownStatus,
                    statusWidth
            );
        }
    }
}
