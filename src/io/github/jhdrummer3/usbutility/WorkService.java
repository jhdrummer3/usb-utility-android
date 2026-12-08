package io.github.jhdrummer3.usbutility;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import java.io.InputStream;

/** Does the long job, with a notification, so it carries on when the screen goes off. */
public class WorkService extends Service {
    /** What to do next, set by the screen just before starting the service. */
    static class Job {
        UsbPipe.Opened drive;
        Uri image;      // null means restore the drive
        long size;
        boolean verify;
    }
    static Job next;
    static volatile boolean busy, cancel;
    /** The message to show and speak, the small progress text, and percent. */
    static volatile String message = "", detail = "";
    static volatile int percent;
    static volatile Runnable changed;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private NotificationManager notes;
    private PowerManager.WakeLock wake;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        final Job job = next;
        next = null;
        notes = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        notes.createNotificationChannel(new NotificationChannel("work", "Progress", NotificationManager.IMPORTANCE_LOW));
        notes.createNotificationChannel(new NotificationChannel("done", "Finished", NotificationManager.IMPORTANCE_HIGH));
        if (job == null) { if (!busy) stopSelf(); return START_NOT_STICKY; }
        busy = true;
        cancel = false;
        percent = 0;
        detail = "";
        say(job.image == null ? "Restoring the USB drive. Do not unplug it." : "Writing. Do not unplug the USB drive.");
        try {
            startForeground(1, note("work", message, true));
        } catch (RuntimeException e) {
            job.drive.close();
            busy = false;
            say("Android would not let the job start. Nothing was changed on the USB drive.");
            stopSelf();
            return START_NOT_STICKY;
        }
        wake = ((PowerManager) getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "usbutility:job");
        wake.acquire(12 * 3600 * 1000L);
        new Thread(() -> finish(run(job))).start();
        return START_NOT_STICKY;
    }

    private String run(Job job) {
        Meter meter = new Meter();
        try {
            if (job.image == null) {
                Jobs.restore(job.drive.disk, meter);
                return "Finished. The USB drive is empty and ready to use. You can unplug it now.";
            }
            try (InputStream in = getContentResolver().openInputStream(job.image)) {
                if (in == null) return "Failed. The image file could not be opened. Nothing was changed on the USB drive.";
                Jobs.write(job.drive.disk, in, job.size, job.verify, meter);
            }
            return job.verify ? "Finished. The image was written and checked, and it is correct. You can unplug the USB drive now."
                              : "Finished. The image was written. You can unplug the USB drive now.";
        } catch (Jobs.Cancelled e) {
            return "Cancelled. The USB drive is only partly written, so it can't be used yet. Write it again or restore it.";
        } catch (Throwable e) {
            String why = e.getMessage() == null ? e.toString() : e.getMessage();
            return "Failed. " + why + (meter.started ? " The USB drive is only partly written." : "");
        } finally {
            job.drive.close();
        }
    }

    private void finish(String result) {
        ui.post(() -> {
            busy = false;
            detail = "";
            say(result);
            stopForeground(STOP_FOREGROUND_REMOVE);
            notes.notify(2, note("done", result, false));
            if (wake.isHeld()) wake.release();
            stopSelf();
        });
    }

    private void say(String s) {
        message = s;
        Runnable r = changed;
        if (r != null) ui.post(r);
    }

    private Notification note(String channel, String text, boolean going) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("USB Utility").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setOngoing(going).setAutoCancel(!going);
        if (going) b.setProgress(100, percent, false);
        return b.build();
    }

    /** Turns progress into words: the screen every second, speech every 10 percent. */
    private class Meter implements Jobs.Progress {
        boolean started;
        private String phase = "";
        private long begin, shown;
        private int spoken;

        @Override public boolean cancelled() { return cancel; }

        @Override public void at(String what, long done, long total) {
            started = true;
            long now = SystemClock.elapsedRealtime();
            boolean fresh = !what.equals(phase);
            if (fresh) { phase = what; begin = now; spoken = 0; }
            int pc = (int) (done * 100 / total);
            if (!fresh && now - shown < 1000 && pc / 10 == spoken) return;
            shown = now;
            percent = pc;
            long ms = now - begin;
            String left = "";
            if (ms > 5000 && done < total) {
                long s = (long) ((double) ms * (total - done) / done / 1000);
                left = s < 60 ? " Less than a minute left." : " About " + (s + 30) / 60 + ((s + 30) / 60 == 1 ? " minute left." : " minutes left.");
            }
            detail = what + ", " + pc + " percent, " + MainActivity.size(done) + " of " + MainActivity.size(total) + ".";
            if (pc / 10 != spoken && pc < 100) {
                spoken = pc / 10;
                say(what + ", " + spoken * 10 + " percent." + left);
            } else if (fresh && what.equals("Checking")) say("Writing is done. Checking now. Do not unplug.");
            else { Runnable r = changed; if (r != null) ui.post(r); }
            notes.notify(1, note("work", message, true));
        }
    }
}
