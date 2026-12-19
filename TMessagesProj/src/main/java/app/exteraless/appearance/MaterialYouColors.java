package app.exteraless.appearance;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.util.SparseIntArray;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.ui.ActionBar.Theme;

import tw.nekomimi.nekogram.helpers.MonetHelper;

public final class MaterialYouColors {

    public static final int ACCENT_THEME = 0;
    public static final int ACCENT_SYSTEM = 1;
    public static final int ACCENT_CUSTOM = 2;

    public static final int DEFAULT_CUSTOM_ACCENT = 0xFFBFC0F6;

    private static final String PREFS_NAME = "litegram_settings";
    private static final String KEY_ACCENT_MODE = "litegram_md_accent_mode";
    private static final String KEY_ACCENT_CUSTOM = "litegram_md_accent_custom";

    private static final int KIND_FOREGROUND = 1;
    private static final int KIND_FILLED = 2;
    private static final int KIND_PRESSED = 3;

    private static volatile boolean accentLoaded;
    private static volatile int cachedAccentMode = ACCENT_SYSTEM;
    private static volatile int cachedCustomAccent = DEFAULT_CUSTOM_ACCENT;
    private static volatile SparseIntArray accentKeys;

    private MaterialYouColors() {
    }

    private static void ensureAccentLoaded() {
        if (accentLoaded) return;
        synchronized (MaterialYouColors.class) {
            if (accentLoaded) return;
            Context ctx = ApplicationLoader.applicationContext;
            if (ctx != null) {
                SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                int defaultMode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? ACCENT_SYSTEM : ACCENT_THEME;
                cachedAccentMode = prefs.getInt(KEY_ACCENT_MODE, defaultMode);
                cachedCustomAccent = prefs.getInt(KEY_ACCENT_CUSTOM, DEFAULT_CUSTOM_ACCENT) | 0xFF000000;
                accentLoaded = true;
            }
        }
    }

    public static int getAccentMode() {
        ensureAccentLoaded();
        return cachedAccentMode;
    }

    public static int getCustomAccentColor() {
        ensureAccentLoaded();
        return cachedCustomAccent;
    }

    public static boolean hasAccentOverride() {
        ensureAccentLoaded();
        return cachedAccentMode == ACCENT_SYSTEM || cachedAccentMode == ACCENT_CUSTOM;
    }

    public static void setAccentMode(int mode) {
        int clamped = (mode >= ACCENT_THEME && mode <= ACCENT_CUSTOM) ? mode : ACCENT_THEME;
        cachedAccentMode = clamped;
        accentLoaded = true;
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_ACCENT_MODE, clamped)
                    .apply();
        }
        notifyThemeUpdated();
    }

    public static void setCustomAccentColor(int color) {
        int opaque = color | 0xFF000000;
        cachedCustomAccent = opaque;
        cachedAccentMode = ACCENT_CUSTOM;
        accentLoaded = true;
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_ACCENT_MODE, ACCENT_CUSTOM)
                    .putInt(KEY_ACCENT_CUSTOM, opaque)
                    .apply();
        }
        notifyThemeUpdated();
    }

    private static void notifyThemeUpdated() {
        Theme.ThemeInfo current = Theme.getCurrentTheme();
        if (current != null) {
            boolean night = Theme.isCurrentThemeNight();
            Theme.applyTheme(current, false, night);
            NotificationCenter.getGlobalInstance().postNotificationName(
                    NotificationCenter.needSetDayNightTheme, current, night, null,
                    Theme.DEFALT_THEME_ACCENT_ID);
        } else {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.didSetNewTheme, false);
        }
    }

    public static int resolveSystemAccent(boolean dark, boolean filled) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                int resId;
                if (filled) {
                    resId = dark ? android.R.color.system_accent1_500 : android.R.color.system_accent1_600;
                } else {
                    resId = dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600;
                }
                return ctx.getColor(resId) | 0xFF000000;
            } catch (Throwable ignored) {
            }
        }
        return dark ? (filled ? 0xFF5A5EA6 : DEFAULT_CUSTOM_ACCENT) : 0xFF4F54A8;
    }

    public static int resolveAccentColor(boolean filled, boolean pressed) {
        ensureAccentLoaded();
        boolean dark = Theme.isCurrentThemeDark();
        int color;
        if (cachedAccentMode == ACCENT_SYSTEM) {
            color = resolveSystemAccent(dark, filled);
        } else {
            color = cachedCustomAccent;
            if (filled && ColorUtils.calculateLuminance(color) > 0.45) {
                color = ColorUtils.blendARGB(color, 0xFF000000, 0.28f);
            } else if (!filled && !dark && ColorUtils.calculateLuminance(color) > 0.55) {
                color = ColorUtils.blendARGB(color, 0xFF000000, 0.35f);
            }
        }
        if (pressed) {
            color = ColorUtils.blendARGB(color, dark ? 0xFFFFFFFF : 0xFF000000, 0.14f);
        }
        return color | 0xFF000000;
    }

    public static int overrideAccentColor(int key, int original) {
        if (!hasAccentOverride()) {
            return original;
        }
        int kind = getAccentKeys().get(key, 0);
        if (kind == 0) {
            return original;
        }
        int alpha = Color.alpha(original);
        if (alpha == 0) {
            return original;
        }
        int accent = resolveAccentColor(kind == KIND_FILLED || kind == KIND_PRESSED, kind == KIND_PRESSED);
        return ColorUtils.setAlphaComponent(accent, alpha);
    }

    private static SparseIntArray getAccentKeys() {
        SparseIntArray map = accentKeys;
        if (map != null) {
            return map;
        }
        synchronized (MaterialYouColors.class) {
            if (accentKeys != null) {
                return accentKeys;
            }
            SparseIntArray table = new SparseIntArray(64);
            // Filled accent surfaces (white icon/text on top)
            table.put(Theme.key_chat_messagePanelVoiceBackground, KIND_FILLED);
            table.put(Theme.key_chat_recordedVoiceBackground, KIND_FILLED);
            table.put(Theme.key_chat_recordedVoiceDarkerBackground, KIND_PRESSED);
            table.put(Theme.key_featuredStickers_addButton, KIND_FILLED);
            table.put(Theme.key_featuredStickers_addButton2, KIND_FILLED);
            table.put(Theme.key_featuredStickers_addButtonPressed, KIND_PRESSED);
            table.put(Theme.key_chats_actionBackground, KIND_FILLED);
            table.put(Theme.key_chats_actionPressedBackground, KIND_PRESSED);
            table.put(Theme.key_chats_unreadCounter, KIND_FILLED);
            table.put(Theme.key_switchTrackChecked, KIND_FILLED);
            table.put(Theme.key_switch2TrackChecked, KIND_FILLED);

            // Foreground accents (icons, cursors, links, tabs, checks, cancel text)
            table.put(Theme.key_chat_messagePanelSend, KIND_FOREGROUND);
            table.put(Theme.key_chat_recordedVoiceProgress, KIND_FOREGROUND);
            table.put(Theme.key_chat_recordedVoicePlayPause, KIND_FOREGROUND);
            table.put(Theme.key_chat_messagePanelCursor, KIND_FOREGROUND);
            table.put(Theme.key_chat_TextSelectionCursor, KIND_FOREGROUND);
            table.put(Theme.key_chat_recordVoiceCancel, KIND_FOREGROUND);
            table.put(Theme.key_chat_messagePanelCancelInlineBot, KIND_FOREGROUND);
            table.put(Theme.key_chats_onlineCircle, KIND_FOREGROUND);
            table.put(Theme.key_chats_verifiedBackground, KIND_FOREGROUND);
            table.put(Theme.key_chats_sentCheck, KIND_FOREGROUND);
            table.put(Theme.key_chats_sentReadCheck, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText2, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText3, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText4, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText5, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText6, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueText7, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueHeader, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueIcon, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteBlueButton, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteValueText, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteLinkText, KIND_FOREGROUND);
            table.put(Theme.key_windowBackgroundWhiteInputFieldActivated, KIND_FOREGROUND);
            table.put(Theme.key_dialogTextBlue, KIND_FOREGROUND);
            table.put(Theme.key_dialogTextBlue2, KIND_FOREGROUND);
            table.put(Theme.key_dialogTextBlue4, KIND_FOREGROUND);
            table.put(Theme.key_dialogButton, KIND_FOREGROUND);
            table.put(Theme.key_dialogTextLink, KIND_FOREGROUND);
            table.put(Theme.key_dialogInputFieldActivated, KIND_FOREGROUND);
            table.put(Theme.key_actionBarTabActiveText, KIND_FOREGROUND);
            table.put(Theme.key_actionBarTabLine, KIND_FOREGROUND);
            table.put(Theme.key_checkbox, KIND_FOREGROUND);
            table.put(Theme.key_radioBackgroundChecked, KIND_FOREGROUND);
            table.put(Theme.key_player_buttonActive, KIND_FOREGROUND);
            table.put(Theme.key_player_progress, KIND_FOREGROUND);
            table.put(Theme.key_progressCircle, KIND_FOREGROUND);
            table.put(Theme.key_profile_status, KIND_FOREGROUND);
            table.put(Theme.key_profile_verifiedBackground, KIND_FOREGROUND);
            table.put(Theme.key_profile_actionIcon, KIND_FOREGROUND);
            table.put(Theme.key_chat_inReplyLine, KIND_FOREGROUND);
            table.put(Theme.key_chat_inReplyNameText, KIND_FOREGROUND);
            table.put(Theme.key_chat_outReplyLine, KIND_FOREGROUND);
            table.put(Theme.key_chat_outReplyNameText, KIND_FOREGROUND);
            table.put(Theme.key_chat_outSentCheck, KIND_FOREGROUND);
            table.put(Theme.key_chat_outSentCheckSelected, KIND_FOREGROUND);
            table.put(Theme.key_chat_outSentCheckRead, KIND_FOREGROUND);
            table.put(Theme.key_chat_outSentCheckReadSelected, KIND_FOREGROUND);
            table.put(Theme.key_chat_messageLinkIn, KIND_FOREGROUND);
            table.put(Theme.key_chat_messageLinkOut, KIND_FOREGROUND);
            table.put(Theme.key_glass_tabSelected, KIND_FOREGROUND);
            table.put(Theme.key_glass_tabSelectedText, KIND_FOREGROUND);
            table.put(Theme.key_telegram_color, KIND_FOREGROUND);

            accentKeys = table;
            return table;
        }
    }

    public static int surfaceContainer(Theme.ResourcesProvider provider) {
        int surface = Theme.getColor(Theme.key_windowBackgroundWhite, provider);
        int fallback = ColorUtils.calculateLuminance(surface) < 0.25
                ? ColorUtils.blendARGB(ColorUtils.setAlphaComponent(surface, 255), 0xFF3A424D, 0.35f)
                : tintSurface(provider, 0.06f);
        return role("surface_container_light", "surface_container_high_dark", fallback, provider);
    }

    public static int chatInputPanel(Theme.ResourcesProvider provider) {
        int panel = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_chat_messagePanelBackground, provider), 255);
        int fallback = ColorUtils.calculateLuminance(panel) < 0.25
                ? ColorUtils.blendARGB(panel, 0xFF3E3F4A, 0.35f)
                : panel;
        return role("surface_container_high_light", "surface_container_high_dark", fallback, provider);
    }

    public static int chatInputContainer(Theme.ResourcesProvider provider) {
        int panel = chatInputPanel(provider);
        int fallback = ColorUtils.calculateLuminance(panel) > 0.4
                ? ColorUtils.blendARGB(panel, 0xFFFFFFFF, 0.65f)
                : ColorUtils.blendARGB(panel, 0xFF14141A, 0.45f);
        return role("surface_container_lowest_light", "surface_container_low_dark",
                ColorUtils.setAlphaComponent(fallback, 255), provider);
    }

    public static int primaryContainer(Theme.ResourcesProvider provider) {
        return role("primary_container_light", "primary_container_dark", tintSurface(provider, 0.21f), provider);
    }

    public static int onPrimaryContainer(Theme.ResourcesProvider provider) {
        return role("on_primary_container_light", "on_primary_container_dark",
                Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider), provider);
    }

    public static int secondaryContainer(Theme.ResourcesProvider provider) {
        return role("secondary_container_light", "secondary_container_dark", tintSurface(provider, 0.16f), provider);
    }

    public static int onSecondaryContainer(Theme.ResourcesProvider provider) {
        return role("on_secondary_container_light", "on_secondary_container_dark",
                Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider), provider);
    }

    public static int outline(Theme.ResourcesProvider provider) {
        int surface = Theme.getColor(Theme.key_windowBackgroundWhite, provider);
        int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider);
        return role("outline_light", "outline_dark", ColorUtils.blendARGB(surface, text, 0.45f), provider);
    }

    private static int tintSurface(Theme.ResourcesProvider provider, float amount) {
        int surface = Theme.getColor(Theme.key_windowBackgroundWhite, provider);
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, provider);
        return ColorUtils.blendARGB(surface, accent, amount);
    }

    private static int role(String light, String dark, int fallback, Theme.ResourcesProvider provider) {
        if (provider == null && Theme.isCurrentThemeMonet()) {
            Integer color = MonetHelper.resolveToken(Theme.isCurrentThemeDark() ? dark : light);
            if (color != null) {
                return color;
            }
        }
        return fallback;
    }
}
