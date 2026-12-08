package io.github.jhdrummer3.usbutility;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A USB drive: SCSI commands over the USB "bulk-only" mass storage protocol. */
class Disk {
    /** 240 sectors, the most that every stick accepts in one go (Linux uses the same). */
    static final int MAX = 240 * 512;

    /** The drive itself said no. key and asc say why. */
    static class Refused extends IOException {
        final int key, asc;
        Refused(int key, int asc) {
            super(key == 7 ? "This USB drive is write-protected. If it has a lock switch, slide it."
                : asc == 0x3A ? "There is no card or disk in this drive."
                : key == 3 ? "The USB drive has a damaged spot. It may be worn out."
                : "The USB drive reported an error (code " + key + ", " + asc + ").");
            this.key = key;
            this.asc = asc;
        }
    }

    private final Pipe pipe;
    private final int lun;
    private int tag = 1;
    long blocks;
    int blockSize;
    boolean removable;
    String name = "";

    Disk(Pipe pipe, int lun) {
        this.pipe = pipe;
        this.lun = lun;
    }

    long size() { return blocks * blockSize; }

    /** Ask the drive what it is and how big it is. */
    void open() throws IOException {
        byte[] d = new byte[36];
        // The very first command may fail while the drive settles down.
        IOException last = null;
        for (int i = 0; ; i++) {
            try { command(new byte[]{0x12, 0, 0, 0, 36, 0}, true, d, 0, 36, 5); break; }
            catch (IOException e) { last = e; if (i == 2) throw last; pause(300); }
        }
        if ((d[0] & 0x1F) != 0) throw new IOException("This is not a drive that can be written.");
        removable = (d[1] & 0x80) != 0;
        name = new String(d, 8, 24, StandardCharsets.US_ASCII).replaceAll("[^ -~]", " ").replaceAll(" +", " ").trim();
        for (int i = 0; ; i++) {
            try { command(new byte[6], true, null, 0, 0, 0); break; }
            catch (Refused e) { if (e.asc == 0x3A || i == 15) throw e; pause(300); }
        }
        byte[] c = new byte[8];
        command(new byte[]{0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0}, true, c, 0, 8, 8);
        long lastBlock = be(c, 0, 4);
        blockSize = (int) be(c, 4, 4);
        if (lastBlock == 0xFFFFFFFFL) {
            byte[] e = new byte[32], cdb = new byte[16];
            cdb[0] = (byte) 0x9E; cdb[1] = 0x10; cdb[13] = 32;
            command(cdb, true, e, 0, 32, 12);
            lastBlock = be(e, 0, 8);
            blockSize = (int) be(e, 8, 4);
        }
        blocks = lastBlock + 1;
        if (blocks < 2 || (blockSize != 512 && blockSize != 1024 && blockSize != 2048 && blockSize != 4096))
            throw new IOException("The USB drive gave a size that makes no sense.");
    }

    void read(long block, byte[] b, int off, int len) throws IOException { transfer(true, block, b, off, len); }
    void write(long block, byte[] b, int off, int len) throws IOException { transfer(false, block, b, off, len); }

    /** Make the drive store everything it still holds in memory. */
    void sync() throws IOException {
        try { command(new byte[]{0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0}, true, null, 0, 0, 0); }
        catch (Refused e) { if (e.key != 5) throw e; } // 5: it does not know this command, so it holds nothing
    }

    private void transfer(boolean in, long block, byte[] b, int off, int len) throws IOException {
        if (len % blockSize != 0 || block < 0 || block + len / blockSize > blocks)
            throw new IOException("Tried to go past the end of the drive.");
        while (len > 0) {
            int n = Math.min(len, MAX), count = n / blockSize;
            byte[] cdb;
            if (block + count <= 0xFFFFFFFFL) {
                cdb = new byte[10];
                cdb[0] = (byte) (in ? 0x28 : 0x2A);
                putBe(cdb, 2, 4, block);
                putBe(cdb, 7, 2, count);
            } else {
                cdb = new byte[16];
                cdb[0] = (byte) (in ? 0x88 : 0x8A);
                putBe(cdb, 2, 8, block);
                putBe(cdb, 10, 4, count);
            }
            for (int attempt = 0; ; attempt++) {
                try { command(cdb, in, b, off, n, n); break; }
                catch (Refused e) { if (e.key == 7 || e.asc == 0x3A || attempt == 3) throw e; pause(200); }
                catch (IOException e) { if (attempt == 3) throw e; pause(500); }
            }
            block += count; off += n; len -= n;
        }
    }

    /** Send one command. need = how many data bytes must really be moved. */
    private void command(byte[] cdb, boolean in, byte[] b, int off, int len, int need) throws IOException {
        int status = raw(cdb, in, b, off, len, need);
        if (status == 0) return;
        byte[] s = new byte[18];
        if (raw(new byte[]{3, 0, 0, 0, 18, 0}, true, s, 0, 18, 14) != 0) throw lost();
        throw new Refused(s[2] & 15, s[12] & 255);
    }

    private static IOException lost() {
        return new IOException("The USB drive stopped answering. It may have been unplugged.");
    }

    private int raw(byte[] cdb, boolean in, byte[] b, int off, int len, int need) throws IOException {
        byte[] cbw = new byte[31];
        int t = tag++;
        putLe(cbw, 0, 4, 0x43425355);
        putLe(cbw, 4, 4, t);
        putLe(cbw, 8, 4, len);
        cbw[12] = (byte) (in ? 0x80 : 0);
        cbw[13] = (byte) lun;
        cbw[14] = (byte) cdb.length;
        System.arraycopy(cdb, 0, cbw, 15, cdb.length);
        if (pipe.out(cbw, 0, 31) != 31) { pipe.reset(); throw lost(); }
        int moved = 0;
        while (moved < len) {
            int want = len - moved;
            int n = in ? pipe.in(b, off + moved, want) : pipe.out(b, off + moved, want);
            if (n < 0) { pipe.clearHalt(in); break; }
            moved += n;
            if (n < want && (n == 0 || n % 512 != 0)) break;
        }
        byte[] csw = new byte[13];
        int n = pipe.in(csw, 0, 13);
        if (n < 0) { pipe.clearHalt(true); n = pipe.in(csw, 0, 13); }
        if (n != 13 || le(csw, 0) != 0x53425355 || le(csw, 4) != t || csw[12] > 1 || csw[12] < 0) {
            pipe.reset();
            throw lost();
        }
        if (csw[12] == 0 && (moved < need || len - le(csw, 8) < need))
            throw new IOException("The USB drive did not take all the data.");
        return csw[12];
    }

    static void pause(int ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IOException("Stopped."); }
    }

    static long be(byte[] b, int at, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) v = v << 8 | (b[at + i] & 255);
        return v;
    }
    static void putBe(byte[] b, int at, int n, long v) {
        for (int i = n - 1; i >= 0; i--) { b[at + i] = (byte) v; v >>= 8; }
    }
    static int le(byte[] b, int at) {
        return (b[at] & 255) | (b[at + 1] & 255) << 8 | (b[at + 2] & 255) << 16 | (b[at + 3] & 255) << 24;
    }
    static void putLe(byte[] b, int at, int n, long v) {
        for (int i = 0; i < n; i++) { b[at + i] = (byte) v; v >>= 8; }
    }
}
