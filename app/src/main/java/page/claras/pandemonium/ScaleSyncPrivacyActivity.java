package page.claras.pandemonium;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

/** Display-only Health Connect permission rationale. */
public final class ScaleSyncPrivacyActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        new AlertDialog.Builder(this)
            .setTitle(R.string.life_scale_sync_title)
            .setMessage(R.string.life_scale_sync_privacy)
            .setPositiveButton(android.R.string.ok, (dialog, button) -> finish())
            .setOnCancelListener(dialog -> finish())
            .show();
    }
}
