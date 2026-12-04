package rikka.shizuku.server;

import android.content.pm.PackageInfo;
import android.util.ArrayMap;

import androidx.annotation.NonNull;

import java.io.File;
import java.util.Map;

import moe.shizuku.starter.ServiceStarter;
import rikka.shizuku.server.util.Android17Compat;
import rikka.shizuku.server.util.UsersCompat;

/** How kirizuku starts user services, and how it notices that the app behind one went away or was updated. */
public class ShizukuUserServiceManager implements UserServiceHost {

    private static final Logger LOGGER = new Logger("ShizukuUserServices");

    private final Map<UserServiceRecord, ApkChangedListener> apkChangedListeners = new ArrayMap<>();

    @NonNull
    @Override
    public String startCommand(@NonNull UserServiceLaunch launch, @NonNull AppProcess appProcess32) {
        String appProcess = "/system/bin/app_process";
        if (appProcess32 == AppProcess.ThirtyTwoBit && new File("/system/bin/app_process32").exists()) {
            appProcess = "/system/bin/app_process32";
        }
        return ServiceStarter.commandForUserService(
                appProcess,
                ShizukuService.getManagerApplicationInfo().sourceDir,
                ShizukuService.MANAGER_APPLICATION_ID,
                launch);
    }

    @Override
    public void onRecordCreated(@NonNull UserServiceRecord record, @NonNull PackageInfo packageInfo) {
        String packageName = packageInfo.packageName;
        ApkChangedListener listener = new ApkChangedListener() {
            @Override
            public void onApkChanged() {
                String newSourceDir = null;

                for (int userId : UsersCompat.getUserIdsNoThrow()) {
                    PackageInfo pi = Android17Compat.getPackageInfo(packageName, 0, userId);
                    if (pi != null && pi.applicationInfo != null && pi.applicationInfo.sourceDir != null) {
                        newSourceDir = pi.applicationInfo.sourceDir;
                        break;
                    }
                }

                if (newSourceDir == null) {
                    LOGGER.v("remove record %s because package %s has been removed", record.getToken(), packageName);
                    record.remove();
                } else {
                    LOGGER.v("update apk listener for record %s since package %s is upgrading", record.getToken(), packageName);
                    ApkChangedObservers.stop(this);
                    ApkChangedObservers.start(newSourceDir, this);
                }
            }
        };

        ApkChangedObservers.start(packageInfo.applicationInfo.sourceDir, listener);
        synchronized (apkChangedListeners) {
            apkChangedListeners.put(record, listener);
        }
    }

    @Override
    public void onRecordRemoved(@NonNull UserServiceRecord record) {
        ApkChangedListener listener;
        synchronized (apkChangedListeners) {
            listener = apkChangedListeners.remove(record);
        }
        if (listener != null) {
            ApkChangedObservers.stop(listener);
        }
    }
}
