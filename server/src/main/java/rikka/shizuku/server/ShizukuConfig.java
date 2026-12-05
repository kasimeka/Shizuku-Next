package rikka.shizuku.server;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import rikka.shizuku.protocol.Grant;
import rikka.shizuku.protocol.PermissionFlags;

import java.util.ArrayList;
import java.util.List;

public class ShizukuConfig {

    public static final int LATEST_VERSION = 2;

    @SerializedName("version")
    public int version = LATEST_VERSION;

    /** Null only as Gson reads a file without it; [ShizukuConfigManager] fills it in on load. */
    @Nullable
    @SerializedName("packages")
    public List<PackageEntry> packages = new ArrayList<>();

    public static class PackageEntry {

        @SerializedName("uid")
        public final int uid;

        @SerializedName("flags")
        public int flags;

        /** Null only as Gson reads an entry without it; [ShizukuConfigManager] fills it in on load. */
        @Nullable
        @SerializedName("packages")
        public List<String> packages;

        public PackageEntry(int uid, int flags) {
            this.uid = uid;
            this.flags = flags;
            this.packages = new ArrayList<>();
        }

        public boolean isAllowed() {
            return PermissionFlags.grantOf(flags) == Grant.Allowed;
        }
    }
}
