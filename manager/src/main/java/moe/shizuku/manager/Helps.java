package moe.shizuku.manager;

import moe.shizuku.manager.utils.MultiLocaleEntity;

public final class Helps {

    public static final MultiLocaleEntity ADB = new MultiLocaleEntity();
    public static final MultiLocaleEntity KISH = new MultiLocaleEntity();

    private Helps() {}

    static {
        ADB.put("zh-CN", "https://shizuku.rikka.app/zh-hans/guide/setup/");
        ADB.put("zh-TW", "https://shizuku.rikka.app/zh-hant/guide/setup/");
        ADB.put("en", "https://shizuku.rikka.app/guide/setup/");

        KISH.put("en", "https://github.com/kasimeka/kirizuku-api#kish");
    }
}
