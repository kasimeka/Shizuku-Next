package moe.shizuku.starter.util;

import android.content.AttributionSource;
import android.content.IContentProvider;
import android.os.Build;
import android.os.Bundle;
import android.os.RemoteException;
import android.system.Os;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class IContentProviderCompat {

    private IContentProviderCompat() {
    }

    @Nullable
    public static Bundle call(@NonNull IContentProvider provider, @Nullable String callingPkg, @Nullable String authority, @Nullable String method, @Nullable String arg, @Nullable Bundle extras) throws RemoteException {
        String attributionTag = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return provider.call((new AttributionSource.Builder(Os.getuid())).setPackageName(callingPkg).build(), authority, method, arg, extras);
            } catch (LinkageError e) {
                return provider.call(callingPkg, attributionTag, authority, method, arg, extras);
            }
        }
        return provider.call(callingPkg, attributionTag, authority, method, arg, extras);
    }
}
