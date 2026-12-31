// PURPLE EDIT: runs the printing code against pretend printers. The build stops if any of these fail.
package app.dickprint;
import java.io.*;
import java.util.*;
public class T {
    static int bad = 0;
    static class Log implements Say { List<String> s = new ArrayList<>(); String cancelAt = ""; volatile boolean c; public synchronized void step(String a, int v) { if (s.isEmpty() || !s.get(s.size() - 1).equals(a)) s.add(a); if (a.equals(cancelAt)) c = true; } public boolean cancelled() { return c; } }
    static byte[] rnd(int n) { byte[] b = new byte[n]; new Random(n).nextBytes(b); return b; }
    static byte[] h(int... v) { byte[] b = new byte[v.length]; for (int i = 0; i < b.length; i++) b[i] = (byte) v[i]; return b; }
    static void be(byte[] b, int at, int v) { for (int i = 0; i < 4; i++) b[at + i] = (byte) (v >> 24 - 8 * i); }

    /** The older kind, following the recorded sessions, sending its answers in awkward pieces. */
    static class Old extends Thread {
        final PipedInputStream phoneIn = new PipedInputStream(65536), in = new PipedInputStream(65536); final PipedOutputStream out = new PipedOutputStream(), phoneOut = new PipedOutputStream();
        final int mode; byte[] img; String wrong = ""; int alive;
        Old(int m) throws IOException { mode = m; out.connect(phoneIn); phoneOut.connect(in); setDaemon(true); start(); }
        void say(byte[]... p) throws Exception { for (byte[] b : p) for (int i = 0; i < b.length; i += 5) { out.write(b, i, Math.min(5, b.length - i)); out.flush(); } }
        byte[] take(int n) throws IOException { byte[] b = new byte[n]; new DataInputStream(in).readFully(b); return b; }
        byte[] next() throws Exception { while (true) { byte[] b = take(8); if (b[0] == 3) { alive++; say(h(4, 1, 2, 0xf7, 0, 0, 0, 1, 15)); continue; } return b; } }
        void want(byte[] got, int... v) { if (!Arrays.equals(got, h(v))) wrong += " " + Arrays.toString(got); }
        public void run() { try {
            if (mode == 1) return;
            say(h(0x64, 0, 0, 0, 0, 0, 0, 0)); want(next(), 0x64, 1, 0, 0, 0, 0, 0, 0);
            byte[] info = new byte[40]; info[0] = 2; info[1] = 6; info[2] = 4; info[3] = 0x34; info[7] = 32;
            say(info); want(next(), 2, 1, 3, 0, 0, 0, 0, 0);
            say(h(4, 1, 2, 0xf7, 0, 0, 0, 1, 14));
            want(next(), 5, 1, 0, 0, 0, 0, 0, 8); byte[] b = take(8); img = new byte[new DataInputStream(new ByteArrayInputStream(b)).readInt()];
            if (mode == 2) { out.close(); return; }
            say(h(1, 5, 1, 0, 0, 0, 0, 0)); want(next(), 7, 0, 0, 0, 0, 0, 0, 0);
            // two questions at once, the way the real one sometimes asks
            List<int[]> ask = new ArrayList<>(); for (int o = 0; o < img.length; o += 0x8000) ask.add(new int[] { o, Math.min(0x8000, img.length - o) });
            for (int i = 0; i < ask.size(); i += 2) {
                for (int k = i; k < Math.min(i + 2, ask.size()); k++) { byte[] q = new byte[16]; q[0] = 8; q[1] = 7; q[2] = (byte) k; q[7] = 8; be(q, 8, ask.get(k)[0]); be(q, 12, ask.get(k)[1]); say(q); }
                for (int k = i; k < Math.min(i + 2, ask.size()); k++) { int o = ask.get(k)[0], n = ask.get(k)[1]; byte[] w = new byte[8]; w[0] = 9; w[1] = 7; w[2] = (byte) k; be(w, 4, n); byte[] g = next(); if (!Arrays.equals(g, w)) wrong += " data " + Arrays.toString(g); System.arraycopy(take(n), 0, img, o, n); }
            }
            for (int p : new int[] { 255, 5, 6, -1, 0, 1, 2, 3 }) {
                if (p == -1) { if (mode == 3) { say(h(4, 4, 20, 0, 0, 0, 0, 0)); Thread.sleep(200); } continue; }
                say(h(4, 3, 1, 1, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, p)); Thread.sleep(mode == 4 ? 1000 : 60);
                if (mode == 4) while (in.available() >= 8) { byte[] g = take(8); if (g[0] == 3) alive++; else wrong += " extra"; }
            }
            say(h(4, 6, 0, 0, 0, 0, 0, 0));
        } catch (Exception e) { wrong += " " + e; } }
    }
    static void old(String name, int mode, int size, String cancelAt, String expect) throws Exception {
        Old p = new Old(mode); byte[] j = rnd(size); Log l = new Log(); l.cancelAt = cancelAt; String r = "ok";
        if (mode == 1) new Thread(() -> { try { Thread.sleep(300); p.out.close(); } catch (Exception e) { } }).start();
        try { Classic.print(p.phoneIn, p.phoneOut, j, l); } catch (Say.Stop e) { r = e.getMessage() + (e.retry ? " (retry)" : ""); }
        boolean good = r.equals(expect) && p.wrong.isEmpty() && (!r.equals("ok") || Arrays.equals(p.img, Classic.pad(j)) && p.img.length % 1024 == 0) && (mode != 4 || p.alive > 0);
        if (!good) bad++;
        System.out.println((good ? "PASS " : "FAIL ") + "older, " + name + ": " + r + " " + l.s + p.wrong);
    }
    static void low(String name, int mode, int size, int room, String cancelAt, String expect) throws Exception {
        byte[] j = rnd(size); Log l = new Log(); l.cancelAt = cancelAt; ByteArrayOutputStream got = new ByteArrayOutputStream(); int[] n = new int[4]; String[] wrong = { "" };
        Newer.Link k = new Newer.Link() {
            public int room() { return room; }
            public void write(byte[] p) throws IOException {
                if (p.length > room) wrong[0] += " big";
                if (n[0] == 0) { if (p.length != 10 || p[6] != 1) wrong[0] += " start"; n[0] = (p[0] & 255) << 16 | (p[1] & 255) << 8 | p[2] & 255; return; }
                int o = (p[0] & 255) << 16 | (p[1] & 255) << 8 | p[2] & 255, c = (p[3] & 255) << 8 | p[4] & 255;
                if (o != got.size() || c != p.length - 5) wrong[0] += " order"; got.write(p, 5, c);
                if (mode == 2 && o > 9000) throw new IOException("gone");
            }
            public byte[] status() { byte[] s = new byte[16]; s[0] = 2; if (mode == 3 && n[2]++ < 4) s[7] = 60; if (n[0] > 0 && got.size() == n[0]) { int t = n[1]++; if (mode == 1) { s[3] = 6; s[1] = (byte) (t < 2 ? 1 : 0); } else { s[1] = (byte) (t < 8 ? 1 : 0); s[2] = (byte) (t < 8 ? t / 2 : 7); s[11] = 1; s[10] = (byte) (t < 8 ? 0 : 1); } } return s; }
        };
        String r = "ok"; try { Newer.print(k, j, l, 0, 1); } catch (Say.Stop e) { r = e.getMessage(); }
        boolean good = r.equals(expect) && wrong[0].isEmpty() && (!r.equals("ok") || Arrays.equals(got.toByteArray(), Arrays.copyOf(j, Math.max(j.length, Newer.MIN))));
        if (!good) bad++;
        System.out.println((good ? "PASS " : "FAIL ") + "newer, " + name + ": " + r + " " + l.s + wrong[0]);
    }
    public static void main(String[] a) throws Exception {
        old("a card", 0, 180001, "", "ok"); old("a small card", 0, 900, "", "ok"); old("a slow print stays awake", 4, 70000, "", "ok"); old("cartridge swapped halfway", 3, 90000, "", "ok");
        old("hangs up at hello", 1, 90000, "", "The printer hung up (retry)"); old("hangs up at start", 2, 90000, "", "The printer hung up"); old("cancel while sending", 0, 400000, "send", "Stopped");
        low("a card", 0, 180001, 509, "", "ok"); low("a small card", 0, 900, 509, "", "ok"); low("a narrow link", 0, 50000, 20 + 5, "", "ok"); low("hot at first", 3, 50000, 509, "", "ok");
        low("low battery", 1, 50000, 509, "", "Printer battery is low"); low("walks away", 2, 50000, 509, "", "Lost the printer"); low("cancel while sending", 0, 50000, 509, "send", "Stopped");
        System.exit(bad == 0 ? 0 : 1);
    }
}
