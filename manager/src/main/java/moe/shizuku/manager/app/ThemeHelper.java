package moe.shizuku.manager.app;

import android.content.Context;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.annotation.StyleRes;
import moe.shizuku.manager.R;
import moe.shizuku.manager.ShizukuSettings;
import moe.shizuku.manager.utils.EnvironmentUtils;
import rikka.core.util.ResourceUtils;

public final class ThemeHelper {

    private static final String THEME_DEFAULT = "DEFAULT";
    private static final String THEME_BLACK = "BLACK";
    private static final String THEME_BLACK_BACKGROUND = "BLACK_BACKGROUND";

    private ThemeHelper() {}

    private static boolean isBlackNightTheme() {
        return ShizukuSettings.getPreferences().getBoolean(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, EnvironmentUtils.isWatch());
    }

    private static boolean isAmoledBackgroundOnly() {
        return ShizukuSettings.getPreferences().getBoolean(
                ShizukuSettings.Keys.KEY_AMOLED_BACKGROUND_ONLY, false);
    }

    public static boolean isUsingSystemColor() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ShizukuSettings.getPreferences().getBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, true);
    }

    @NonNull
    public static String getTheme(@NonNull Context context) {
        if (isBlackNightTheme()
                && ResourceUtils.isNightMode(context.getResources().getConfiguration()))
            return isAmoledBackgroundOnly() ? THEME_BLACK_BACKGROUND : THEME_BLACK;

        String theme = ShizukuSettings.getPreferences().getString(ShizukuSettings.Keys.KEY_LIGHT_THEME, THEME_DEFAULT);
        return theme != null ? theme : THEME_DEFAULT;
    }

    @StyleRes
    public static int getThemeStyleRes(@NonNull Context context) {
        switch (getTheme(context)) {
            case THEME_BLACK:
                return R.style.ThemeOverlay_Black;
            case THEME_BLACK_BACKGROUND:
                return R.style.ThemeOverlay_Black_Background;
            case THEME_DEFAULT:
            default:
                return R.style.ThemeOverlay;
        }
    }
}
