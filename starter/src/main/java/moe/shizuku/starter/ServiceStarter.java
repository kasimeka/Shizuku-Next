package moe.shizuku.starter;

import android.content.IContentProvider;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

import moe.shizuku.starter.util.IContentProviderCompat;
import rikka.hidden.compat.ActivityManagerApis;
import rikka.shizuku.protocol.BundlesKt;
import rikka.shizuku.protocol.UserServiceAttach;
import rikka.shizuku.protocol.UserServiceHandover;
import rikka.shizuku.server.UserServiceDebug;
import rikka.shizuku.server.UserServiceLaunch;
import rikka.shizuku.server.UserServiceProcess;
import rikka.shizuku.starter.BuildConfig;

public final class ServiceStarter {

    private static final String TAG = "ShizukuServiceStarter";

    /** How many times to look for the manager's provider before giving up on the start. */
    private static final int PROVIDER_ATTEMPTS = 5;
    private static final long PROVIDER_RETRY_DELAY_MS = 200L;

    /** How long to wait after force stopping the manager before asking for its provider again. */
    private static final long MANAGER_RESTART_WAIT_MS = 1000;

    /** The user the manager's provider is asked for in. */
    private static final int USER_ID = 0;

    private static final String DEBUG_ARGS = "-Xcompiler-option --debuggable"
            + " -XjdwpProvider:adbconnection"
            + " -XjdwpOptions:suspend=n,server=y";

    // DeathRecipient will automatically be unlinked when all references to the
    // binder is dropped, so we hold the reference here.
    @SuppressWarnings("FieldCanBeLocal")
    private static IBinder shizukuBinder;

    private static String managerPackageName = BuildConfig.MANAGER_APPLICATION_ID;

    private ServiceStarter() {
    }

    /**
     * The shell command that starts a user service's process in the background: this class's main, from the manager's
     * APK, with the launch's arguments. Every part that comes from a client is quoted.
     */
    @NonNull
    public static String commandForUserService(@NonNull String appProcess, @NonNull String managerApkPath,
                                               @NonNull String managerPackageName, @NonNull UserServiceLaunch launch) {
        boolean debug = launch.getDebug() == UserServiceDebug.Debuggable;
        return "(CLASSPATH=" + UserServiceLaunch.shellQuote(managerApkPath)
                + " " + appProcess + (debug ? " " + DEBUG_ARGS : "") + " /system/bin"
                + " --nice-name=" + UserServiceLaunch.shellQuote(launch.getProcessName())
                + " moe.shizuku.starter.ServiceStarter"
                + " --manager=" + UserServiceLaunch.shellQuote(managerPackageName)
                + " " + launch.shellArguments() + ")&";
    }

    // app_process starts no main looper, and prepareMainLooper is the only way to make one.
    @SuppressWarnings("deprecation")
    public static void main(@NonNull String[] args) {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }

        for (String arg : args) {
            if (arg.startsWith("--manager=")) {
                managerPackageName = arg.substring("--manager=".length());
            }
        }

        UserServiceLaunch launch = UserServiceLaunch.parse(args);
        UserServiceProcess.Started started = launch == null ? null : UserServiceProcess.start(launch);
        if (started == null) {
            System.exit(1);
            return;
        }

        if (!sendBinder(started.getService(), launch.getToken(), true)) {
            System.exit(1);
        }

        Looper.loop();
        System.exit(0);
    }

    private static boolean sendBinder(IBinder binder, String token, boolean retry) {
        String name = managerPackageName + ".shizuku";
        IContentProvider provider = null;

        try {
            // A null provider usually means the manager has not published it yet rather
            // than that it is gone: the app is started by the same broadcast that starts
            // this process, so the two race. Give it a few tries instead of failing a
            // start that would have worked a moment later (upstream RikkaApps/Shizuku
            // pull 1220).
            for (int attempt = 1; attempt <= PROVIDER_ATTEMPTS && provider == null; attempt++) {
                provider = ActivityManagerApis.getContentProviderExternal(name, USER_ID, null, name);
                if (provider == null) {
                    Log.w(TAG, String.format("provider is null %s %d, attempt %d", name, USER_ID, attempt));
                    Thread.sleep(PROVIDER_RETRY_DELAY_MS);
                }
            }
            if (provider == null) {
                Log.e(TAG, String.format("provider is null %s %d", name, USER_ID));
                return false;
            }
            if (!provider.asBinder().pingBinder()) {
                Log.e(TAG, String.format("provider is dead %s %d", name, USER_ID));

                if (retry) {
                    // For unknown reason, sometimes this could happens
                    // Kill Shizuku app and try again could work
                    ActivityManagerApis.forceStopPackageNoThrow(managerPackageName, USER_ID);
                    Log.e(TAG, String.format("kill %s in user %d and try again", managerPackageName, USER_ID));
                    Thread.sleep(MANAGER_RESTART_WAIT_MS);
                    return sendBinder(binder, token, false);
                }
                return false;
            }

            if (!retry) {
                Log.e(TAG, "retry works");
            }

            Bundle extra = new UserServiceHandover(binder, new UserServiceAttach(token)).toBundle();

            Bundle reply = IContentProviderCompat.call(provider, null, name, "sendUserService", null, extra);
            if (reply == null) {
                return false;
            }

            if (Log.isLoggable(TAG, Log.INFO)) {
                Log.i(TAG, String.format("send binder to %s in user %d", managerPackageName, USER_ID));
            }
            IBinder server = BundlesKt.deliveredBinder(reply);
            if (server == null || !server.pingBinder()) {
                Log.w(TAG, "server binder not received");
                return false;
            }

            shizukuBinder = server;
            shizukuBinder.linkToDeath(() -> {
                Log.i(TAG, "exiting...");
                System.exit(0);
            }, 0);
            return true;
        } catch (Throwable tr) {
            Log.e(TAG, String.format("failed send binder to %s in user %d", managerPackageName, USER_ID), tr);
            return false;
        } finally {
            if (provider != null) {
                try {
                    ActivityManagerApis.removeContentProviderExternal(name, null);
                } catch (Throwable tr) {
                    Log.w(TAG, "removeContentProviderExternal", tr);
                }
            }
        }
    }
}
