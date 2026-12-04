import android.app.ActivityManagerNative;
import android.app.IActivityManager;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ServiceManager;
import android.system.Os;
import android.text.TextUtils;

import java.io.File;
import java.io.IOException;
import java.util.List;

import kirizuku.kish.Kish;
import kirizuku.kish.KishLibrary;
import rikka.hidden.compat.PackageManagerApis;
import rikka.shizuku.Delivery;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuPermission;
import rikka.shizuku.protocol.Grant;
import stub.dalvik.system.VMRuntimeHidden;

/**
 * kish, run out of the manager's own APK by app_process as the terminal app's uid: started by kish.dex (the
 * kish-loader module), which found the APK, or straight from the APK on the class path where pm path works (adb). It asks the manager for the server's binder, makes sure the terminal app may use it, and runs
 * the remote shell.
 */
public final class kish {

    /** How long the manager has to answer the broadcast before the activity is asked as well. */
    private static final long ACTIVITY_FALLBACK_MILLIS = 1_500;

    /** How long the manager has to answer at all. */
    private static final long ANSWER_TIMEOUT_MILLIS = 5_000;

    private static final String REQUEST_BINDER = "rikka.shizuku.intent.action.REQUEST_BINDER";
    private static final int ANSWER = 1;
    private static final int PERMISSION_REQUEST_CODE = 0;

    private static String[] args;
    private static String callingPackage;
    private static Handler handler;

    /**
     * Whether a binder has been handed over, and whether the shell has started. Only read and written on the main
     * looper, where the answer, the fallback and the binder listener all run.
     */
    private static boolean answered;
    private static boolean started;

    private kish() {
    }

    private static final Binder answer = new Binder() {

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code != ANSWER) {
                return false;
            }
            IBinder binder = data.readStrongBinder();
            if (binder == null) {
                abort("kish: the manager answered, but its server is not running");
            }
            handler.post(() -> onBinderReceived(binder));
            return true;
        }
    };

    public static void main(String[] args) {
        kish.args = args;
        callingPackage = callingPackage();
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }
        handler = new Handler(Looper.getMainLooper());

        try {
            requestBinder();
        } catch (Throwable tr) {
            tr.printStackTrace(System.err);
            abort("kish: could not ask " + managerPackage() + " for the server");
        }
        // Cleared once the shell starts or the user is asked: every step before either waits on another process.
        handler.postDelayed(() -> abort(String.format(
                "kish: %s did not answer in %d s. It may not be installed under that name (set "
                        + "KISH_MANAGER_ID for a hidden copy), or the system is holding back its "
                        + "broadcasts to it: allow both it and %s to run in the background.",
                managerPackage(), ANSWER_TIMEOUT_MILLIS / 1_000, callingPackage)), ANSWER_TIMEOUT_MILLIS);
        Looper.loop();
    }

    /** The terminal app this runs as: the uid's only package, or the one KISH_APPLICATION_ID names. */
    private static String callingPackage() {
        List<String> packages = PackageManagerApis.getPackagesForUidNoThrow(Os.getuid());
        if (packages.isEmpty()) {
            abort("kish: uid " + Os.getuid() + " is no app's; run kish from a terminal app");
        }
        if (packages.size() == 1) {
            return packages.get(0);
        }
        String named = firstNonEmpty(System.getenv("KISH_APPLICATION_ID"), System.getenv("RISH_APPLICATION_ID"));
        if (named == null || !packages.contains(named)) {
            abort("kish: uid " + Os.getuid() + " has several packages " + packages
                    + "; set KISH_APPLICATION_ID to the terminal app's");
        }
        return named;
    }

    /**
     * The manager to ask: KISH_MANAGER_ID (or rish's MANAGER_APPLICATION_ID), else the package whose APK this runs
     * from (its /data/app/.../<package>-<suffix>/base.apk folder), which a hidden copy is renamed to as well.
     */
    private static String managerPackage() {
        String named = firstNonEmpty(System.getenv("KISH_MANAGER_ID"), System.getenv("MANAGER_APPLICATION_ID"));
        if (!TextUtils.isEmpty(named)) {
            return named;
        }
        String folder = apk().getParentFile().getName();
        int dash = folder.indexOf('-');
        return dash > 0 ? folder.substring(0, dash) : folder;
    }

    /** The installed APK: as kish.dex found it, or the one on the class path, with any links resolved. */
    private static File apk() {
        String found = System.getProperty("kish.apk");
        File first = found != null
                ? new File(found)
                : new File(System.getProperty("java.class.path", "").split(File.pathSeparator, 2)[0]);
        try {
            return first.getCanonicalFile();
        } catch (IOException e) {
            return first;
        }
    }

    private static void requestBinder() throws Exception {
        Bundle data = new Bundle();
        data.putBinder("binder", answer);
        Intent intent = new Intent(REQUEST_BINDER)
                .setPackage(managerPackage())
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .putExtra("data", data);

        IBinder amBinder = ServiceManager.getService("activity");
        IActivityManager am = Build.VERSION.SDK_INT >= 26
                ? IActivityManager.Stub.asInterface(amBinder)
                : ActivityManagerNative.asInterface(amBinder);
        int userId = Os.getuid() / 100_000;

        try {
            am.broadcastIntent(null, intent, null, null, 0, null, null,
                    null, -1, null, true, false, 0);
        } catch (Throwable e) {
            // Android 8.0 and 8.1 refuse a broadcast from a process with no package; the
            // activity takes the same request.
            if ((Build.VERSION.SDK_INT != Build.VERSION_CODES.O && Build.VERSION.SDK_INT != Build.VERSION_CODES.O_MR1)
                    || !"Calling application did not provide package name".equals(e.getMessage())) {
                throw e;
            }
            startActivity(am, intent, userId);
            return;
        }

        // Some OEMs' Android 16 drop a broadcast from app_process to another app without a word;
        // the manager's activity answers the same request when the broadcast went unanswered.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            handler.postDelayed(() -> {
                if (!answered) {
                    startActivity(am, intent, userId);
                }
            }, ACTIVITY_FALLBACK_MILLIS);
        }
    }

    private static void startActivity(IActivityManager am, Intent request, int userId) {
        try {
            Intent activity = new Intent(request)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            am.startActivityAsUser(null, callingPackage, activity, null, null, null,
                    0, 0, null, null, userId);
        } catch (Throwable tr) {
            tr.printStackTrace(System.err);
        }
    }

    private static void onBinderReceived(IBinder binder) {
        // The broadcast and the fallback can both be answered when the first is merely slow:
        // the first answer is the one that counts, or the shell would start twice.
        if (answered) {
            return;
        }
        answered = true;

        try {
            String found = System.getProperty("kish.libs");
            File libraries = found != null
                    ? new File(found)
                    : new File(apk().getParentFile(), "lib/" + VMRuntimeHidden.getRuntime().vmInstructionSet());
            KishLibrary.load(libraries.getPath());
        } catch (Throwable tr) {
            tr.printStackTrace(System.err);
            abort("kish: could not load libkish from " + apk().getParent());
        }

        // Added before the attach: the server answers it on another thread, and an answer that came between the
        // two would be missed.
        Shizuku.addBinderReceivedListener(() -> withPermission(() -> startShell(binder)), Delivery.FutureOnly, handler);
        Shizuku.onBinderReceived(binder, callingPackage);
    }

    /** On the main looper; the shell runs on a thread of its own, since the server's answers come here. */
    private static void startShell(IBinder binder) {
        if (started) {
            return;
        }
        started = true;
        handler.removeCallbacksAndMessages(null);
        new Thread(() -> {
            try {
                System.exit(Kish.run(args, binder));
            } catch (Throwable tr) {
                tr.printStackTrace(System.err);
                abort("kish: the shell failed");
            }
        }, "kish").start();
    }

    private static void withPermission(Runnable granted) {
        if (ShizukuPermission.check() == Grant.Allowed) {
            granted.run();
        } else if (ShizukuPermission.shouldShowRationale()) {
            abort("kish: " + callingPackage + " was denied; allow it in the manager's app list");
        } else {
            // The user answers in their own time: the timeout is for the processes, not for them.
            handler.removeCallbacksAndMessages(null);
            ShizukuPermission.addResultListener((requestCode, grant) -> {
                if (grant == Grant.Allowed) {
                    granted.run();
                } else {
                    abort("kish: permission denied");
                }
            }, handler);
            ShizukuPermission.request(PERMISSION_REQUEST_CODE);
        }
    }

    private static String firstNonEmpty(String first, String second) {
        return !TextUtils.isEmpty(first) ? first : (!TextUtils.isEmpty(second) ? second : null);
    }

    private static void abort(String message) {
        System.err.println(message);
        System.err.flush();
        System.exit(1);
    }
}
