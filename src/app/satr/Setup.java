package app.satr;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;

/** Ways into the phone's own settings. */
final class Setup {
    private Setup() {}

    /** Is the service switched on in the phone's settings? SatrService.on says whether it is also running. */
    static boolean enabled(Context c) {
        String all = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName ours = new ComponentName(c, SatrService.class);
        for (String one : (all == null ? "" : all).split(":")) if (ours.equals(ComponentName.unflattenFromString(one))) return true;
        return false;
    }

    /** Opens the accessibility page. Some phones scroll to Sater and highlight it, others ignore these extras. */
    static void openService(Activity a) {
        String key = new ComponentName(a, SatrService.class).flattenToString();
        Bundle row = new Bundle();
        row.putString(":settings:fragment_args_key", key);
        open(a, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", key).putExtra(":settings:show_fragment_args", row));
    }

    /** On Xiaomi phones this page also has the autostart and battery switches. */
    static void openAppInfo(Activity a) {
        open(a, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null)));
    }

    static void openNotifications(Activity a) {
        open(a, new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
    }

    private static void open(Activity a, Intent i) {
        try { a.startActivity(i); } catch (ActivityNotFoundException | SecurityException e) { a.startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }
}
