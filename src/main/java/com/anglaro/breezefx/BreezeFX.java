package com.anglaro.breezefx;

import java.util.function.Consumer;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.lang.reflect.Method;
import java.util.List;

public class BreezeFX {

    // Maps your 10 ui-assets/checkbox_radio/<color>_<l|d> folder names to their representative RGB values
    private static final Map<String, int[]> ACCENT_PALETTE = Map.of(
            "blue", new int[]{61, 174, 233},
            "cyan", new int[]{0, 188, 212},
            "gray", new int[]{127, 140, 141},
            "green", new int[]{39, 174, 96},
            "magenta", new int[]{233, 30, 99},
            "orange", new int[]{233, 100, 58},
            "purple", new int[]{155, 89, 182},
            "red", new int[]{218, 68, 83},
            "violet", new int[]{123, 113, 255},
            "yellow", new int[]{241, 196, 15}
    );
    private static final List<Consumer<String>> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile boolean watcherStarted = false;
    private static volatile String currentStylesheetUrl;

    /**
     * Applies the theme immediately via callback and re-triggers whenever KDE
     * changes.
     */
    private static void bind(Consumer<String> onThemeUpdated) {
        if (currentStylesheetUrl == null) {
            currentStylesheetUrl = getOrGenerateSharedCss();
        }
        onThemeUpdated.accept(currentStylesheetUrl);

        if (!LISTENERS.contains(onThemeUpdated)) {
            LISTENERS.add(onThemeUpdated);
        }
        startWatcherIfNeeded();
    }

     /**
     * Generates (or retrieves the cached) Breeze stylesheet matching the current
     * KDE Plasma color scheme and returns its file URI.
     *
     * <p>Unlike {@link #apply(Object)}, this method does not automatically reload
     * the stylesheet if the user changes desktop theme settings while the app is running.
     *
     * @return a {@code file:///...} URI string pointing to the generated CSS stylesheet
     * @throws RuntimeException if the stylesheet cannot be read or written
     */
    public static String returnURI() {
        if (currentStylesheetUrl == null) {
            currentStylesheetUrl = getOrGenerateSharedCss();
        }
        return currentStylesheetUrl;
    }

    private static synchronized String getOrGenerateSharedCss() {
        try {
            Path kdePath = getKdeGlobalsPath();
            Path sharedCss = getSharedCssPath();

            // Multi-app efficiency: reuse existing CSS file if another app already generated it
            if (Files.exists(sharedCss) && Files.exists(kdePath)) {
                long kdeTime = Files.getLastModifiedTime(kdePath).toMillis();
                long cssTime = Files.getLastModifiedTime(sharedCss).toMillis();
                if (cssTime >= kdeTime) {
                    return sharedCss.toUri().toString();
                }
            }

            String css = buildCssString();

            // Write atomically so a second app never reads a half-written file
            Path tempFile = Files.createTempFile(sharedCss.getParent(), "breezefx-", ".tmp");
            Files.writeString(tempFile, css, StandardCharsets.UTF_8);
            Files.move(tempFile, sharedCss, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);

            return sharedCss.toUri().toString();
        } catch (IOException e) {
            throw new RuntimeException("Failed to generate BreezeFX stylesheet", e);
        }
    }

    private static synchronized void startWatcherIfNeeded() {
        if (watcherStarted) {
            return;
        }
        watcherStarted = true;

        Thread watcherThread = new Thread(() -> {
            Path configDir = getKdeGlobalsPath().getParent();
            if (configDir == null || !Files.exists(configDir)) {
                return;
            }

            try (WatchService watchService = FileSystems.getDefault().newWatchService()) {
                configDir.register(watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE);

                while (!Thread.currentThread().isInterrupted()) {
                    WatchKey key = watchService.take(); // 0% CPU sleep until ~/.config changes
                    boolean kdeChanged = false;

                    for (WatchEvent<?> event : key.pollEvents()) {
                        Path changed = (Path) event.context();
                        if (changed != null && "kdeglobals".equals(changed.toString())) {
                            kdeChanged = true;
                        }
                    }
                    key.reset();

                    if (kdeChanged) {
                        Thread.sleep(150); // Wait for KDE atomic save to complete

                        String newUrl = getOrGenerateSharedCss();
                        currentStylesheetUrl = newUrl;

                        for (Consumer<String> listener : LISTENERS) {
                            listener.accept(newUrl);
                        }
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
            }
        }, "BreezeFX-ThemeWatcher");

        watcherThread.setDaemon(true);
        watcherThread.start();
    }

    private static Path getKdeGlobalsPath() {
        String configHome = System.getenv("XDG_CONFIG_HOME");
        return (configHome != null && !configHome.isBlank())
                ? Paths.get(configHome, "kdeglobals")
                : Paths.get(System.getProperty("user.home"), ".config", "kdeglobals");
    }

    private static Path getSharedCssPath() {
        String user = System.getProperty("user.name", "default").replaceAll("[^a-zA-Z0-9_-]", "_");
        var codeSource = BreezeFX.class.getProtectionDomain().getCodeSource();
        String sourceId = (codeSource != null && codeSource.getLocation() != null)
                ? codeSource.getLocation().toString()
                : "default";
        String jarHash = Integer.toHexString(sourceId.hashCode());

        return Paths.get(System.getProperty("java.io.tmpdir"), "breezefx-" + user + "-" + jarHash + ".css");
    }

    private static String buildCssString() {
        try {
            // 1. Load BreezeFX.css from the JAR resources
            String css;
            try (InputStream is = BreezeFX.class.getResourceAsStream("BreezeFX.css")) {
                if (is == null) {
                    throw new RuntimeException("BreezeFX.css not found in JAR resources!");
                }
                css = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }

            // 2. Read ~/.config/kdeglobals line by line into a "[Section]Key" -> "R,G,B" map
            Map<String, String> kdeConfig = parseKdeGlobals();

            // 3. Extract RGB values with BreezeLight defaults as fallback
            int[] windowBg = parseRgb(kdeConfig.getOrDefault("[Colors:Window]BackgroundNormal", "239,240,241"));
            int[] windowAlt = parseRgb(kdeConfig.getOrDefault("[Colors:Window]BackgroundAlternate", "227,229,231"));
            int[] windowFg = parseRgb(kdeConfig.getOrDefault("[Colors:Window]ForegroundNormal", "35,38,41"));
            int[] viewBg = parseRgb(kdeConfig.getOrDefault("[Colors:View]BackgroundNormal", "255,255,255"));
            int[] viewAlt = parseRgb(kdeConfig.getOrDefault("[Colors:View]BackgroundAlternate", "247,247,247"));
            int[] buttonBg = parseRgb(kdeConfig.getOrDefault("[Colors:Button]BackgroundNormal", "252,252,252"));
            int[] buttonFg = parseRgb(kdeConfig.getOrDefault("[Colors:Button]ForegroundNormal", "35,38,41"));
            int[] tooltipBg = parseRgb(kdeConfig.getOrDefault("[Colors:Tooltip]BackgroundNormal", "247,247,247"));
            int[] tooltipFg = parseRgb(kdeConfig.getOrDefault("[Colors:Tooltip]ForegroundNormal", "35,38,41"));
            int[] headerBg = parseRgb(kdeConfig.getOrDefault("[Colors:Header]BackgroundNormal", "222,224,226"));
            int[] selectedFg = parseRgb(kdeConfig.getOrDefault("[Colors:Selection]ForegroundNormal", "255,255,255"));
            int[] linkColor = parseRgb(kdeConfig.getOrDefault("[Colors:Window]ForegroundLink", "41,128,185"));
            int[] warnColor = parseRgb(kdeConfig.getOrDefault("[Colors:Window]ForegroundNeutral", "246,116,0"));
            int[] errorColor = parseRgb(kdeConfig.getOrDefault("[Colors:Window]ForegroundNegative", "218,68,83"));
            int[] okColor = parseRgb(kdeConfig.getOrDefault("[Colors:Window]ForegroundPositive", "39,174,96"));

            // Accent color: check [General]AccentColor first, fallback to [Colors:View]DecorationFocus
            String rawAccent = kdeConfig.getOrDefault("[General]AccentColor",
                    kdeConfig.getOrDefault("[Colors:View]DecorationFocus", "61,174,233"));
            int[] accent = parseRgb(rawAccent);

            // 4. Determine Dark vs Light mode from Window background luminance
            double luminance = 0.299 * windowBg[0] + 0.587 * windowBg[1] + 0.114 * windowBg[2];
            boolean isDark = luminance < 128.0;
            String modeSuffix = isDark ? "d" : "l";

            // Find closest folder name (e.g., "violet_l" or "violet_d")
            String colorName = findClosestColorName(accent);
            String colorCategory = colorName + "_" + modeSuffix;

            // 5. Replace Core Palette Variables in CSS
            css = replaceVar(css, "-fx-theme-fg-color", toRgb(windowFg));
            css = replaceVar(css, "-fx-theme-text-color", toRgb(windowFg));
            css = replaceVar(css, "-fx-theme-bg-color", toRgb(windowBg));
            css = replaceVar(css, "-fx-theme-base-color", toRgb(viewBg));
            css = replaceVar(css, "-fx-theme-bg-alternate", toRgb(windowAlt));
            css = replaceVar(css, "-fx-theme-view-bg-alternate", toRgb(viewAlt));

            css = replaceVar(css, "-fx-button-bg-normal", toRgb(buttonBg));
            css = replaceVar(css, "-fx-button-fg-normal", toRgb(buttonFg));
            css = replaceVar(css, "-fx-tooltip-bg", toRgb(tooltipBg));
            css = replaceVar(css, "-fx-tooltip-fg", toRgb(tooltipFg));

            css = replaceVar(css, "-fx-link-color", toRgb(linkColor));
            css = replaceVar(css, "-fx-warning-color", toRgb(warnColor));
            css = replaceVar(css, "-fx-error-color", toRgb(errorColor));
            css = replaceVar(css, "-fx-success-color", toRgb(okColor));

            // 6. Derive Neutral Borders, Surfaces & Disabled States (Light vs Dark aware)
            int[] borderNormal = blend(windowBg, windowFg, isDark ? 0.24 : 0.20);
            int[] borderSubtle = blend(windowBg, windowFg, isDark ? 0.16 : 0.14);
            int[] borderStrong = blend(windowBg, windowFg, isDark ? 0.30 : 0.25);
            int[] surfaceRecessed = blend(windowBg, windowFg, isDark ? 0.08 : 0.09);
            int[] surfaceElevated = isDark ? blend(windowBg, windowFg, 0.04) : blend(windowBg, viewBg, 0.35);
            int[] surfacePressed = blend(buttonBg, windowFg, isDark ? 0.14 : 0.08);
            int[] insensitiveBg = blend(windowBg, windowFg, isDark ? 0.06 : 0.08);
            int[] insensitiveBtnBg = blend(buttonBg, windowFg, isDark ? 0.08 : 0.09);
            int[] insensitiveFg = blend(windowBg, windowFg, 0.35);

            css = replaceVar(css, "-fx-borders-color", toRgb(borderNormal));
            css = replaceVar(css, "-fx-insensitive-borders-color", toRgba(borderNormal, 0.35));
            css = replaceVar(css, "-fx-tooltip-border", toRgb(borderNormal));

            css = replaceVar(css, "-fx-menubar-bg", toRgb(headerBg));
            css = replaceVar(css, "-fx-popup-bg", toRgb(surfaceElevated));
            css = replaceVar(css, "-fx-popup-border", toRgb(borderNormal));

            css = replaceVar(css, "-fx-toggle-selected-bg", toRgb(blend(buttonBg, windowFg, isDark ? 0.18 : 0.16)));
            css = replaceVar(css, "-fx-check-border-normal", toRgba(windowFg, 0.33));
            css = replaceVar(css, "-fx-check-pressed-bg", toRgb(surfacePressed));

            css = replaceVar(css, "-fx-scrollbar-thumb-border", toRgb(borderStrong));
            css = replaceVar(css, "-fx-scrollbar-thumb-bg", toRgb(blend(windowBg, windowFg, isDark ? 0.18 : 0.12)));
            css = replaceVar(css, "-fx-column-overlay-bg", toRgba(windowFg, 0.12));

            css = replaceVar(css, "-fx-tab-inactive-bg", toRgb(borderNormal));
            css = replaceVar(css, "-fx-tab-inactive-hover-bg", toRgb(blend(windowBg, windowFg, isDark ? 0.20 : 0.15)));

            css = replaceVar(css, "-fx-progress-track-bg", toRgb(surfaceRecessed));
            css = replaceVar(css, "-fx-slider-track-border", toRgb(borderNormal));
            css = replaceVar(css, "-fx-slider-thumb-border", toRgb(borderStrong));
            css = replaceVar(css, "-fx-slider-thumb-pressed-bg", toRgb(surfacePressed));
            css = replaceVar(css, "-fx-slider-disabled-track-bg", toRgb(insensitiveBg));
            css = replaceVar(css, "-fx-slider-disabled-track-border", toRgb(borderSubtle));
            css = replaceVar(css, "-fx-slider-disabled-thumb-border", toRgb(borderSubtle));
            css = replaceVar(css, "-fx-color-hyperlink-text", toRgb(windowFg));

            css = replaceVar(css, "-fx-insensitive-bg-color", toRgb(insensitiveBg));
            css = replaceVar(css, "-fx-insensitive-fg-color", toRgba(windowFg, 0.35));
            css = replaceVar(css, "-fx-insensitive-base-color", toRgba(windowFg, 0.35));
            css = replaceVar(css, "-fx-insensitive-base-fg-color", toRgb(insensitiveFg));
            css = replaceVar(css, "-fx-insensitive-check-border", toRgba(windowFg, 0.15));
            css = replaceVar(css, "-fx-button-bg-insensitive", toRgb(insensitiveBtnBg));
            css = replaceVar(css, "-fx-button-fg-insensitive", toRgba(windowFg, 0.35));

            // 7. Primary Accent & Focus/Hover Decorations
            String accentRgb = toRgb(accent);
            css = replaceVar(css, "-fx-theme-selected-bg-color", accentRgb);
            css = replaceVar(css, "-fx-theme-selected-fg-color", toRgb(selectedFg));
            css = replaceVar(css, "-fx-theme-hovering-selected-bg-color", accentRgb);
            css = replaceVar(css, "-fx-theme-view-hover-decoration-color", accentRgb);
            css = replaceVar(css, "-fx-theme-view-active-decoration-color", accentRgb);
            css = replaceVar(css, "-fx-button-decoration-hover", accentRgb);
            css = replaceVar(css, "-fx-button-decoration-focus", accentRgb);
            css = replaceVar(css, "-fx-accent-resize-line", accentRgb);

            // Derived Accent Tints (semi-transparent / blended to match Breeze highlights)
            // Derived Accent Tints (Opaque blends so border layers underneath don't bleed through)
            css = replaceVar(css, "-fx-accent-hover-border", toRgb(blend(windowBg, accent, 0.75)));
            css = replaceVar(css, "-fx-accent-pressed-fill", toRgb(blend(buttonBg, accent, 0.22)));
            css = replaceVar(css, "-fx-accent-menu-hover-fill", toRgb(blend(viewBg, accent, 0.22)));
            css = replaceVar(css, "-fx-accent-menu-hover-border", toRgb(blend(viewBg, accent, 0.85)));
            css = replaceVar(css, "-fx-accent-menubar-hover-fill", accentRgb);
            css = replaceVar(css, "-fx-accent-check-fill", toRgb(blend(viewBg, accent, 0.22)));
            css = replaceVar(css, "-fx-accent-check-hover-fill", toRgb(blend(viewBg, accent, 0.30)));
            css = replaceVar(css, "-fx-accent-check-disabled-fill", toRgb(blend(insensitiveBg, accent, 0.18)));
            css = replaceVar(css, "-fx-accent-scrollbar-hover", toRgb(blend(windowBg, accent, 0.50)));
            css = replaceVar(css, "-fx-accent-row-hover", toRgb(blend(viewBg, accent, 0.22)));
            css = replaceVar(css, "-fx-accent-drag-header", toRgba(accent, 0.75)); // Keep alpha here for floating drag overlay
            css = replaceVar(css, "-fx-accent-progress-fill", toRgb(blend(windowBg, accent, 0.55)));
            css = replaceVar(css, "-fx-accent-slider-tick", toRgb(blend(windowBg, accent, 0.55)));
            css = replaceVar(css, "-fx-accent-slider-pressed", accentRgb);
            css = replaceVar(css, "-fx-insensitive-selected-bg-color", toRgb(blend(insensitiveBg, accent, 0.35)));

            // 8. Remove the placeholder .root image lines so JavaFX doesn't double-replace or warn
            css = css.replaceAll("(?m)^\\s*-fx-(color-category|is-dark|img-[a-z-]+):.*$\\R?", "");

            // 9. Replace -fx-img-* references with full jar:file:... URLs
            css = resolveAsset(css, "-fx-img-unchecked", "ui-assets/checkbox_radio/" + colorCategory + "/unchecked.png");
            css = resolveAsset(css, "-fx-img-unchecked-hov", "ui-assets/checkbox_radio/" + colorCategory + "/unchecked-hov.png");
            css = resolveAsset(css, "-fx-img-unchecked-press", "ui-assets/checkbox_radio/" + colorCategory + "/unchecked-press.png");
            css = resolveAsset(css, "-fx-img-checked", "ui-assets/checkbox_radio/" + colorCategory + "/checked.png");
            css = resolveAsset(css, "-fx-img-radiooff", "ui-assets/checkbox_radio/" + colorCategory + "/radiooff.png");
            css = resolveAsset(css, "-fx-img-radiooff-hov", "ui-assets/checkbox_radio/" + colorCategory + "/radiooff-hov.png");
            css = resolveAsset(css, "-fx-img-radiooff-press", "ui-assets/checkbox_radio/" + colorCategory + "/radiooff-press.png");
            css = resolveAsset(css, "-fx-img-radioon", "ui-assets/checkbox_radio/" + colorCategory + "/radioon.png");

            css = resolveAsset(css, "-fx-img-arrow-down", "ui-assets/symbols_" + modeSuffix + "/arrow-down.png");
            css = resolveAsset(css, "-fx-img-arrow-right", "ui-assets/symbols_" + modeSuffix + "/arrow-right.png");
            css = resolveAsset(css, "-fx-img-checkmark-symbolic", "ui-assets/symbols_" + modeSuffix + "/checkmark-symbolic.png");
            css = resolveAsset(css, "-fx-img-decr", "ui-assets/symbols_" + modeSuffix + "/decr.png");
            css = resolveAsset(css, "-fx-img-incr", "ui-assets/symbols_" + modeSuffix + "/incr.png");
            css = resolveAsset(css, "-fx-img-moretb", "ui-assets/symbols_" + modeSuffix + "/moretb.png");
            css = resolveAsset(css, "-fx-img-plus", "ui-assets/symbols_" + modeSuffix + "/plus.png");
            css = resolveAsset(css, "-fx-img-tabx-hov", "ui-assets/symbols_" + modeSuffix + "/tabx-hov.png");
            css = resolveAsset(css, "-fx-img-tabx", "ui-assets/symbols_" + modeSuffix + "/tabx.png");

            css = replaceDirectUrl(css, "ui-assets/dialogs_icons/info.png");
            css = replaceDirectUrl(css, "ui-assets/dialogs_icons/warning.png");
            css = replaceDirectUrl(css, "ui-assets/dialogs_icons/error.png");
            css = replaceDirectUrl(css, "ui-assets/dialogs_icons/question.png");

            // 10. Encode final CSS string to Base64 Data URI
            return css;

        } catch (IOException e) {
            throw new RuntimeException("Failed to generate BreezeFX stylesheet", e);
        }
    }

    private static Map<String, String> parseKdeGlobals() throws IOException {
        Map<String, String> values = new HashMap<>();
        String configHome = System.getenv("XDG_CONFIG_HOME");
        Path path = (configHome != null && !configHome.isBlank())
                ? Paths.get(configHome, "kdeglobals")
                : Paths.get(System.getProperty("user.home"), ".config", "kdeglobals");

        if (!Files.exists(path)) {
            return values; // Falls back cleanly to BreezeLight defaults on non-KDE systems
        }

        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        String currentSection = "";

        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                currentSection = line;
            } else {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String key = line.substring(0, eq).trim();
                    String val = line.substring(eq + 1).trim();
                    values.put(currentSection + key, val);
                }
            }
        }
        return values;
    }

    /**
     * Linearly interpolates between color a and color b by ratio t (0.0 = a,
     * 1.0 = b). Automatically produces dark borders/surfaces in BreezeDark and
     * light ones in BreezeLight.
     */
    private static int[] blend(int[] a, int[] b, double t) {
        int r = (int) Math.round(a[0] + (b[0] - a[0]) * t);
        int g = (int) Math.round(a[1] + (b[1] - a[1]) * t);
        int bl = (int) Math.round(a[2] + (b[2] - a[2]) * t);
        return new int[]{
            Math.max(0, Math.min(255, r)),
            Math.max(0, Math.min(255, g)),
            Math.max(0, Math.min(255, bl))
        };
    }

    private static String replaceVar(String css, String varName, String newValue) {
        return css.replaceAll("(?m)^(\\s*" + varName + "\\s*:\\s*)[^;]+;", "$1" + newValue + ";");
    }

    private static String resolveAsset(String css, String varName, String resourcePath) {
        URL url = BreezeFX.class.getResource(resourcePath);
        if (url == null) {
            throw new RuntimeException("Missing asset inside JAR: " + resourcePath);
        }
        return css.replace(varName, "url(\"" + url.toExternalForm() + "\")");
    }

    private static String replaceDirectUrl(String css, String resourcePath) {
        URL url = BreezeFX.class.getResource(resourcePath);
        if (url != null) {
            return css.replace("url(\"" + resourcePath + "\")", "url(\"" + url.toExternalForm() + "\")");
        }
        return css;
    }

    private static int[] parseRgb(String csv) {
        String[] parts = csv.split(",");
        if (parts.length < 3) {
            return new int[]{61, 174, 233};
        }
        return new int[]{
            Integer.parseInt(parts[0].trim()),
            Integer.parseInt(parts[1].trim()),
            Integer.parseInt(parts[2].trim())
        };
    }

    private static String toRgb(int[] rgb) {
        return "rgb(" + rgb[0] + ", " + rgb[1] + ", " + rgb[2] + ")";
    }

    private static String toRgba(int[] rgb, double alpha) {
        return "rgba(" + rgb[0] + ", " + rgb[1] + ", " + rgb[2] + ", " + alpha + ")";
    }

    private static String findClosestColorName(int[] target) {
        String bestName = "blue";
        double minDist = Double.MAX_VALUE;
        for (Map.Entry<String, int[]> entry : ACCENT_PALETTE.entrySet()) {
            int[] c = entry.getValue();
            double dist = Math.pow(target[0] - c[0], 2)
                    + Math.pow(target[1] - c[1], 2)
                    + Math.pow(target[2] - c[2], 2);
            if (dist < minDist) {
                minDist = dist;
                bestName = entry.getKey();
            }
        }
        return bestName;
    }

    /**
 * Applies native KDE Plasma Breeze theming (Light, Dark, and custom accent colors)
 * to JavaFX applications, with automatic live-reloading when desktop theme settings change.
 *
 * <p>Example usage:
 * <pre>{@code
 * Scene scene = new Scene(root, 800, 600);
 * BreezeFX.apply(scene);
 * }</pre>
 */
    @SuppressWarnings("unchecked")
    public static void apply(Object scene) {
        try {
            Class<?> platformClass = Class.forName("javafx.application.Platform");
            Method runLater = platformClass.getMethod("runLater", Runnable.class);
            Method getStylesheets = scene.getClass().getMethod("getStylesheets");

            bind(url -> {
                Runnable uiTask = () -> {
                    try {
                        List<String> stylesheets = (List<String>) getStylesheets.invoke(scene);
                        stylesheets.removeIf(s -> s.contains("breezefx-"));
                        stylesheets.add(url);
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to swap BreezeFX stylesheet", e);
                    }
                };

                try {
                    runLater.invoke(null, uiTask);
                } catch (Exception e) {
                    throw new RuntimeException("Failed to dispatch BreezeFX update to JavaFX thread", e);
                }
            });
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("Expected a javafx.scene.Scene instance", e);
        }
    }

}
