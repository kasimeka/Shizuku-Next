package moe.shizuku.manager.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;

public class MultiLocaleEntity extends LinkedHashMap<String, String> {

    private static final long serialVersionUID = 1L;

    @Nullable
    public String get() {
        return get(Locale.getDefault());
    }

    @Nullable
    public String get(@NonNull Locale locale) {
        if (size() > 0) {
            String language = locale.getLanguage();
            String region = locale.getCountry();

            // fully match
            String full = region.isEmpty() ? language : language + "_" + region;
            for (String l : keySet()) {
                if (full.equals(l.replace('-', '_'))) {
                    return get(l);
                }
            }

            // match language only keys
            for (String l : keySet()) {
                if (language.equals(l)) {
                    return get(l);
                }
            }

            // match a language_region with only language
            for (String l : keySet()) {
                if (l.startsWith(language)) {
                    return get(l);
                }
            }

            if (containsKey("en")) {
                return get("en");
            }

            if (containsKey("default")) {
                return get("default");
            }

            for (String key : keySet()) {
                if (!"overwrite_default".equals(key))
                    return get(key);
            }
        }
        return null;
    }
}
