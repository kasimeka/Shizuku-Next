package moe.shizuku.manager.utils;

import androidx.annotation.Nullable;

public class UserInfoCompat {

    public final int id;
    @Nullable
    public final String name;

    public UserInfoCompat(int id, @Nullable String name) {
        this.id = id;
        this.name = name;
    }
}
