package app.satr;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** The settings, kept on this phone only. Text from the screen is never stored, only how many words were covered. */
final class Store {
    static final int NEW = 0, CHILD = 1, SELF = 2;
    private static final int TRIES = 5;

    private final Context context;
    private final SharedPreferences p;

    Store(Context c) {
        context = c;
        p = c.getSharedPreferences("satr", Context.MODE_PRIVATE);
    }

    int mode() { return p.getInt("mode", NEW); }

    /** The first setup is behind the user: open the home screen from now on. */
    boolean ready() { return p.getBoolean("ready", false); }

    void ready(boolean on) { p.edit().putBoolean("ready", on).apply(); }

    /** The user has opened the page with the battery settings. Whether they changed anything there cannot be read. */
    boolean battery() { return p.getBoolean("battery", false); }

    void battery(boolean seen) { p.edit().putBoolean("battery", seen).apply(); }

    boolean strict() { return p.getBoolean("strict", false); }

    void strict(boolean on) { p.edit().putBoolean("strict", on).apply(); }

    List<String> words() {
        String all = p.getString("words", "");
        return new ArrayList<>(all.isEmpty() ? List.of() : Arrays.asList(all.split("\n")));
    }

    void words(List<String> words) { p.edit().putString("words", String.join("\n", words)).apply(); }

    int coveredToday() { return p.getLong("day", 0) == LocalDate.now().toEpochDay() ? p.getInt("count", 0) : 0; }

    void covered(int more) { p.edit().putInt("count", coveredToday() + more).putLong("day", LocalDate.now().toEpochDay()).apply(); }

    // ---- The lock: a PIN for a child's phone, or a waiting time for one's own ----

    boolean locked() { return mode() == CHILD || mode() == SELF && waitMinutes() > 0; }

    /** May the settings be changed right now? */
    boolean open() { return !locked() || left("open") > 0; }

    void open(int minutes) { mark("open", minutes * 60_000L); }

    int waitMinutes() { return p.getInt("wait", 0); }

    void self(int minutes) {
        p.edit().putInt("mode", SELF).putInt("wait", minutes).remove("pin").remove("length").apply();
        stopWaiting();
    }

    void child(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        p.edit().putInt("mode", CHILD).putInt("length", pin.length()).putInt("wrong", 0)
                .putString("pin", text(salt) + ":" + text(hash(pin, salt))).apply();
    }

    int pinLength() { return p.getInt("length", 6); }

    boolean check(String pin) {
        String[] saved = p.getString("pin", ":").split(":", 2);
        boolean right = left("blocked") == 0 && MessageDigest.isEqual(hash(pin, bytes(saved[0])), bytes(saved[1]));
        int wrong = right ? 0 : p.getInt("wrong", 0) + 1;
        p.edit().putInt("wrong", wrong).commit();  // commit, so that killing the app does not give free tries
        if (wrong > 0 && wrong % TRIES == 0) mark("blocked", 30_000L << Math.min(wrong / TRIES - 1, 7));
        return right;
    }

    /** Milliseconds until the PIN can be tried again. */
    long blocked() { return left("blocked"); }

    void startWaiting() { mark("waiting", waitMinutes() * 60_000L); }

    void stopWaiting() { p.edit().remove("waiting").apply(); }

    /** Milliseconds left, 0 when the wait is over, -1 when none is running. A restart of the phone cancels it, and so does a day unused. */
    long waiting() {
        return p.getInt("waitingBoot", -1) != boot() || SystemClock.elapsedRealtime() - p.getLong("waiting", Long.MIN_VALUE / 2) > 24 * 3600_000L ? -1 : left("waiting");
    }

    /** Has the user already been told that Sater is off? Once is enough, but a restart clears all messages. */
    boolean told() { return p.getInt("told", -1) == boot(); }

    void told(boolean yes) { p.edit().putInt("told", yes ? boot() : -1).apply(); }

    /** Counts on the clock that runs since the phone was started, because the clock on the wall can be changed. */
    private void mark(String key, long ms) {
        p.edit().putLong(key, SystemClock.elapsedRealtime() + ms).putInt(key + "Boot", boot()).commit();
    }

    private long left(String key) {
        return p.getInt(key + "Boot", -1) != boot() ? 0 : Math.max(0, p.getLong(key, 0) - SystemClock.elapsedRealtime());
    }

    private int boot() { return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0); }

    private static byte[] hash(String pin, byte[] salt) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(
                    new PBEKeySpec(pin.toCharArray(), salt.length == 0 ? new byte[1] : salt, 20_000, 256)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP); }

    private static byte[] bytes(String s) { return Base64.decode(s, Base64.NO_WRAP); }
}
