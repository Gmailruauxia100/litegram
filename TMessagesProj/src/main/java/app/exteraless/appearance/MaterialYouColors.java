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

    public static int chatInputPanel(Theme.ResourcesProvider provider) {
        int panel = Theme.getColor(Theme.key_chat_messagePanelBackground, provider);
        return role("surface_container_light", "surface_container_dark", ColorUtils.setAlphaComponent(panel, 255), provider);
    }

    public static int chatInputContainer(Theme.ResourcesProvider provider) {
        int panel = chatInputPanel(provider);
        int text = Theme.getColor(Theme.key_chat_messagePanelText, provider);
        float blend = ColorUtils.calculateLuminance(panel) > 0.4 ? 0.06f : 0.08f;
        return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(panel, ColorUtils.setAlphaComponent(text, 255), blend), 255);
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
