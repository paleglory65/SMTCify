package dev.smtcify.mod;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Objects;

public final class SmtcifyHud {
    // Current card position, recalculated every frame from SmtcifySettings.
    private static int X = 8;
    private static int Y = 8;

    // Tarjeta activa (hay sesi\u00f3n multimedia).
    private static final int CARD_MAX_WIDTH = 180;
    private static final int CARD_MIN_WIDTH = 120;
    private static final int WINDOW_PERCENT = 45;
    private static final int CARD_HEIGHT = 84;

    // Estados compactos (sin sesi\u00f3n, puente desconectado).
    private static final int COMPACT_HEIGHT = 36;
    private static final int ACCENT_WIDTH = 3;
    private static final int COMPACT_TEXT_LEFT = 11;
    private static final int COMPACT_LINE_1_Y = 7;
    private static final int COMPACT_LINE_2_Y = 20;

    // Distribuci\u00f3n de la tarjeta activa (relativa a su esquina superior izquierda).
    private static final int PAD = 7;
    private static final int COVER = 30;
    private static final int TEXT_GAP = 7;
    private static final int TITLE_Y = 10;
    private static final int ARTIST_Y = 22;
    private static final int PROGRESS_Y = 46;
    private static final int BUTTONS_CENTER_Y = 66;
    private static final int BAR_GAP = 4;

    // Botones: desplazamiento horizontal desde el centro y \u00e1rea clicable.
    private static final int PREV_OFFSET = -38;
    private static final int NEXT_OFFSET = 38;
    private static final int HIT_HALF_WIDTH = 12;
    private static final int HIT_HALF_HEIGHT = 11;

    private static final int[] PREV_HEIGHTS = {2, 6, 8, 12};
    private static final int[] NEXT_HEIGHTS = {12, 8, 6, 2};
    private static final int[] PLAY_HEIGHTS = {14, 12, 8, 6, 2};

    private static final String[] ACTIONS = {"previous", "toggle", "next"};

    // Colores ARGB.
    private static final int WHITE = 0xFFFFFFFF;
    private static final int MUTED = 0xFFB8B8B8;
    private static final int ACCENT = 0xFF55AAFF;
    private static final int COVER_BG = 0xFF3A3A3D;
    private static final int NOTE = 0xFF8E8E93;
    private static final int BAR_BG = 0xFF48484A;
    private static final int HOVER_BG = 0x33FFFFFF;
    private static final int CARD_RGB = 0x1B1B1D;

    private static final String ELLIPSIS = "\u2026";

    private static final String DISCONNECTED_TITLE = "Puente desconectado";
    private static final String DISCONNECTED_HINT = "Inicia SMTCify-Bridge";
    private static final String NO_SESSION_TITLE = "Sin sesi\u00f3n multimedia";
    private static final String NO_SESSION_HINT = "Abre un reproductor";

    // Barra de progreso: reglas de resincronizaci\u00f3n (segundos).
    private static final double RESYNC_TOLERANCE = 1.5;
    private static final double RESTART_BACK = 2.0;
    private static final double MAX_FRAME_DT = 0.5;

    // Bot\u00f3n izquierdo del mouse: en esta versi\u00f3n de Minecraft llega como 1.
    private static final int LEFT_BUTTON = 1;

    // Pantalla de chat o de pausa abierta (la tarjeta se dibuja desde la pantalla).
    private static Screen overlayScreen;

    // Moving the card: click to pick it up, click again to drop it and lock.
    private static boolean dragging;
    private static int dragOffsetX;
    private static int dragOffsetY;
    private static boolean cardInteractive;
    private static int cardWidth;
    private static int cardHeight;

    // Estado de los botones, actualizado al dibujar la tarjeta.
    private static boolean controlsActive;
    private static int buttonsCenterX;
    private static int buttonsTop;
    private static int buttonsBottom;

    // \u00daltima posici\u00f3n del mouse y tama\u00f1o de la interfaz (de AfterExtract).
    private static int lastMouseX;
    private static int lastMouseY;
    private static int lastGuiWidth;
    private static int lastGuiHeight;

    // Interpolaci\u00f3n de la barra (solo hilo de render).
    private static SmtcifyMediaClient.MediaInfo lastInfo;
    private static boolean playing;
    private static double shownPos;
    private static long lastFrameNanos;

    // Textos de tiempo cacheados.
    private static int cachedElapsed = -1;
    private static int cachedRemain = -1;
    private static String elapsedText = "";
    private static String remainText = "";
    private static int remainTextWidth;

    // Anchos fijos de las zonas de tiempo.
    private static int slotMinLeft = -1;
    private static int slotMinRight;
    private static int slotHourLeft;
    private static int slotHourRight;

    private static TwoLines cardLines;
    private static TwoLines compactLines;

    private SmtcifyHud() {
    }

    public static void register() {
        SmtcifyMediaClient.start();

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("smtcify", "media_hud"),
                SmtcifyHud::renderHud
        );

        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof ChatScreen)
                    && !(screen instanceof PauseScreen)) {
                return;
            }

            overlayScreen = screen;

            ScreenEvents.afterExtract(screen).register(
                    (s, graphics, mouseX, mouseY, tickDelta) ->
                            renderOverlay(graphics, mouseX, mouseY)
            );

            ScreenMouseEvents.allowMouseClick(screen).register(
                    (s, event) -> allowClick(event)
            );

            ScreenEvents.remove(screen).register(s -> {
                if (overlayScreen == s) {
                    overlayScreen = null;
                    controlsActive = false;
                    cardInteractive = false;
                    dragging = false;
                }
            });
        });
    }

    // HUD normal: solo visual. Con chat o pausa abiertos lo dibuja la pantalla.
    private static void renderHud(
            GuiGraphicsExtractor graphics,
            DeltaTracker deltaTracker
    ) {
        if (overlayScreen != null) {
            controlsActive = false;
            return;
        }

        draw(graphics, 0, 0, false);
    }

    private static void renderOverlay(
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY
    ) {
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        lastGuiWidth = graphics.guiWidth();
        lastGuiHeight = graphics.guiHeight();

        draw(graphics, mouseX, mouseY, true);
    }

    // Devuelve false para consumir el clic y true para dejarlo pasar.
    private static boolean allowClick(MouseButtonEvent event) {
        if (cardInteractive && event.button() == LEFT_BUTTON) {
            if (dragging) {
                SmtcifySettings.hudX = X;
                SmtcifySettings.hudY = Y;
                SmtcifySettings.hudLocked = true;
                SmtcifySettings.save();
                dragging = false;
                return false;
            }

            if (!SmtcifySettings.hudLocked
                    && insideCard(lastMouseX, lastMouseY)) {
                dragging = true;
                dragOffsetX = lastMouseX - X;
                dragOffsetY = lastMouseY - Y;
                return false;
            }
        }

        if (!controlsActive) {
            return true;
        }

        int hit = hitTest(lastMouseX, lastMouseY);

        if (event.button() != LEFT_BUTTON) {
            return true;
        }

        // Se usa la posici\u00f3n del mouse en unidades de GUI de AfterExtract,
        // para no depender de las unidades de event.x() y event.y().
        if (hit < 0) {
            return true;
        }

        SmtcifyCommands.sendFromHud(ACTIONS[hit]);

        return false;
    }

    private static int hitTest(int mouseX, int mouseY) {
        if (!controlsActive
                || mouseY < buttonsTop
                || mouseY >= buttonsBottom) {
            return -1;
        }

        int dx = mouseX - buttonsCenterX;

        if (Math.abs(dx - PREV_OFFSET) < HIT_HALF_WIDTH) {
            return 0;
        }

        if (Math.abs(dx) < HIT_HALF_WIDTH) {
            return 1;
        }

        if (Math.abs(dx - NEXT_OFFSET) < HIT_HALF_WIDTH) {
            return 2;
        }

        return -1;
    }

    private static void draw(
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY,
            boolean interactive
    ) {
        controlsActive = false;
        cardInteractive = false;

        if (!SmtcifySettings.hudEnabled) {
            return;
        }

        Font font = Minecraft.getInstance().font;

        if (font == null) {
            return;
        }

        SmtcifyMediaClient.MediaInfo media = SmtcifyMediaClient.getCurrent();
        syncPosition(media, System.nanoTime());

        int width = Math.max(
                CARD_MIN_WIDTH,
                Math.min(
                        CARD_MAX_WIDTH,
                        graphics.guiWidth() * WINDOW_PERCENT / 100
                )
        );

        boolean cardMode = media.connected && media.available;
        int height = cardMode ? CARD_HEIGHT : COMPACT_HEIGHT;

        updatePosition(graphics, width, height, interactive, mouseX, mouseY);

        int opacity = Math.max(
                0,
                Math.min(100, SmtcifySettings.backgroundOpacity)
        );

        int alpha = Math.round(opacity * 255.0f / 100.0f);
        int background = (alpha << 24) | CARD_RGB;

        if (media.connected && media.available) {
            drawCard(graphics, font, media, width, background,
                    interactive, mouseX, mouseY);
        } else if (!media.connected) {
            drawCompact(graphics, font, DISCONNECTED_TITLE,
                    DISCONNECTED_HINT, width, background);
        } else {
            drawCompact(graphics, font, NO_SESSION_TITLE,
                    NO_SESSION_HINT, width, background);
        }

        if (interactive && !SmtcifySettings.hudLocked) {
            drawMoveFrame(graphics, width, height);
        }
    }

    private static void updatePosition(
            GuiGraphicsExtractor graphics,
            int width,
            int height,
            boolean interactive,
            int mouseX,
            int mouseY
    ) {
        int px = SmtcifySettings.hudX;
        int py = SmtcifySettings.hudY;

        if (dragging && interactive) {
            px = mouseX - dragOffsetX;
            py = mouseY - dragOffsetY;
        }

        X = clamp(px, 0, Math.max(0, graphics.guiWidth() - width));
        Y = clamp(py, 0, Math.max(0, graphics.guiHeight() - height));

        cardWidth = width;
        cardHeight = height;
        cardInteractive = interactive;
    }

    private static boolean insideCard(int mouseX, int mouseY) {
        return mouseX >= X && mouseX < X + cardWidth
                && mouseY >= Y && mouseY < Y + cardHeight;
    }

    private static void drawMoveFrame(
            GuiGraphicsExtractor graphics, int width, int height) {
        int color = dragging ? WHITE : ACCENT;

        graphics.fill(X - 1, Y - 1, X + width + 1, Y, color);
        graphics.fill(X - 1, Y + height, X + width + 1, Y + height + 1, color);
        graphics.fill(X - 1, Y, X, Y + height, color);
        graphics.fill(X + width, Y, X + width + 1, Y + height, color);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void drawCompact(
            GuiGraphicsExtractor graphics,
            Font font,
            String first,
            String second,
            int width,
            int background
    ) {
        int textWidth = width - COMPACT_TEXT_LEFT - PAD;

        if (compactLines == null
                || !compactLines.matches(first, second, textWidth)) {
            compactLines = TwoLines.build(font, first, second, textWidth);
        }

        graphics.fill(X, Y, X + width, Y + COMPACT_HEIGHT, background);
        graphics.fill(X, Y, X + ACCENT_WIDTH, Y + COMPACT_HEIGHT, ACCENT);

        graphics.text(font, compactLines.first(),
                X + COMPACT_TEXT_LEFT, Y + COMPACT_LINE_1_Y, WHITE);
        graphics.text(font, compactLines.second(),
                X + COMPACT_TEXT_LEFT, Y + COMPACT_LINE_2_Y, MUTED);
    }

    private static void drawCard(
            GuiGraphicsExtractor graphics,
            Font font,
            SmtcifyMediaClient.MediaInfo media,
            int width,
            int background,
            boolean interactive,
            int mouseX,
            int mouseY
    ) {
        graphics.fill(X, Y, X + width, Y + CARD_HEIGHT, background);

        // Car\u00e1tula real si ya lleg\u00f3; si no, un marcador.
        int coverX = X + PAD;
        int coverY = Y + PAD;
        Identifier cover = SmtcifyCover.get(
                media.title, media.artist, media.album, COVER);

        if (cover != null) {
            int texSize = SmtcifyCover.textureSize();

            graphics.blit(
                    RenderPipelines.GUI_TEXTURED, cover,
                    coverX, coverY, 0.0F, 0.0F, COVER, COVER,
                    texSize, texSize, texSize, texSize);
        } else {
            graphics.fill(
                    coverX, coverY, coverX + COVER, coverY + COVER, COVER_BG);
            drawNote(graphics, coverX + COVER / 2, coverY + COVER / 2);
        }

        // T\u00edtulo y artista.
        int textX = coverX + COVER + TEXT_GAP;
        int textWidth = X + width - PAD - textX;

        if (cardLines == null
                || !cardLines.matches(media.title, media.artist, textWidth)) {
            cardLines = TwoLines.build(font, media.title, media.artist, textWidth);
        }

        graphics.text(font, cardLines.first(), textX, Y + TITLE_Y, WHITE);
        graphics.text(font, cardLines.second(), textX, Y + ARTIST_Y, MUTED);

        // Barra de progreso y tiempos (solo con duraci\u00f3n v\u00e1lida).
        double duration = media.durationSeconds;

        if (duration > 0) {
            drawProgress(graphics, font, width, duration);
        }

        // Botones.
        int centerX = X + width / 2;
        int centerY = Y + BUTTONS_CENTER_Y;

        buttonsCenterX = centerX;
        buttonsTop = centerY - HIT_HALF_HEIGHT;
        buttonsBottom = centerY + HIT_HALF_HEIGHT;
        controlsActive = interactive && SmtcifySettings.hudLocked;

        int hover = interactive ? hitTest(mouseX, mouseY) : -1;
        int iconColor = controlsActive ? WHITE : MUTED;

        if (hover >= 0) {
            int offset = hover == 0 ? PREV_OFFSET : hover == 2 ? NEXT_OFFSET : 0;

            graphics.fill(
                    centerX + offset - HIT_HALF_WIDTH,
                    buttonsTop,
                    centerX + offset + HIT_HALF_WIDTH,
                    buttonsBottom,
                    HOVER_BG
            );
        }

        drawPrevious(graphics, centerX + PREV_OFFSET, centerY, iconColor);

        if (playing) {
            drawPause(graphics, centerX, centerY, iconColor);
        } else {
            drawPlay(graphics, centerX, centerY, iconColor);
        }

        drawNext(graphics, centerX + NEXT_OFFSET, centerY, iconColor);
    }

    private static void drawProgress(
            GuiGraphicsExtractor graphics,
            Font font,
            int width,
            double duration
    ) {
        if (slotMinLeft < 0) {
            slotMinLeft = font.width("88:88");
            slotMinRight = font.width("-88:88");
            slotHourLeft = font.width("8:88:88");
            slotHourRight = font.width("-8:88:88");
        }

        boolean hours = duration >= 3600;
        int slotLeft = hours ? slotHourLeft : slotMinLeft;
        int slotRight = hours ? slotHourRight : slotMinRight;

        int elapsed = (int) shownPos;
        int remain = (int) Math.ceil(duration - shownPos);

        if (elapsed != cachedElapsed || remain != cachedRemain) {
            cachedElapsed = elapsed;
            cachedRemain = remain;
            elapsedText = formatTime(elapsed);
            remainText = "-" + formatTime(remain);
            remainTextWidth = font.width(remainText);
        }

        int rowY = Y + PROGRESS_Y;

        graphics.text(font, elapsedText, X + PAD, rowY, MUTED);
        graphics.text(font, remainText,
                X + width - PAD - remainTextWidth, rowY, MUTED);

        int barLeft = X + PAD + slotLeft + BAR_GAP;
        int barRight = X + width - PAD - slotRight - BAR_GAP;

        if (barRight <= barLeft) {
            return;
        }

        int barY = rowY + 3;

        graphics.fill(barLeft, barY, barRight, barY + 3, BAR_BG);

        int filled = (int) ((barRight - barLeft) * (shownPos / duration));

        if (filled > 0) {
            graphics.fill(barLeft, barY, barLeft + filled, barY + 3, WHITE);
        }
    }

    // Nota musical hecha con tres rect\u00e1ngulos, centrada en (cx, cy).
    private static void drawNote(GuiGraphicsExtractor graphics, int cx, int cy) {
        graphics.fill(cx + 1, cy - 8, cx + 3, cy + 4, NOTE);
        graphics.fill(cx - 4, cy + 1, cx + 1, cy + 5, NOTE);
        graphics.fill(cx + 3, cy - 8, cx + 7, cy - 5, NOTE);
    }

    private static void drawPrevious(
            GuiGraphicsExtractor graphics, int cx, int cy, int color) {
        int x0 = cx - 5;

        graphics.fill(x0, cy - 6, x0 + 2, cy + 6, color);

        for (int i = 0; i < PREV_HEIGHTS.length; i++) {
            int half = PREV_HEIGHTS[i] / 2;
            graphics.fill(x0 + 2 + i * 2, cy - half,
                    x0 + 4 + i * 2, cy + half, color);
        }
    }

    private static void drawNext(
            GuiGraphicsExtractor graphics, int cx, int cy, int color) {
        int x0 = cx - 5;

        for (int i = 0; i < NEXT_HEIGHTS.length; i++) {
            int half = NEXT_HEIGHTS[i] / 2;
            graphics.fill(x0 + i * 2, cy - half,
                    x0 + 2 + i * 2, cy + half, color);
        }

        graphics.fill(x0 + 8, cy - 6, x0 + 10, cy + 6, color);
    }

    private static void drawPlay(
            GuiGraphicsExtractor graphics, int cx, int cy, int color) {
        int x0 = cx - 5;

        for (int i = 0; i < PLAY_HEIGHTS.length; i++) {
            int half = PLAY_HEIGHTS[i] / 2;
            graphics.fill(x0 + i * 2, cy - half,
                    x0 + 2 + i * 2, cy + half, color);
        }
    }

    private static void drawPause(
            GuiGraphicsExtractor graphics, int cx, int cy, int color) {
        graphics.fill(cx - 5, cy - 7, cx - 1, cy + 7, color);
        graphics.fill(cx + 1, cy - 7, cx + 5, cy + 7, color);
    }

    // Avanza la posici\u00f3n local entre consultas y la resincroniza con la del puente.
    private static void syncPosition(
            SmtcifyMediaClient.MediaInfo media, long now) {
        double dt = (now - lastFrameNanos) / 1_000_000_000.0;
        lastFrameNanos = now;

        if (media != lastInfo) {
            boolean sameTrack = lastInfo != null
                    && lastInfo.available
                    && media.available
                    && Objects.equals(lastInfo.title, media.title)
                    && Objects.equals(lastInfo.artist, media.artist);

            double reported = media.positionSeconds;

            if (!sameTrack) {
                shownPos = reported;
            } else {
                double diff = reported - shownPos;

                if (diff < -RESTART_BACK || diff > RESYNC_TOLERANCE) {
                    shownPos = reported;
                }
            }

            playing = media.available
                    && "Playing".equalsIgnoreCase(media.status);
            lastInfo = media;
        } else if (playing && dt > 0 && dt < MAX_FRAME_DT) {
            shownPos += dt;
        }

        double duration = media.durationSeconds;

        if (duration > 0 && shownPos > duration) {
            shownPos = duration;
        }

        if (shownPos < 0) {
            shownPos = 0;
        }
    }

    private static String formatTime(int totalSeconds) {
        int seconds = Math.max(0, totalSeconds);
        int hours = seconds / 3600;
        int minutes = (seconds % 3600) / 60;
        int rest = seconds % 60;

        String mm = (minutes < 10 && hours > 0 ? "0" : "") + minutes;
        String ss = (rest < 10 ? "0" : "") + rest;

        return hours > 0 ? hours + ":" + mm + ":" + ss : mm + ":" + ss;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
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

    // Dos l\u00edneas ya recortadas. Se recalculan solo si cambian los textos o el ancho.
    private record TwoLines(
            String rawFirst,
            String rawSecond,
            int width,
            String first,
            String second
    ) {
        boolean matches(String first, String second, int width) {
            return this.width == width
                    && rawFirst.equals(nonNull(first))
                    && rawSecond.equals(nonNull(second));
        }

        static TwoLines build(Font font, String first, String second, int width) {
            String f = nonNull(first);
            String s = nonNull(second);

            return new TwoLines(
                    f,
                    s,
                    width,
                    truncate(font, f, width),
                    truncate(font, s, width)
            );
        }
    }
}
