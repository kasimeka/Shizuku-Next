package rikka.shizuku.server;

import static android.app.ActivityManagerHidden.UID_OBSERVER_ACTIVE;
import static android.app.ActivityManagerHidden.UID_OBSERVER_CACHED;
import static android.app.ActivityManagerHidden.UID_OBSERVER_GONE;
import static android.app.ActivityManagerHidden.UID_OBSERVER_IDLE;

import android.app.ActivityManagerHidden;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.RemoteException;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import kotlin.collections.ArraysKt;
import rikka.hidden.compat.ActivityManagerApis;
import rikka.hidden.compat.PackageManagerApis;
import rikka.shizuku.server.util.Android17Compat;
import rikka.hidden.compat.adapter.ProcessObserverAdapter;
import rikka.hidden.compat.adapter.UidObserverAdapter;

public final class BinderSender {

    static final Logger LOGGER = new Logger("BinderSender");

    private static final String PERMISSION_MANAGER = "moe.shizuku.manager.permission.MANAGER";

    /** The pid [sendBinder] is given when only the uid is known. */
    private static final int NO_PID = -1;

    private static Binder sServer;

    private BinderSender() {
    }

    static final class ProcessObserver extends ProcessObserverAdapter {

        private static final Set<Integer> PIDS = new HashSet<>();

        @Override
        public void onForegroundActivitiesChanged(int pid, int uid, boolean foregroundActivities) throws RemoteException {
            LOGGER.d("onForegroundActivitiesChanged: pid=%d, uid=%d, foregroundActivities=%s", pid, uid, foregroundActivities ? "true" : "false");

            if (!foregroundActivities) {
                return;
            }
            synchronized (PIDS) {
                if (!PIDS.add(pid)) {
                    return;
                }
            }

            sendBinder(uid, pid);
        }

        @Override
        public void onProcessDied(int pid, int uid) {
            LOGGER.d("onProcessDied: pid=%d, uid=%d", pid, uid);

            synchronized (PIDS) {
                PIDS.remove(pid);
            }
        }

        @Override
        public void onProcessStateChanged(int pid, int uid, int procState) throws RemoteException {
            LOGGER.d("onProcessStateChanged: pid=%d, uid=%d, procState=%d", pid, uid, procState);

            synchronized (PIDS) {
                if (!PIDS.add(pid)) {
                    return;
                }
            }

            sendBinder(uid, pid);
        }
    }

    static final class UidObserver extends UidObserverAdapter {

        private static final Set<Integer> UIDS = new HashSet<>();

        @Override
        public void onUidActive(int uid) throws RemoteException {
            LOGGER.d("onUidCachedChanged: uid=%d", uid);

            uidStarts(uid);
        }

        @Override
        public void onUidCachedChanged(int uid, boolean cached) throws RemoteException {
            LOGGER.d("onUidCachedChanged: uid=%d, cached=%s", uid, Boolean.toString(cached));

            if (!cached) {
                uidStarts(uid);
            }
        }

        @Override
        public void onUidIdle(int uid, boolean disabled) throws RemoteException {
            LOGGER.d("onUidIdle: uid=%d, disabled=%s", uid, Boolean.toString(disabled));

            uidStarts(uid);
        }

        @Override
        public void onUidGone(int uid, boolean disabled) {
            LOGGER.d("onUidGone: uid=%d, disabled=%s", uid, Boolean.toString(disabled));

            synchronized (UIDS) {
                if (UIDS.remove(uid)) {
                    LOGGER.v("Uid %d dead", uid);
                }
            }
        }

        private static void uidStarts(int uid) throws RemoteException {
            synchronized (UIDS) {
                if (!UIDS.add(uid)) {
                    LOGGER.v("Uid %d already starts", uid);
                    return;
                }
                LOGGER.v("Uid %d starts", uid);
            }

            sendBinder(uid, NO_PID);
        }
    }

    static void sendBinder(int uid, int pid) throws RemoteException {
        List<String> packages = PackageManagerApis.getPackagesForUidNoThrow(uid);
        if (packages.isEmpty())
            return;

        LOGGER.d("sendBinder to uid %d: packages=%s", uid, TextUtils.join(", ", packages));
        ServerLog.mark("sendBinder to uid " + uid + ", pid " + pid);

        int userId = Uids.userId(uid);
        for (String packageName : packages) {
            PackageInfo pi = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
            if (pi == null || pi.requestedPermissions == null)
                continue;

            if (ArraysKt.contains(pi.requestedPermissions, PERMISSION_MANAGER)) {
                if (holdsManagerPermission(uid, pid)) {
                    ShizukuService.sendBinderToManager(sServer, userId);
                    return;
                }
            } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION)) {
                ShizukuService.sendBinderToUserApp(sServer, packageName, userId);
                return;
            }
        }
    }

    private static boolean holdsManagerPermission(int uid, int pid) throws RemoteException {
        int result = pid == NO_PID
                ? Android17Compat.checkPermission(PERMISSION_MANAGER, uid)
                : ActivityManagerApis.checkPermission(PERMISSION_MANAGER, pid, uid);
        return result == PackageManager.PERMISSION_GRANTED;
    }

    public static void register(@NonNull Binder server) {
        sServer = server;

        try {
            ActivityManagerApis.registerProcessObserver(new ProcessObserver());
        } catch (Throwable tr) {
            LOGGER.e(tr, "registerProcessObserver");
        }

        try {
            ActivityManagerApis.registerUidObserver(new UidObserver(),
                    UID_OBSERVER_GONE | UID_OBSERVER_IDLE | UID_OBSERVER_ACTIVE | UID_OBSERVER_CACHED,
                    ActivityManagerHidden.PROCESS_STATE_UNKNOWN,
                    null);
        } catch (Throwable tr) {
            LOGGER.e(tr, "registerUidObserver");
        }
    }
}
