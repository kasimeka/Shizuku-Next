package moe.shizuku.stub;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.Nullable;

/**
 * The same forwarding, for the callers that ask by starting an activity.
 *
 * Android 16 does not deliver the broadcast an app_process caller sends to another app's receiver
 * on every OEM, which is why rish has a second request that starts the manager's activity instead.
 * That request arrives here, and this passes it on the same way and closes: the answer belongs to
 * the caller, not to a screen.
 */
@SuppressLint("Registered") // Declared in the manifest generated on device for the stub APK.
public class StubBinderRequestActivity extends Activity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String target = StubForwarding.target(this);
        if (target != null) {
            if (Log.isLoggable(StubForwarding.TAG, Log.INFO)) {
                Log.i(StubForwarding.TAG, "Passing " + getIntent().getAction() + " on to " + target);
            }
            try {
                startActivity(
                        StubForwarding.forwarded(getIntent(), target)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
            } catch (Throwable tr) {
                Log.w(StubForwarding.TAG, "Could not pass the request on to " + target, tr);
            }
        }

        finish();
    }
}
