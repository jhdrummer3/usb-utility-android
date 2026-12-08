package io.github.jhdrummer3.usbutility;

import java.io.*;
import java.util.*;

/** Runs the jobs on a pretend USB drive kept in a file. Arguments: folder for the drive files. */
public class CoreTest {
    /** A pretend drive that checks every command, and can misbehave on purpose. */
    static class Fake implements Pipe {
        final RandomAccessFile f; final long blocks; final int bs;
        byte[] cbw; byte[] reply; int rpos; long pos; int left; boolean writing, stallIn;
        int status, key, asc, residue;
        boolean protectedDisk, gone, corrupt; int attention = 1, failEvery = 0, stallEvery = 0, n = 0; boolean skip;
        Fake(File file, long size, int bs) throws IOException { f = new RandomAccessFile(file, "rw"); f.setLength(size); this.bs = bs; blocks = size / bs; }
        void need(boolean b, String m) { if (!b) throw new AssertionError(m); }
        public int out(byte[] b, int off, int len) {
            if (gone) return -1;
            try {
                if (writing) {
                    if (skip) { writing = false; return -1; }
                    need(len <= left, "too much data");
                    f.seek(pos);
                    if (corrupt) { b = b.clone(); b[off + 5] ^= 1; corrupt = false; }
                    f.write(b, off, len); pos += len; left -= len; if (left == 0) writing = false; residue = left;
                    return len;
                }
                need(cbw == null && len == 31 && Disk.le(b, off) == 0x43425355, "bad command block");
                n++;
                if (failEvery > 0 && n % failEvery == 0) return -1;
                cbw = Arrays.copyOfRange(b, off, off + 31);
                int dl = Disk.le(cbw, 8), op = cbw[15] & 255; status = 0; residue = 0; reply = null; rpos = 0; skip = false;
                if (attention > 0 && op == 0) { attention--; key = 6; asc = 0x28; status = 1; return 31; }
                switch (op) {
                    case 0x12: reply = new byte[36]; reply[1] = (byte) 0x80; System.arraycopy("FAKE    TEST STICK      ".getBytes(), 0, reply, 8, 24); break;
                    case 0x25: reply = new byte[8]; Disk.putBe(reply, 0, 4, blocks - 1); Disk.putBe(reply, 4, 4, bs); break;
                    case 3: reply = new byte[18]; reply[2] = (byte) key; reply[12] = (byte) asc; break;
                    case 0x28: case 0x2A: {
                        long lba = Disk.be(cbw, 17, 4); int c = (int) Disk.be(cbw, 22, 2);
                        need(lba + c <= blocks, "past end"); need(c * bs == dl, "length mismatch"); pos = lba * bs;
                        if (op == 0x2A && protectedDisk) { status = 1; key = 7; asc = 0x27; writing = skip = true; residue = dl; break; }
                        if (stallEvery > 0 && n % stallEvery == 0) { status = 1; key = 11; asc = 0; residue = dl; if (op == 0x2A) writing = skip = true; else stallIn = true; break; }
                        if (op == 0x2A) { writing = true; left = dl; } else { reply = new byte[dl]; f.seek(pos); f.readFully(reply); }
                        break; }
                    case 0x35: status = 1; key = 5; asc = 0x20; break;
                    case 0: break;
                    default: need(false, "unknown command " + op);
                }
                return 31;
            } catch (IOException e) { throw new RuntimeException(e); }
        }
        public int in(byte[] b, int off, int len) {
            if (gone) return -1;
            if (stallIn) { stallIn = false; return -1; }
            if (reply != null) { int k = Math.min(len, reply.length - rpos); System.arraycopy(reply, rpos, b, off, k); rpos += k; if (rpos == reply.length) reply = null; return k; }
            need(len == 13 && cbw != null, "unexpected status read");
            Disk.putLe(b, off, 4, 0x53425355); System.arraycopy(cbw, 4, b, off + 4, 4); Disk.putLe(b, off + 8, 4, residue); b[off + 12] = (byte) status; cbw = null;
            return 13;
        }
        public void clearHalt(boolean in) { }
        public void reset() { cbw = null; reply = null; writing = false; stallIn = false; }
    }
    static class Prog implements Jobs.Progress {
        long last; String lastWhat = ""; long stopAt = Long.MAX_VALUE;
        public void at(String w, long d, long t) { if (!w.equals(lastWhat)) { last = 0; lastWhat = w; } if (d < last || d > t) throw new AssertionError("progress"); last = d; }
        public boolean cancelled() { return last >= stopAt; }
    }
    static File dir; static int count = 0;
    static File file(String s) { return new File(dir, s); }
    static void ok(boolean b, String m) { if (!b) throw new AssertionError("FAIL " + m); count++; System.out.println("ok   " + m); }
    static String error(Callable c) { try { c.call(); return "no error"; } catch (IOException e) { return String.valueOf(e.getClass().getSimpleName() + " " + e.getMessage()); } }
    interface Callable { void call() throws IOException; }
    static Disk open(Fake f) throws IOException { Disk d = new Disk(f, 0); d.open(); return d; }
    static byte[] image(int n) { byte[] b = new byte[n]; new Random(7).nextBytes(b); return b; }
    static boolean same(Fake f, byte[] img) throws IOException { byte[] b = new byte[img.length]; f.f.seek(0); f.f.readFully(b); return Arrays.equals(b, img); }

    public static void main(String[] a) throws Exception {
        dir = new File(a[0]);
        long MB = 1 << 20;
        for (int bs : new int[]{512, 4096}) for (int n : new int[]{1000, 512 * 240 * 8, 5_000_123}) {
            Fake f = new Fake(file("w"), 20 * MB, bs); f.f.seek(20 * MB - 600); f.f.write(1);
            byte[] img = image(n); Disk d = open(f);
            ok(d.size() == 20 * MB && d.removable && d.name.equals("FAKE TEST STICK"), "drive recognised " + bs);
            Jobs.write(d, new ByteArrayInputStream(img), n, true, new Prog());
            ok(same(f, img), "image written, " + n + " bytes"); f.f.seek(20 * MB - 600); ok(f.f.read() == 0, "end of drive cleared");
        }
        byte[] img = image(6_000_000);
        Fake f = new Fake(file("w"), 20 * MB, 512); Disk d = open(f); f.failEvery = 7; f.stallEvery = 5; final Disk d1 = d;
        Jobs.write(d, new ByteArrayInputStream(img), img.length, true, new Prog()); ok(same(f, img), "errors on the way are retried");
        Fake g = new Fake(file("w"), 20 * MB, 512); Disk dg = open(g); g.corrupt = true;
        // the first write is the clearing of the end, so damage a later one
        g.corrupt = false; InputStream bad = new ByteArrayInputStream(img) { public synchronized int read(byte[] b, int o, int l) { g.corrupt = true; return super.read(b, o, l); } };
        ok(error(() -> Jobs.write(dg, bad, img.length, true, new Prog())).contains("check failed"), "damage is noticed");
        Fake h = new Fake(file("w"), 20 * MB, 512); Disk dh = open(h); h.protectedDisk = true;
        ok(error(() -> Jobs.write(dh, new ByteArrayInputStream(img), img.length, true, new Prog())).contains("write-protected"), "write protection");
        h.protectedDisk = false; h.gone = true;
        ok(error(() -> Jobs.write(dh, new ByteArrayInputStream(img), img.length, true, new Prog())).contains("stopped answering"), "unplugged");
        Disk di = open(new Fake(file("w"), 4 * MB, 512));
        ok(error(() -> Jobs.write(di, new ByteArrayInputStream(img), img.length, true, new Prog())).contains("bigger"), "too big");
        Disk dj = open(new Fake(file("w"), 20 * MB, 512));
        ok(error(() -> Jobs.write(dj, new ByteArrayInputStream(img), img.length + 10, true, new Prog())).contains("too early"), "short file");
        Prog c = new Prog(); c.stopAt = 1;
        ok(error(() -> Jobs.write(dj, new ByteArrayInputStream(img), img.length, true, c)).startsWith("Cancelled"), "cancel");
        byte[] iso = new byte[65536]; System.arraycopy("CD001".getBytes(), 0, iso, 32769, 5);
        ok(Jobs.problem("win.iso", 9, iso, 65536).contains("Windows"), "Windows ISO refused");
        iso[510] = 0x55; iso[511] = (byte) 0xAA; ok(Jobs.problem("sona.iso", 9, iso, 65536) == null, "Linux ISO accepted");
        ok(Jobs.problem("a.xz", 9, new byte[]{(byte) 0xFD, '7', 'z', 'X', 'Z', 0}, 6).contains("compressed"), "compressed refused");
        ok(Jobs.problem("a.txt", 9, "hello".getBytes(), 5) != null, "other files refused");
        ok(Jobs.problem("a.iso", -1, iso, 65536) != null, "unknown size refused");
        for (long mb : new long[]{64, 250, 1000, 8000, 14900, 29800, 119000}) {
            File x = file("fat" + mb); x.delete();
            Fake r = new Fake(x, mb * MB + 512 * 77, 512); r.f.write(image(3_000_000));
            Jobs.restore(open(r), new Prog()); r.f.close(); ok(true, "restored " + mb + " MB");
        }
        System.out.println(count + " checks passed.");
    }
}
