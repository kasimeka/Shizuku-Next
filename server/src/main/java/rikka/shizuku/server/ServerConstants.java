package rikka.shizuku.server;

import androidx.annotation.NonNull;

public final class ServerConstants {

    public static final int MANAGER_APP_NOT_FOUND = 50;

    public static final String PERMISSION = "moe.shizuku.manager.permission.API_V23";

    /** Where the server links the manager's starter, so a start over USB is adb shell /data/local/tmp/kirizuku. */
    public static final String STARTER_LINK = "/data/local/tmp/kirizuku";

    /**
     * The action the manager's permission prompt answers, as [managerPackage] is installed.
     *
     * Not the package the manager was *built* with, which is the same string only while the app runs
     * under its original name. Stealth mode renames the package, and the manifest rewrite covers the
     * activity's action along with everything else - so a hidden copy declares its own name +
     * ".intent.action.REQUEST_PERMISSION", and an intent with the original spelling would reach
     * nobody: the app asking for permission would be left waiting with no prompt to answer it.
     *
     * The server knows the manager's package as it is now - it reads it off the APK it was started
     * from, see [ShizukuService.MANAGER_APPLICATION_ID] - so the request is built from that.
     */
    @NonNull
    public static String requestPermissionAction(@NonNull String managerPackage) {
        return managerPackage + ".intent.action.REQUEST_PERMISSION";
    }

    public static final int BINDER_TRANSACTION_getApplications = 10001;
    public static final int BINDER_TRANSACTION_getClientProcesses = 10002;
    public static final int BINDER_TRANSACTION_stopClientProcess = 10003;

    public static final String KEY_CLIENT_PROCESS_UID = "client_process_uid";
    public static final String KEY_CLIENT_PROCESS_PID = "client_process_pid";
    public static final String KEY_CLIENT_PROCESS_PACKAGE = "client_process_package";
    public static final String KEY_CLIENT_PROCESS_ALLOWED = "client_process_allowed";

    private ServerConstants() {
    }
}
