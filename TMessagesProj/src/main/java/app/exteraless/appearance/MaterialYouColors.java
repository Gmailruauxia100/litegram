package app.exteraless.appearance;

import androidx.core.graphics.ColorUtils;

import org.telegram.ui.ActionBar.Theme;

import tw.nekomimi.nekogram.helpers.MonetHelper;

public final class MaterialYouColors {

    private MaterialYouColors() {
    }

    public static int surfaceContainer(Theme.ResourcesProvider provider) {
        return role("surface_container_light", "surface_container_dark", tintSurface(provider, 0.06f), provider);
    }

    public static int surfaceContainerHigh(Theme.ResourcesProvider provider) {
        return role("surface_container_high_light", "surface_container_high_dark", tintSurface(provider, 0.11f), provider);
    }

    public static int chatInputContainer(Theme.ResourcesProvider provider) {
        int panel = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_chat_messagePanelBackground, provider), 255);
        int text = Theme.getColor(Theme.key_chat_messagePanelText, provider);
        return ColorUtils.blendARGB(panel, ColorUtils.setAlphaComponent(text, 255), 0.09f);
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
