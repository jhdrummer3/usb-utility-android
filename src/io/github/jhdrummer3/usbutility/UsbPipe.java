package io.github.jhdrummer3.usbutility;

import android.hardware.usb.*;
import android.os.Build;
import java.io.IOException;

/** A real USB drive plugged into the phone. */
class UsbPipe implements Pipe {
    private static final int TIMEOUT = 30000;
    private final UsbDeviceConnection con;
    private final UsbInterface face;
    private UsbEndpoint in, out;

    /** The mass storage part of a USB device, or null if it is not a drive. */
    static UsbInterface find(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getInterfaceClass() == 8 && f.getInterfaceSubclass() == 6 && f.getInterfaceProtocol() == 0x50) return f;
        }
        return null;
    }

    /** Take the drive over from Android and find out its size. */
    static Opened open(UsbManager m, UsbDevice d) throws IOException {
        UsbInterface f = find(d);
        UsbDeviceConnection c = f == null ? null : m.openDevice(d);
        if (c == null) throw new IOException("The USB drive could not be opened. Unplug it, plug it in again, and try again.");
        try {
            UsbPipe p = new UsbPipe(c, f);
            byte[] max = new byte[1];
            int luns = c.controlTransfer(0xA1, 0xFE, 0, f.getId(), max, 1, 2000) == 1 ? (max[0] & 15) + 1 : 1;
            Disk found = null;
            IOException why = null;
            for (int lun = 0; lun < luns; lun++) {
                Disk k = new Disk(p, lun);
                try { k.open(); } catch (IOException e) { why = e; continue; }
                if (found != null) throw new IOException("This reader holds more than one card. Leave only the one you want to erase.");
                found = k;
            }
            if (found == null) throw why;
            return new Opened(c, f, found);
        } catch (IOException e) {
            c.close();
            throw e;
        }
    }

    static class Opened {
        private final UsbDeviceConnection con;
        private final UsbInterface face;
        final Disk disk;
        Opened(UsbDeviceConnection c, UsbInterface f, Disk d) { con = c; face = f; disk = d; }
        void close() { con.releaseInterface(face); con.close(); }
    }

    private UsbPipe(UsbDeviceConnection c, UsbInterface f) throws IOException {
        con = c;
        face = f;
        for (int i = 0; i < f.getEndpointCount(); i++) {
            UsbEndpoint e = f.getEndpoint(i);
            if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (e.getDirection() == UsbConstants.USB_DIR_IN) in = e; else out = e;
        }
        if (in == null || out == null || !c.claimInterface(f, true))
            throw new IOException("Android would not let go of the USB drive. Unplug it, plug it in again, and try again.");
        c.setInterface(f);
    }

    private static int limit(int n) { return Build.VERSION.SDK_INT >= 28 ? n : Math.min(n, 16384); }
    @Override public int out(byte[] b, int off, int len) { return con.bulkTransfer(out, b, off, limit(len), TIMEOUT); }
    @Override public int in(byte[] b, int off, int len) { return con.bulkTransfer(in, b, off, limit(len), TIMEOUT); }
    @Override public void clearHalt(boolean i) { con.controlTransfer(2, 1, 0, (i ? in : out).getAddress(), null, 0, 5000); }
    @Override public void reset() {
        con.controlTransfer(0x21, 0xFF, 0, face.getId(), null, 0, 5000);
        clearHalt(true);
        clearHalt(false);
    }
}
