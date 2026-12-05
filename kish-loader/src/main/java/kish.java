import android.annotation.SuppressLint;
import android.content.pm.ApplicationInfo;
import android.os.IBinder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.lang.reflect.Method;

import dalvik.system.PathClassLoader;

/**
 * kish.dex: run by app_process as a terminal app (CLASSPATH=kish.dex app_process / kish ...). It asks the package
 * manager where the manager is installed, and runs the kish class out of that APK, so this small file stays good
 * across the manager's updates. A terminal app can find the APK no other way: it may not run pm, nor read what the
 * shell user leaves for it.
 */
public final class kish {

    private static final int PER_USER_RANGE = 100_000;

    private kish() {
    }

    public static void main(@NonNull String[] args) throws Throwable {
        String manager = System.getenv("KISH_MANAGER_ID");
        if (manager == null || manager.isEmpty()) {
            manager = moe.shizuku.kish.loader.BuildConfig.MANAGER_APPLICATION_ID;
        }
        ApplicationInfo info = applicationInfo(manager, android.system.Os.getuid() / PER_USER_RANGE);
        if (info == null) {
            System.err.println("kish: " + manager + " is not installed (set KISH_MANAGER_ID for a hidden copy)");
            System.exit(1);
        }

        System.setProperty("kish.apk", info.sourceDir);
        System.setProperty("kish.libs", info.nativeLibraryDir);
        // The boot class loader as parent, so that the manager's own kish class is found, not this one.
        ClassLoader installed = new PathClassLoader(info.sourceDir, info.nativeLibraryDir,
                ClassLoader.getSystemClassLoader().getParent());
        Thread.currentThread().setContextClassLoader(installed);
        installed.loadClass("kish").getMethod("main", String[].class).invoke(null, (Object) args);
    }

    /** IPackageManager.getApplicationInfo, whose flags are an int before Android 13 and a long since. */
    @SuppressLint("PrivateApi") // app_process runs outside an app's hidden API policy; the dex has no stubs to link.
    @Nullable
    private static ApplicationInfo applicationInfo(String packageName, int userId) throws Throwable {
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) serviceManager.getMethod("getService", String.class).invoke(null, "package");
        Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
        Object packages = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        for (Method method : packages.getClass().getMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (method.getName().equals("getApplicationInfo") && types.length == 3 && types[0] == String.class) {
                Object flags = types[1] == long.class ? (Object) 0L : (Object) 0;
                return (ApplicationInfo) method.invoke(packages, packageName, flags, userId);
            }
        }
        throw new NoSuchMethodException("IPackageManager.getApplicationInfo");
    }
}
