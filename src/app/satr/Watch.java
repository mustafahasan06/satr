package app.satr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;

/**
 * Tells the user when Sater no longer runs: some phones stop apps on their own. Android runs this about every
 * 15 minutes, or later on a sleeping phone. After "force stop" it cannot run until Sater is opened again.
 */
public final class Watch extends JobService {
    private static final long EVERY = 15 * 60_000, TIME_TO_START = 10_000;

    static void schedule(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(1) == null)
            jobs.schedule(new JobInfo.Builder(1, new ComponentName(c, Watch.class)).setPeriodic(EVERY).setPersisted(true).build());
    }

    /** Shows or removes the message. */
    static void check(Context c, boolean running) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        Store store = new Store(c);
        if (running || !store.ready()) { m.cancel(1); store.told(false); return; }
        if (store.told()) return;
        store.told(true);
        m.createNotificationChannel(new NotificationChannel("off", c.getText(R.string.channel), NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        m.notify(1, new Notification.Builder(c, "off").setSmallIcon(R.drawable.mark).setColor(c.getColor(R.color.accent))
                .setContentTitle(c.getText(R.string.off)).setContentText(c.getText(Setup.enabled(c) ? R.string.stuck_short : R.string.off_short))
                .setContentIntent(open).setAutoCancel(true).build());
    }

    @Override public boolean onStartJob(JobParameters job) {
        new Handler(getMainLooper()).postDelayed(() -> {  // the job may have just started our process, and the service comes a little later
            check(this, SatrService.on);
            jobFinished(job, false);
        }, SatrService.on ? 0 : TIME_TO_START);
        return true;
    }

    @Override public boolean onStopJob(JobParameters job) { return false; }
}
