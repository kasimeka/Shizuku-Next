package moe.shizuku.manager.utils;

import android.util.Log;

import androidx.annotation.NonNull;

import java.util.Locale;

public final class Logger {

    public static final Logger LOGGER = new Logger("ShizukuManager");

    private final String tag;

    private Logger(@NonNull String tag) {
        this.tag = tag;
    }

    public void w(@NonNull String msg) {
        Log.w(tag, msg);
    }

    public void w(@NonNull Throwable tr, @NonNull String fmt, @NonNull Object... args) {
        Log.w(tag, String.format(Locale.ENGLISH, fmt, args), tr);
    }

    public void e(@NonNull String msg) {
        Log.e(tag, msg);
    }

    public void e(@NonNull Throwable tr, @NonNull String fmt, @NonNull Object... args) {
        Log.e(tag, String.format(Locale.ENGLISH, fmt, args), tr);
    }
}
