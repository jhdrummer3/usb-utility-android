package io.github.jhdrummer3.usbutility;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.util.*;

/** The one screen of USB Utility. */
public class MainActivity extends Activity {
    private static final String PERMIT = "io.github.jhdrummer3.usbutility.PERMIT";
    private UsbManager usb;
    private TextView status, detail, imageText, driveText;
    private ProgressBar bar;
    private Button choose, write, restore, cancel, help;
    private CheckBox verify;
    private Uri image;
    private String imageName = "";
    private long imageSize;
    private boolean wantWrite, opening;
    private String shownMessage = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        usb = (UsbManager) getSystemService(USB_SERVICE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);
        status = text(col, 20);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // the text below says the same
        col.addView(bar, new LinearLayout.LayoutParams(-1, dp(32)));
        detail = text(col, 18);
        cancel = button(col, "Cancel", v -> askCancel());
        imageText = text(col, 18);
        choose = button(col, "Choose image file", v -> pick());
        driveText = text(col, 18);
        verify = new CheckBox(this);
        verify.setText("Check the USB drive after writing");
        verify.setTextSize(18);
        verify.setMinHeight(dp(56));
        verify.setChecked(true);
        col.addView(verify);
        write = button(col, "Write image to USB drive", v -> begin(true));
        restore = button(col, "Restore USB drive to empty", v -> begin(false));
        help = button(col, "Help", v -> help());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        setContentView(scroll);
        if (saved != null && saved.getParcelable("image") != null) setImage((Uri) saved.getParcelable("image"));

        IntentFilter f = new IntentFilter(PERMIT);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(events, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(events, f);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        if (WorkService.message.isEmpty()) WorkService.message = "Welcome. Choose an image file, plug in a USB drive, then choose Write.";
        refresh();
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putParcelable("image", image); }
    @Override protected void onResume() { super.onResume(); WorkService.changed = this::refresh; refresh(); }
    @Override protected void onPause() { super.onPause(); WorkService.changed = null; }
    @Override protected void onDestroy() { super.onDestroy(); unregisterReceiver(events); }

    // ------------------------------------------------------------ the screen
    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density); }
    private TextView text(LinearLayout col, int sp) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setPadding(0, dp(8), 0, dp(8));
        col.addView(t);
        return t;
    }
    private Button button(LinearLayout col, String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setMinHeight(dp(56));
        b.setOnClickListener(l);
        col.addView(b);
        return b;
    }

    private void say(String s) { WorkService.message = s; refresh(); }

    private void refresh() {
        boolean busy = WorkService.busy;
        if (!WorkService.message.equals(shownMessage)) status.setText(shownMessage = WorkService.message);
        show(detail, busy);
        show(bar, busy);
        show(cancel, busy);
        for (View v : new View[]{imageText, choose, driveText, verify, write, restore}) show(v, !busy);
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (!detail.getText().toString().equals(WorkService.detail)) detail.setText(WorkService.detail);
            bar.setProgress(WorkService.percent);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            imageText.setText(image == null ? "Image: none chosen." : "Image: " + imageName + ", " + size(imageSize) + ".");
            List<UsbDevice> all = drives();
            StringBuilder s = new StringBuilder();
            for (UsbDevice d : all) s.append(s.length() > 0 ? ", " : "").append(name(d));
            driveText.setText(!getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST) ? "This phone can't use USB drives."
                : all.isEmpty() ? "USB drive: none plugged in." : "USB drive: " + s + ".");
        }
    }
    private static void show(View v, boolean on) {
        int want = on ? View.VISIBLE : View.GONE;
        if (v.getVisibility() != want) v.setVisibility(want);
    }

    static String size(long n) {
        if (n >= 1000000000L) return String.format(Locale.US, "%.1f gigabytes", n / 1e9);
        return Math.max(1, n / 1000000) + " megabytes";
    }
    private static String name(UsbDevice d) {
        String s = ((d.getManufacturerName() == null ? "" : d.getManufacturerName().trim()) + " "
                  + (d.getProductName() == null ? "" : d.getProductName().trim())).trim();
        return s.isEmpty() ? "unnamed drive" : s;
    }
    private List<UsbDevice> drives() {
        List<UsbDevice> l = new ArrayList<>();
        for (UsbDevice d : usb.getDeviceList().values()) if (UsbPipe.find(d) != null) l.add(d);
        return l;
    }

    // ------------------------------------------------------------ the image
    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, 1); } catch (ActivityNotFoundException e) { say("This phone has no file picker."); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == 1 && result == RESULT_OK && data != null && data.getData() != null) {
            try { getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException e) { /* this file can only be used now, which is enough */ }
            setImage(data.getData());
        }
    }

    private void setImage(Uri u) {
        image = null;
        say("Looking at the file.");
        new Thread(() -> {
            String n = "image", bad;
            long sz = -1;
            try {
                try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int a = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), b = c.getColumnIndex(OpenableColumns.SIZE);
                        if (a >= 0 && !c.isNull(a)) n = c.getString(a);
                        if (b >= 0 && !c.isNull(b)) sz = c.getLong(b);
                    }
                }
                byte[] head = new byte[65536];
                int got = 0;
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    for (int r; got < head.length && (r = in.read(head, got, head.length - got)) > 0; ) got += r;
                }
                bad = Jobs.problem(n, sz, head, got);
            } catch (Exception e) {
                bad = "That file could not be opened.";
            }
            final String name = n, problem = bad;
            final long size = sz;
            runOnUiThread(() -> {
                if (problem != null) { say(problem); return; }
                image = u;
                imageName = name;
                imageSize = size;
                say("Chosen: " + name + ", " + size(size) + ".");
            });
        }).start();
    }

    // ------------------------------------------------------------ the drive
    private void begin(boolean writing) {
        if (WorkService.busy || opening) return;
        if (writing && image == null) { say("Choose an image file first."); return; }
        List<UsbDevice> all = drives();
        if (all.isEmpty()) { say("No USB drive found. Plug one in, then try again."); return; }
        wantWrite = writing;
        if (all.size() == 1) { permit(all.get(0)); return; }
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = name(all.get(i));
        new AlertDialog.Builder(this).setTitle("Which USB drive?")
            .setItems(names, (d, i) -> permit(all.get(i))).setNegativeButton("Cancel", null).show();
    }

    private void permit(UsbDevice d) {
        if (usb.hasPermission(d)) { open(d); return; }
        // Android fills in the answer, so this must be mutable; it only goes to this app.
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usb.requestPermission(d, PendingIntent.getBroadcast(this, 0, new Intent(PERMIT).setPackage(getPackageName()), flags));
    }

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (PERMIT.equals(i.getAction())) {
                if (d == null) return;
                if (usb.hasPermission(d)) open(d);
                else say("Android needs your permission to use the USB drive. Nothing was changed.");
            } else if (d != null && UsbPipe.find(d) != null && !WorkService.busy) {
                say(UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction()) ? "USB drive plugged in: " + name(d) + "." : "USB drive unplugged.");
            }
        }
    };

    private void open(UsbDevice d) {
        if (opening || WorkService.busy) return;
        opening = true;
        say("Looking at the USB drive.");
        new Thread(() -> {
            try {
                UsbPipe.Opened o = UsbPipe.open(usb, d);
                runOnUiThread(() -> { opening = false; confirm(d, o); });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> { opening = false; say(e.getMessage() == null ? "The USB drive could not be opened." : e.getMessage()); });
            }
        }).start();
    }

    private void confirm(UsbDevice dev, UsbPipe.Opened o) {
        if (isFinishing() || isDestroyed()) { o.close(); return; }
        Disk k = o.disk;
        if (wantWrite && imageSize > k.size()) {
            o.close();
            say("The image is " + size(imageSize) + ", but the USB drive only holds " + size(k.size()) + ". Use a bigger one.");
            return;
        }
        String s = "Everything on this USB drive will be erased for good.\n\nDrive: " + name(dev) + ", " + size(k.size()) + ".\n"
            + (wantWrite ? "Image: " + imageName + ", " + size(imageSize) + "." : "It will become one empty drive in the FAT32 format.");
        if (!k.removable || k.size() > 300000000000L)
            s += "\n\nCareful: this looks like a big external disk, not a stick. Make sure it is the right one.";
        new AlertDialog.Builder(this).setTitle(wantWrite ? "Erase and write?" : "Erase and restore?").setMessage(s)
            .setPositiveButton(wantWrite ? "Erase and write" : "Erase and restore", (d, w) -> start(o))
            .setNegativeButton("Cancel", (d, w) -> giveUp(o))
            .setOnCancelListener(d -> giveUp(o)).show();
    }

    private void giveUp(UsbPipe.Opened o) {
        o.close();
        say("Nothing was changed. To use the drive in other apps, unplug it and plug it in again.");
    }

    private void start(UsbPipe.Opened o) {
        WorkService.Job j = new WorkService.Job();
        j.drive = o;
        if (wantWrite) { j.image = image; j.size = imageSize; j.verify = verify.isChecked(); }
        WorkService.next = j;
        try { startForegroundService(new Intent(this, WorkService.class)); }
        catch (RuntimeException e) { WorkService.next = null; o.close(); say("Android would not let the job start. Nothing was changed."); }
    }

    private void askCancel() {
        new AlertDialog.Builder(this).setTitle("Stop the job?").setMessage("The USB drive will be left partly written.")
            .setPositiveButton("Stop", (d, w) -> { if (WorkService.busy) { WorkService.cancel = true; say("Stopping."); } })
            .setNegativeButton("Keep going", null).show();
    }

    private void help() {
        new AlertDialog.Builder(this).setTitle("Help").setMessage(
            "USB Utility puts an ISO or IMG disk image on a USB drive, so a computer can start from it. It can also make a used drive empty again.\n\n"
            + "To write an image: plug the USB drive into the phone, with an adapter if it needs one. Tap Choose image file and pick the file. "
            + "Tap Write image to USB drive. Android asks if this app may use the drive: choose OK. Then check the drive name and size, and tap Erase and write.\n\n"
            + "Progress is spoken every 10 percent. You can turn the screen off. Wait until you hear Finished before you unplug.\n\n"
            + "Android may say the drive was removed or has a problem. That is normal while this app uses it, and after writing an image. Do not let Android format it.\n\n"
            + "Restore USB drive to empty makes one FAT32 drive that works in phones and computers. A FAT32 drive can't hold a single file over 4 gigabytes.\n\n"
            + "Windows installer ISOs and Apple DMG files need USB Utility on a computer.").setPositiveButton("Close", null).show();
    }
}
