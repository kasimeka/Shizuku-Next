package moe.shizuku.manager.manage;

import moe.shizuku.manager.manage.IHidingActivityCallback;

interface IHidingActivityWatcher {
    boolean start(in String[] packages, IHidingActivityCallback callback);
    void updatePackages(in String[] packages);
    void stop();
    void destroy();
}
