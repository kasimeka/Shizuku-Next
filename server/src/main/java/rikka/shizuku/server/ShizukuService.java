package rikka.shizuku.server;

import static android.Manifest.permission.WRITE_SECURE_SETTINGS;
import static rikka.shizuku.server.ServerConstants.PERMISSION;

import android.content.Context;
import android.content.IContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.UserInfo;
import android.ddm.DdmHandleAppName;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import kirizuku.kish.KishLibrary;
import kotlin.collections.ArraysKt;
import moe.shizuku.starter.util.IContentProviderCompat;
import rikka.hidden.compat.ActivityManagerApis;
import rikka.hidden.compat.DeviceIdleControllerApis;
import rikka.hidden.compat.PackageManagerApis;
import rikka.hidden.compat.UserManagerApis;
import rikka.parcelablelist.ParcelableListSlice;
import rikka.shizuku.protocol.Grant;
import rikka.shizuku.protocol.PermissionFlags;
import rikka.shizuku.protocol.Protocol;
import rikka.shizuku.server.util.Android17Compat;
import rikka.shizuku.server.util.InstalledPackagesCompat;
import rikka.shizuku.server.util.UsersCompat;

import static rikka.shizuku.protocol.BundlesKt.deliveryBundle;

/**
 * kirizuku's server: [ShizukuServer] answers apps, and this decides what is kirizuku's - who the manager is, where
 * permissions are kept and how they are asked for, and the manager's own transactions.
 */
public final class ShizukuService implements ServerHost {

    private static final Logger LOGGER = new Logger("ShizukuService");

    public static final String MANAGER_APPLICATION_ID;

    static {
        String packageName = null;
        try {
            String apk = System.getenv("CLASSPATH");

            int lastSlash = apk.lastIndexOf(File.separatorChar);
            String parentDir = apk.substring(0, lastSlash);

            int secondLastSlash = parentDir.lastIndexOf(File.separatorChar);
            String dirName = parentDir.substring(secondLastSlash + 1);

            int dash = dirName.indexOf('-');
            packageName = dash > 0 ? dirName.substring(0, dash) : dirName;

            LOGGER.i("Manager package name is " + packageName);
        } catch (Throwable tr) {
            LOGGER.w(tr, "Couldn't get manager package name from CLASSPATH");
        }
        MANAGER_APPLICATION_ID = packageName;
    }

    private static final long SYSTEM_SERVICE_POLL_MS = 1000;

    private static final long MANAGER_RECHECK_INTERVAL_MS = 2000;

    private static final long UNLOCK_SWEEP_INTERVAL_MS = 1000;

    /** A phone that is not unlocked within this is not going to be, as far as a boot start is concerned. */
    private static final long UNLOCK_SWEEP_GIVE_UP_MS = 30 * 60 * 1000;

    private static final long MANAGER_APK_SETTLE_MS = 1500;

    /** How long to wait after force stopping the manager before handing it the binder again. */
    private static final long MANAGER_RESTART_WAIT_MS = 1000;

    private static final long POWER_SAVE_WHITELIST_MS = 30 * 1000;

    /** PowerExemptionManager#REASON_SHELL. */
    private static final int REASON_SHELL = 316;

    // app_process starts no main looper, and prepareMainLooper is the only way to make one.
    @SuppressWarnings("deprecation")
    public static void main(@NonNull String[] args) {
        // First, and before anything can fail: from here on the manager can read what this
        // process did, which it otherwise cannot tell apart from the server never running.
        ServerLog.phase("main entered, uid=" + Process.myUid() + ", sdk=" + Build.VERSION.SDK_INT);

        try {
            DdmHandleAppName.setAppName("shizuku_server", 0);
            KishLibrary.load(System.getProperty("shizuku.library.path"));

            Looper.prepareMainLooper();
            new ShizukuService();
            ServerLog.phase("service created, entering the main looper");

            Looper.loop();
        } catch (Throwable tr) {
            // Nothing else can report this one: there is no manager connection to report it
            // over yet, and the logcat is not readable by the app that is waiting.
            ServerLog.mark("startup failed: " + Log.getStackTraceString(tr));
            throw tr;
        }
    }

    private static void waitSystemService(String name) {
        while (ServiceManager.getService(name) == null) {
            try {
                LOGGER.i("service " + name + " is not started, wait 1s.");
                Thread.sleep(SYSTEM_SERVICE_POLL_MS);
            } catch (InterruptedException e) {
                LOGGER.w(e, "interrupted waiting for %s", name);
            }
        }
    }

    @Nullable
    public static ApplicationInfo getManagerApplicationInfo() {
        return Android17Compat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, 0);
    }

    private final Handler mainHandler = new Handler(Looper.myLooper());
    private final ShizukuConfigManager configManager = new ShizukuConfigManager();
    private final ShizukuServer server;
    private final Clients clients;
    /**
     * The manager's app id, read again whenever the manager may have been reinstalled: a manager uninstalled and
     * installed again while the server keeps running comes back under a new uid. See [isManagerAppId].
     */
    private volatile int managerAppId;

    /** When each caller was last looked up because it did not match, for the rate limit. */
    private final Map<Integer, Long> managerRecheckedAt = new ConcurrentHashMap<>();

    /** The listener on the manager's APK, kept so a moved watch leaves no stale listener behind. */
    private final ApkChangedListener managerApkListener = () ->
            mainHandler.postDelayed(this::onManagerApkChanged, MANAGER_APK_SETTLE_MS);

    /** True while a watch that could not be registered is waiting to be retried. */
    private final AtomicBoolean managerApkRetryPending = new AtomicBoolean();

    private ShizukuService() {
        server = new ShizukuServer(this, new UserServiceRegistry(new ShizukuUserServiceManager(), mainHandler));
        clients = server.getClients();

        LOGGER.i("starting server...");
        ServerLog.phase("starting server");

        waitSystemService("package");
        waitSystemService(Context.ACTIVITY_SERVICE);
        waitSystemService(Context.USER_SERVICE);
        waitSystemService(Context.APP_OPS_SERVICE);
        ServerLog.phase("system services are up");

        ApplicationInfo ai = getManagerApplicationInfo();
        if (ai == null) {
            System.exit(ServerConstants.MANAGER_APP_NOT_FOUND);
            return;
        }

        managerAppId = Uids.appId(ai.uid);

        watchManagerApk(ai.sourceDir);

        BinderSender.register(server);

        // Before the hand-over below, not after: from that point on apps are waiting on this
        // process, and a looper that stops answering while they wait is the case the manager's
        // watchdog cannot see. What it needs is a binder death, which is what this produces.
        ServerWatchdog.start(mainHandler);

        // The manager first. It is the one waiting on the start screen, and the clients are only
        // reached after listing every package that asks for the permission and starting the provider
        // of each, which on a phone with many of them is the longer part. Nothing depends on the
        // order: the two are independent hand-overs, and the manager is among the packages the
        // clients' pass lists as well.
        mainHandler.post(() -> {
            ServerLog.phase("handing the binder to the manager");
            sendBinderToManager();
            ServerLog.phase("handed the binder to the manager");
            ServerLog.phase("handing the binder to the clients");
            sendBinderToClient();
            ServerLog.phase("handed the binder to the clients");
            scheduleBinderSweepAfterUnlock();
        });
    }

    /**
     * When the user had not unlocked at start-up, hands the binder to the clients again once they
     * do.
     *
     * Before the unlock the package manager lists only direct-boot aware apps, and the provider of
     * an app that is not direct-boot aware cannot be started for a locked user, so the pass above
     * reaches few of the apps that want the binder. The ones that start after the unlock are caught
     * by [BinderSender] as they come up. An app that was already running before it - a launcher is
     * - is not: the sender remembers having seen its uid, and it will not send again until the uid
     * has gone. This is the pass for those, once, at the unlock.
     *
     * Polled, because a process with no context cannot hear the unlock broadcast, and it is a
     * question of a second or two whether it is found at once or not; nothing is waiting on it.
     */
    private void scheduleBinderSweepAfterUnlock() {
        // Asked of what the listing saw, not of now: the unlock may have come while the passes above
        // were running, with the partial list in them.
        if (!configManager.wasListedWhileLocked()) {
            return;
        }
        ServerLog.mark("user 0 had not unlocked at start-up: the clients get the binder again when it does");
        long giveUpAt = SystemClock.uptimeMillis() + UNLOCK_SWEEP_GIVE_UP_MS;
        mainHandler.postDelayed(() -> sweepAfterUnlock(giveUpAt), UNLOCK_SWEEP_INTERVAL_MS);
    }

    /** One poll of [scheduleBinderSweepAfterUnlock]: the sweep once user 0 has unlocked, another poll until then. */
    private void sweepAfterUnlock(long giveUpAt) {
        if (Boolean.FALSE.equals(UsersCompat.isUserUnlocked(0))) {
            if (SystemClock.uptimeMillis() < giveUpAt) {
                mainHandler.postDelayed(() -> sweepAfterUnlock(giveUpAt), UNLOCK_SWEEP_INTERVAL_MS);
            } else {
                ServerLog.mark("user 0 has not unlocked; no longer waiting to hand out binders");
            }
            return;
        }
        ServerLog.phase("user 0 unlocked: handing the binder to the clients again");
        // Not the snapshot: it was taken while locked, which is the reason for this pass.
        for (int userId : UsersCompat.getUserIdsNoThrow()) {
            sendBinderToClient(server, userId, null);
        }
        ServerLog.phase("handed the binder to the clients again");
    }

    /**
     * Watches the manager's APK, and keeps watching it.
     *
     * The observer fires once and stops, so it is armed again on the APK as it is now: an update
     * moves the APK to a new folder, and an observer left on the old one would see nothing after
     * that, so an uninstall that followed an update would go unnoticed. The look is delayed a little
     * because the old APK goes before the package manager has finished recording the new one.
     */
    private void watchManagerApk(String sourceDir) {
        linkStarter();
        if (!startManagerApkWatch(sourceDir)) {
            retryManagerApkWatch();
            return;
        }
        mainHandler.postDelayed(() -> {
            ApplicationInfo now = getManagerApplicationInfo();
            if (now == null) {
                exitManagerMissing();
                return;
            }
            updateManagerAppId(now);
            if (!sourceDir.equals(now.sourceDir) || !new File(sourceDir).exists()) {
                watchManagerApk(now.sourceDir);
            }
        }, MANAGER_APK_SETTLE_MS);
    }

    /** Stops the old listener and arms [sourceDir], returning whether the folder was ready. */
    private boolean startManagerApkWatch(String sourceDir) {
        ApkChangedObservers.stop(managerApkListener);
        return ApkChangedObservers.start(sourceDir, managerApkListener);
    }

    /** Retries a watch registration after the APK folder appears, without stacking retries. */
    private void retryManagerApkWatch() {
        if (!managerApkRetryPending.compareAndSet(false, true)) {
            return;
        }
        LOGGER.w("manager APK is not ready to watch, retrying...");
        mainHandler.postDelayed(() -> {
            managerApkRetryPending.set(false);
            onManagerApkChanged();
        }, MANAGER_APK_SETTLE_MS);
    }

    /** Handles a one-shot APK change: refreshes the id and watches the current APK. */
    private void onManagerApkChanged() {
        ApplicationInfo now = getManagerApplicationInfo();
        if (now == null) {
            exitManagerMissing();
            return;
        }
        updateManagerAppId(now);
        watchManagerApk(now.sourceDir);
    }

    /** Leaves the server running only for an installed manager. */
    private static void exitManagerMissing() {
        LOGGER.w("manager app is uninstalled in user 0, exiting...");
        System.exit(ServerConstants.MANAGER_APP_NOT_FOUND);
    }

    /**
     * Points [ServerConstants.STARTER_LINK] at the installed manager's starter, so a start over USB after this one is
     * a short command rather than a path through the APK's randomised folder. Done whenever the APK is watched anew,
     * which is when its path may have changed; replaced in one rename, so adb never sees it missing. A server that
     * cannot write there just goes without.
     */
    private static synchronized void linkStarter() {
        ApplicationInfo ai = getManagerApplicationInfo();
        if (ai == null) {
            return;
        }
        File starter = new File(ai.nativeLibraryDir, "libshizuku.so");
        File link = new File(ServerConstants.STARTER_LINK);
        File staged = new File(link.getPath() + ".new");
        try {
            staged.delete();
            Os.symlink(starter.getPath(), staged.getPath());
            Os.rename(staged.getPath(), link.getPath());
        } catch (ErrnoException e) {
            LOGGER.w(e, "could not link %s to %s", link, starter);
        }
    }

    /**
     * Updates the stored manager app id from the package manager.
     *
     * Returns true when the id changed, so the caller can move the APK watch to the new path.
     */
    private boolean updateManagerAppId(ApplicationInfo ai) {
        int appId = Uids.appId(ai.uid);
        if (appId == managerAppId) {
            return false;
        }
        LOGGER.i("manager app id changed from %d to %d", managerAppId, appId);
        managerAppId = appId;
        managerRecheckedAt.clear();
        return true;
    }

    /**
     * Whether a caller's uid is the manager's.
     *
     * A mismatch is checked against the package manager before it is believed, at most once per
     * caller per [MANAGER_RECHECK_INTERVAL_MS]: the APK watch is what normally notices a reinstall,
     * and this is what still answers correctly when it did not. The rate limit is there because
     * every call from a client app that is not the manager passes through here.
     */
    private boolean isManagerAppId(int callingUid) {
        int appId = Uids.appId(callingUid);
        if (appId == managerAppId) {
            return true;
        }
        long now = SystemClock.uptimeMillis();
        Long recheckedAt = managerRecheckedAt.get(appId);
        if (recheckedAt != null && now - recheckedAt < MANAGER_RECHECK_INTERVAL_MS) {
            return false;
        }
        managerRecheckedAt.put(appId, now);
        ApplicationInfo ai = getManagerApplicationInfo();
        if (ai == null) {
            return false;
        }
        if (updateManagerAppId(ai)) {
            watchManagerApk(ai.sourceDir);
        }
        return appId == managerAppId;
    }

    /** Whether [pi] is a package that asks for the API permission. */
    private static boolean requestsPermission(@Nullable PackageInfo pi) {
        return pi != null && pi.requestedPermissions != null
                && ArraysKt.contains(pi.requestedPermissions, PERMISSION);
    }

    /** The packages of [uid] that ask for the API permission. */
    private static List<String> packagesRequestingPermission(int uid) {
        int userId = Uids.userId(uid);
        return PackageManagerApis.getPackagesForUidNoThrow(uid).stream()
                .filter(packageName -> requestsPermission(
                        Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId)))
                .collect(Collectors.toList());
    }

    @NonNull
    @Override
    public String getManagerPackageName() {
        return MANAGER_APPLICATION_ID;
    }

    @Override
    public boolean isManager(int uid) {
        return isManagerAppId(uid);
    }

    @Override
    public boolean hasRuntimePermission(int uid, int pid) {
        try {
            return ActivityManagerApis.checkPermission(ServerConstants.PERMISSION, pid, uid)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable tr) {
            LOGGER.w(tr, "checkCallingPermission");
            return false;
        }
    }

    @Nullable
    @Override
    public Grant storedGrant(int uid) {
        ShizukuConfig.PackageEntry entry = configManager.find(uid);
        return entry == null ? null : PermissionFlags.grantOf(entry.flags);
    }

    @Override
    public void exit() {
        LOGGER.i("exit");
        // An exit somebody asked for is not a hang, and the monitor would otherwise be free to
        // report one in the moment between this call and the process going away.
        ServerWatchdog.stop();
        System.exit(0);
    }

    @Override
    public void onAttached(@NonNull Client client) {
        ServerLog.mark("attached: " + client.getPackageName());
        if (!client.getPackageName().equals(MANAGER_APPLICATION_ID)) {
            return;
        }
        // Granted to itself so a fresh install can switch wireless debugging on without
        // anyone at a computer. The compat layer says whether the platform was reached at
        // all: a signature it could not match is not the same thing as a platform that
        // refused, and either way this must not pass in silence.
        if (!Android17Compat.grantRuntimePermission(MANAGER_APPLICATION_ID,
                WRITE_SECURE_SETTINGS, Uids.userId(client.getId().getUid()))) {
            LOGGER.w("could not grant WRITE_SECURE_SETTINGS to the manager");
        }
    }

    @Override
    public void showPermissionConfirmation(@NonNull Client client, int requestCode) {
        int callingUid = client.getId().getUid();
        int callingPid = client.getId().getPid();
        int userId = Uids.userId(callingUid);
        ApplicationInfo ai = Android17Compat.getApplicationInfo(client.getPackageName(), 0, userId);
        if (ai == null) {
            return;
        }

        PackageInfo pi = Android17Compat.getPackageInfo(MANAGER_APPLICATION_ID, 0, userId);
        UserInfo userInfo = UserManagerApis.getUserInfo(userId);
        boolean isWorkProfileUser = "android.os.usertype.profile.MANAGED".equals(userInfo.userType);
        if (pi == null && !isWorkProfileUser) {
            LOGGER.w("Manager not found in non work profile user %d. Revoke permission", userId);
            client.dispatchPermissionResult(requestCode, Grant.Denied);
            return;
        }

        // Both halves of this have to name the manager the way it is installed now: the package
        // and the action the manifest declares under it. A hidden copy is a rename of both.
        Intent intent = new Intent(ServerConstants.requestPermissionAction(MANAGER_APPLICATION_ID))
                .setPackage(MANAGER_APPLICATION_ID)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                .putExtra("uid", callingUid)
                .putExtra("pid", callingPid)
                .putExtra("requestCode", requestCode)
                .putExtra("applicationInfo", ai);
        ActivityManagerApis.startActivityNoThrow(intent, null, isWorkProfileUser ? 0 : userId);
    }

    @Override
    public void onPermanentDecision(int uid, @NonNull List<String> packages, @NonNull Grant grant) {
        configManager.update(uid, packages, PermissionFlags.MASK_PERMISSION, PermissionFlags.flagsOf(grant));
        if (grant != Grant.Allowed) {
            return;
        }
        int userId = Uids.userId(uid);
        for (String packageName : packagesRequestingPermission(uid)) {
            // The answer is reported rather than assumed: a permission that was asked for
            // and never changed has to say so, or the app that asked is told it worked.
            if (!Android17Compat.grantRuntimePermission(packageName, PERMISSION, userId)) {
                LOGGER.w("could not grant %s to %s", PERMISSION, packageName);
            }
        }
    }

    @Override
    public int getFlagsForUid(int uid, int mask) {
        ShizukuConfig.PackageEntry entry = configManager.find(uid);
        if (entry != null) {
            return entry.flags & mask;
        }

        if ((mask & PermissionFlags.MASK_PERMISSION) != 0 && !packagesRequestingPermission(uid).isEmpty()) {
            try {
                if (Android17Compat.checkPermission(PERMISSION, uid) == PackageManager.PERMISSION_GRANTED) {
                    return PermissionFlags.ALLOWED;
                }
            } catch (Throwable tr) {
                LOGGER.w(tr, "getFlagsForUid");
            }
        }
        return 0;
    }

    @Override
    public void updateFlagsForUid(int uid, int mask, int value) {
        List<String> packages = Collections.emptyList();

        if ((mask & PermissionFlags.MASK_PERMISSION) != 0) {
            boolean allowed = PermissionFlags.grantOf(value) == Grant.Allowed;
            int userId = Uids.userId(uid);

            for (Client client : clients.ofUid(uid)) {
                clients.setAllowed(client.getId(), allowed);
                if (!allowed) {
                    ActivityManagerApis.forceStopPackageNoThrow(client.getPackageName(), userId);
                    onPermissionRevoked(client.getPackageName());
                }
            }

            // The record has to name the packages it covers: the app list and the start-up
            // clean-up both read that list, and a record left empty takes a granted app off the
            // list until the next server start.
            packages = packagesRequestingPermission(uid);
            for (String packageName : packages) {
                // Answered rather than assumed: a grant this could not make leaves the record
                // saying allowed while the platform never heard about it, which is a permission
                // that is there until the next restart and gone after it, with nothing said
                // either way.
                if (allowed) {
                    if (!Android17Compat.grantRuntimePermission(packageName, PERMISSION, userId)) {
                        LOGGER.w("could not grant %s to %s", PERMISSION, packageName);
                    }
                } else if (!Android17Compat.revokeRuntimePermission(packageName, PERMISSION, userId)) {
                    LOGGER.w("could not revoke %s from %s", PERMISSION, packageName);
                }

                // TODO kill user service using
            }
        }

        configManager.update(uid, packages, mask, value);
    }

    private void onPermissionRevoked(String packageName) {
        // TODO add runtime permission listener
        server.getUserServices().removeForPackage(packageName);
    }

    private ParcelableListSlice<PackageInfo> getApplications(int userId) {
        Collection<Integer> users = userId == -1
                ? UsersCompat.getUserIdsNoThrow()
                : Collections.singletonList(userId);

        List<PackageInfo> list = new ArrayList<>();
        for (int user : users) {
            for (PackageInfo pi : InstalledPackagesCompat.getInstalledPackagesNoThrow(PackageManager.GET_META_DATA | PackageManager.GET_PERMISSIONS, user)) {
                if (isListedApplication(pi)) {
                    list.add(pi);
                }
            }
        }
        return new ParcelableListSlice<>(list);
    }

    /**
     * Whether [getApplications] lists [pi]: a package other than the manager that has a record naming it, or that is
     * a client.
     *
     * A record that does not name this package says nothing about it rather than "no": the record written when the
     * manager grants an app is keyed by UID and names the packages it covers separately, so a record that names none
     * of them must not drop every app of that UID from the list. What decides for an unnamed package is whether it
     * is a client at all.
     */
    private boolean isListedApplication(PackageInfo pi) {
        if (Objects.equals(MANAGER_APPLICATION_ID, pi.packageName) || pi.applicationInfo == null) {
            return false;
        }

        ShizukuConfig.PackageEntry entry = configManager.find(pi.applicationInfo.uid);
        boolean recorded = entry != null
                && (entry.packages == null || entry.packages.contains(pi.packageName))
                && (entry.flags & PermissionFlags.MASK_PERMISSION) != 0;

        boolean client = pi.applicationInfo.metaData != null
                && pi.applicationInfo.metaData.getBoolean("moe.shizuku.client.V3_SUPPORT", false)
                && requestsPermission(pi);

        return recorded || client;
    }

    /**
     * The processes the manager may show under an app. These are the processes that actually
     * attached to the service, not every process the package happens to have running.
     */
    private ParcelableListSlice<Bundle> getClientProcesses(int[] uids) {
        List<Bundle> list = new ArrayList<>();
        for (int uid : uids) {
            for (Client client : clients.ofUid(uid)) {
                Bundle process = new Bundle();
                process.putInt(ServerConstants.KEY_CLIENT_PROCESS_UID, client.getId().getUid());
                process.putInt(ServerConstants.KEY_CLIENT_PROCESS_PID, client.getId().getPid());
                process.putString(ServerConstants.KEY_CLIENT_PROCESS_PACKAGE, client.getPackageName());
                process.putBoolean(ServerConstants.KEY_CLIENT_PROCESS_ALLOWED, client.getAllowed());
                list.add(process);
            }
        }
        return new ParcelableListSlice<>(list);
    }

    /** Stops one attached client process. The app itself is not force-stopped. */
    private boolean stopClientProcess(int uid, int pid) {
        Client client = clients.find(uid, pid);
        if (client == null || pid == Process.myPid()) return false;

        try {
            Process.killProcess(pid);
            return true;
        } catch (Throwable tr) {
            LOGGER.w(tr, "Could not stop client process %d for uid %d", pid, uid);
            return false;
        }
    }

    @Override
    public boolean onTransact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags) {
        if (code == ServerConstants.BINDER_TRANSACTION_getApplications) {
            data.enforceInterface(Protocol.DESCRIPTOR);
            int userId = data.readInt();
            // The installed apps and what each may do are the manager's to know.
            ParcelableListSlice<PackageInfo> result = isManagerAppId(Binder.getCallingUid())
                    ? getApplications(userId)
                    : new ParcelableListSlice<>(new ArrayList<>());
            reply.writeNoException();
            result.writeToParcel(reply, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            return true;
        }
        if (code == ServerConstants.BINDER_TRANSACTION_getClientProcesses) {
            data.enforceInterface(Protocol.DESCRIPTOR);
            int count = data.readInt();
            int[] uids = new int[count];
            data.readIntArray(uids);
            ParcelableListSlice<Bundle> result = isManagerAppId(Binder.getCallingUid())
                    ? getClientProcesses(uids)
                    : new ParcelableListSlice<>(new ArrayList<>());
            reply.writeNoException();
            result.writeToParcel(reply, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            return true;
        }
        if (code == ServerConstants.BINDER_TRANSACTION_stopClientProcess) {
            data.enforceInterface(Protocol.DESCRIPTOR);
            int uid = data.readInt();
            int pid = data.readInt();
            boolean stopped = isManagerAppId(Binder.getCallingUid())
                    && stopClientProcess(uid, pid);
            reply.writeNoException();
            reply.writeInt(stopped ? 1 : 0);
            return true;
        }
        return false;
    }

    private void sendBinderToClient() {
        // The packages the config manager already listed, when it did: listing them is the slow part
        // of this, and it was done a few milliseconds ago for the same flags.
        Map<Integer, List<PackageInfo>> snapshot = configManager.takeInstalledSnapshot();
        Collection<Integer> users = snapshot != null && !snapshot.isEmpty()
                ? snapshot.keySet()
                : UsersCompat.getUserIdsNoThrow();
        for (int userId : users) {
            sendBinderToClient(server, userId, snapshot != null ? snapshot.get(userId) : null);
        }
    }

    /**
     * @param listed the packages of the user, when they are already at hand; null or empty lists
     *     them again (an empty one is as likely an unreadable list as an empty phone).
     */
    private static void sendBinderToClient(Binder binder, int userId, @Nullable List<PackageInfo> listed) {
        try {
            List<PackageInfo> all = listed != null && !listed.isEmpty()
                    ? listed
                    : InstalledPackagesCompat.getInstalledPackagesNoThrow(
                            PackageManager.GET_PERMISSIONS, userId);

            LOGGER.i("sending binders");
            all.stream()
                    .filter(ShizukuService::requestsPermission)
                    .parallel()
                    .forEach(pi -> sendBinderToUserApp(binder, pi.packageName, userId));
            LOGGER.i("sent binders");
        } catch (Throwable tr) {
            LOGGER.e(tr, "exception when call getInstalledPackages");
        }
    }

    private void sendBinderToManager() {
        for (int userId : UsersCompat.getUserIdsNoThrow()) {
            sendBinderToManager(server, userId);
        }
    }

    static void sendBinderToManager(Binder binder, int userId) {
        ServerLog.mark("handing the binder to " + MANAGER_APPLICATION_ID + " in user " + userId);
        boolean success = sendBinderToUserApp(binder, MANAGER_APPLICATION_ID, userId);
        ServerLog.mark(success
                ? "the manager took the binder"
                : "the manager did not take the binder: retrying, which force stops it first");
        if (success) {
            return;
        }
        // Nothing to retry in a user the manager is not installed in, and the retry force
        // stops it: on a device with a work profile that is a force stop, on every start,
        // of an app that was never in that user. Only the missing app is skipped, which
        // is exactly the case where the retry could not have worked anyway.
        if (!managerMayBeInstalled(userId)) {
            ServerLog.mark("not retrying in user " + userId + ": the manager is not installed there");
            return;
        }

        // For unknown reason, sometimes this could happens
        // Kill Shizuku app and try again could work
        try {
            LOGGER.e("kill %s in user %d and try again", MANAGER_APPLICATION_ID, userId);
            ActivityManagerApis.forceStopPackageNoThrow(MANAGER_APPLICATION_ID, userId);
            try {
                Thread.sleep(MANAGER_RESTART_WAIT_MS);
            } catch (InterruptedException ignored) {
                // Only a shorter wait before the retry.
            }
            LOGGER.e(sendBinderToUserApp(binder, MANAGER_APPLICATION_ID, userId)
                    ? "retry succeeded"
                    : "retry failed");
        } catch (Throwable tr) {
            LOGGER.e(tr, "retry failed");
        }
    }

    /** Whether the manager is installed in [userId], or could not be ruled out. */
    private static boolean managerMayBeInstalled(int userId) {
        try {
            return Android17Compat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, userId) != null;
        } catch (Throwable tr) {
            // Not certain it is absent, so keep the retry rather than skip a user that
            // needs it.
            return true;
        }
    }

    static boolean sendBinderToUserApp(Binder binder, String packageName, int userId) {
        try {
            DeviceIdleControllerApis.addPowerSaveTempWhitelistApp(packageName, POWER_SAVE_WHITELIST_MS, userId,
                    REASON_SHELL, "shell");
        } catch (Throwable tr) {
            LOGGER.e(tr, "Failed to add %d:%s to power save temp whitelist", userId, packageName);
        }

        String name = packageName + ".shizuku";
        IContentProvider provider = null;

        /*
         When we pass IBinder through binder (and really crossed process), the receive side (here is system_server process)
         will always get a new instance of android.os.BinderProxy.

         In the implementation of getContentProviderExternal and removeContentProviderExternal, received
         IBinder is used as the key of a HashMap. But hashCode() is not implemented by BinderProxy, so
         removeContentProviderExternal will never work.

         Luckily, we can pass null. When token is token, count will be used.
         */
        IBinder token = null;

        try {
            provider = ActivityManagerApis.getContentProviderExternal(name, userId, token, name);
            if (provider == null) {
                LOGGER.e("provider is null %s %d", name, userId);
                return false;
            }
            if (!provider.asBinder().pingBinder()) {
                LOGGER.e("provider is dead %s %d", name, userId);
                return false;
            }

            Bundle extra = deliveryBundle(binder);

            Bundle reply = IContentProviderCompat.call(provider, null, name, "sendBinder", null, extra);
            if (reply == null) {
                LOGGER.w("failed to send binder to user app %s in user %d", packageName, userId);
                return false;
            }
            LOGGER.i("send binder to user app %s in user %d", packageName, userId);
            return true;
        } catch (Throwable tr) {
            LOGGER.e(tr, "failed to send binder to user app %s in user %d", packageName, userId);
            return false;
        } finally {
            if (provider != null) {
                try {
                    ActivityManagerApis.removeContentProviderExternal(name, token);
                } catch (Throwable tr) {
                    LOGGER.w(tr, "removeContentProviderExternal");
                }
            }
        }
    }
}
