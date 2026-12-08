package io.github.jhdrummer3.usbutility;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Random;

/** The long jobs: write an image, check it, and restore a drive. */
class Jobs {
    interface Progress {
        void at(String what, long done, long total);
        boolean cancelled();
    }
    static class Cancelled extends IOException { }

    private static final int BUF = Disk.MAX * 8;
    private static final int MB = 1 << 20;

    /** Why this image can't be written, or null if it is fine. head = its first 64 KB or so. */
    static String problem(String name, long size, byte[] head, int n) {
        if (size <= 0) return "I can't tell how big this file is. Save it on the phone first, then choose it again.";
        if (is(head, n, 0, 0x1F, 0x8B) || is(head, n, 0, 0xFD, '7', 'z', 'X', 'Z') || is(head, n, 0, 'P', 'K', 3, 4)
                || is(head, n, 0, 'B', 'Z', 'h') || is(head, n, 0, 0x28, 0xB5, 0x2F, 0xFD) || is(head, n, 0, '7', 'z', 0xBC, 0xAF))
            return "This file is compressed. Unpack it first, then choose the ISO or IMG file inside.";
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".dmg"))
            return "Apple DMG files need USB Utility on a computer.";
        boolean disc = is(head, n, 32769, 'C', 'D', '0', '0', '1') || is(head, n, 32769, 'B', 'E', 'A', '0', '1');
        if (disc && !is(head, n, 510, 0x55, 0xAA))
            return "This ISO can't be copied straight to a USB drive, so it would not start a computer. "
                 + "Windows installers are like this. Use USB Utility on a computer for this one.";
        if (!disc && !is(head, n, 510, 0x55, 0xAA) && !is(head, n, 512, 'E', 'F', 'I', ' ', 'P', 'A', 'R', 'T'))
            return "This does not look like an ISO or IMG disk image.";
        return null;
    }

    private static boolean is(byte[] b, int n, int at, int... want) {
        if (at + want.length > n) return false;
        for (int i = 0; i < want.length; i++) if ((b[at + i] & 255) != want[i]) return false;
        return true;
    }

    static void write(Disk d, InputStream in, long size, boolean verify, Progress p) throws IOException {
        if (size > d.size()) throw new IOException("The image is bigger than the USB drive.");
        int bs = d.blockSize;
        long padded = (size + bs - 1) / bs * bs;
        // Old partition tables are also kept at the very end of a drive.
        zero(d, Math.max(padded / bs, d.blocks - MB / bs), d.blocks, null, p);
        MessageDigest sum = sha();
        byte[] b = new byte[BUF];
        long done = 0;
        while (done < size) {
            check(p);
            int want = (int) Math.min(BUF, size - done), n = 0;
            while (n < want) {
                int r = in.read(b, n, want - n);
                if (r < 0) throw new IOException("The image file ended too early. It may not have finished downloading.");
                n += r;
            }
            int full = (n + bs - 1) / bs * bs;
            Arrays.fill(b, n, full, (byte) 0);
            sum.update(b, 0, full);
            d.write(done / bs, b, 0, full);
            done += n;
            p.at("Writing", done, size);
        }
        d.sync();
        if (!verify) return;
        byte[] wanted = sum.digest();
        sum.reset();
        for (long at = 0; at < padded; ) {
            check(p);
            int n = (int) Math.min(BUF, padded - at);
            d.read(at / bs, b, 0, n);
            sum.update(b, 0, n);
            at += n;
            p.at("Checking", at, padded);
        }
        if (!Arrays.equals(wanted, sum.digest()))
            throw new IOException("The check failed. What is on the USB drive does not match the image. The drive may be bad.");
    }

    /** Make the drive one empty FAT32 drive, as if new. */
    static void restore(Disk d, Progress p) throws IOException {
        if (d.blockSize != 512) throw new IOException("This drive uses large sectors. Restore it on a computer.");
        if (d.size() < 64L * MB) throw new IOException("This drive is too small to restore.");
        if (d.blocks > 0xFFFFFFFFL) throw new IOException("Drives over 2 terabytes can't be restored here.");
        final long start = 2048;
        long total = (d.blocks - start) / 2048 * 2048, mb = total / 2048;
        int spc = mb <= 260 ? 1 : mb <= 8192 ? 8 : mb <= 16384 ? 16 : mb <= 32768 ? 32 : 64;
        long fat = ((total / spc + 2) * 4 + 511) / 512;
        long reserved = 32 + (2048 - (32 + 2 * fat) % 2048) % 2048;
        long data = reserved + 2 * fat, clusters = (total - data) / spc;
        // Empty the start (old tables), the file tables with the first folder, and the end.
        zero(d, 0, start + data + spc, "Restoring", p);
        zero(d, d.blocks - 2048, d.blocks, null, p);

        Random r = new Random();
        byte[] s = new byte[512];
        s[0] = (byte) 0xEB; s[1] = 0x58; s[2] = (byte) 0x90;
        text(s, 3, "MSWIN4.1");
        Disk.putLe(s, 11, 2, 512);
        s[13] = (byte) spc;
        Disk.putLe(s, 14, 2, reserved);
        s[16] = 2;
        s[21] = (byte) 0xF8;
        Disk.putLe(s, 24, 2, 63);
        Disk.putLe(s, 26, 2, 255);
        Disk.putLe(s, 28, 4, start);
        Disk.putLe(s, 32, 4, total);
        Disk.putLe(s, 36, 4, fat);
        Disk.putLe(s, 44, 4, 2);
        Disk.putLe(s, 48, 2, 1);
        Disk.putLe(s, 50, 2, 6);
        s[64] = (byte) 0x80;
        s[66] = 0x29;
        Disk.putLe(s, 67, 4, r.nextInt());
        text(s, 71, "USB DRIVE  ");
        text(s, 82, "FAT32   ");
        s[510] = 0x55; s[511] = (byte) 0xAA;
        d.write(start, s, 0, 512);
        d.write(start + 6, s, 0, 512);
        byte[] boot = s.clone();

        s = new byte[512];
        text(s, 0, "RRaA");
        text(s, 484, "rrAa");
        Disk.putLe(s, 488, 4, clusters - 1);
        Disk.putLe(s, 492, 4, 3);
        s[510] = 0x55; s[511] = (byte) 0xAA;
        d.write(start + 1, s, 0, 512);
        d.write(start + 7, s, 0, 512);

        s = new byte[512];
        Disk.putLe(s, 0, 4, 0x0FFFFFF8);
        Disk.putLe(s, 4, 4, 0x0FFFFFFF);
        Disk.putLe(s, 8, 4, 0x0FFFFFFF);
        d.write(start + reserved, s, 0, 512);
        d.write(start + reserved + fat, s, 0, 512);

        s = new byte[512];
        text(s, 0, "USB DRIVE  ");
        s[11] = 8;
        d.write(start + data, s, 0, 512);

        // The partition table goes last, so a half-done restore is never taken for a good one.
        s = new byte[512];
        Disk.putLe(s, 440, 4, r.nextInt());
        s[447] = (byte) 0xFE; s[448] = s[449] = (byte) 0xFF;
        s[450] = 0x0C;
        s[451] = (byte) 0xFE; s[452] = s[453] = (byte) 0xFF;
        Disk.putLe(s, 454, 4, start);
        Disk.putLe(s, 458, 4, total);
        s[510] = 0x55; s[511] = (byte) 0xAA;
        d.write(0, s, 0, 512);
        d.sync();
        byte[] back = new byte[512];
        d.read(0, back, 0, 512);
        boolean ok = Arrays.equals(s, back);
        d.read(start, back, 0, 512);
        if (!ok || !Arrays.equals(boot, back)) throw new IOException("The USB drive did not keep what was written. It may be bad.");
    }

    private static void zero(Disk d, long from, long to, String what, Progress p) throws IOException {
        byte[] b = new byte[BUF];
        for (long at = from; at < to; ) {
            check(p);
            int n = (int) Math.min(BUF / d.blockSize, to - at);
            d.write(at, b, 0, n * d.blockSize);
            at += n;
            if (what != null) p.at(what, at - from, to - from);
        }
    }

    private static void check(Progress p) throws Cancelled { if (p.cancelled()) throw new Cancelled(); }
    private static void text(byte[] b, int at, String s) {
        byte[] t = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(t, 0, b, at, t.length);
    }
    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new RuntimeException(e); }
    }
}
