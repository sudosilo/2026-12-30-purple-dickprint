// PURPLE EDIT
package app.dickprint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Prints one card on a Mini 2 Retro with the older Bluetooth, over an open serial link.
 * The messages were worked out by adison, github.com/adison/kodak-mini2-retro-esp32 (MIT license).
 * Every message is 8 bytes, type, three small numbers and a length, then that many bytes. The printer asks for the picture a piece at a time.
 */
final class Classic {
    static final int KEEP_ALIVE = 3000;
    private static final byte[] END = new byte[0];

    static String trouble(int code) {
        switch (code) {
            case 4: return "Paper jam";
            case 20: case 28: return "Change the cartridge";
            case 21: return "Check the paper";
            case 22: return "Put a cartridge in";
            case 23: return "Cartridge not recognized";
            case 40: return "Take the last card out";
            case 41: return "Printer battery is low";
            case 42: case 46: return "Printer is too hot";
            case 45: return "Warming up";
            case 47: return "Printer is too cold";
            default: return "Printer trouble " + code;
        }
    }

    static byte[] pad(byte[] jpg) { return java.util.Arrays.copyOf(jpg, (jpg.length + 1023) / 1024 * 1024); }
    private static int num(byte[] b, int at) { return (b[at] & 255) << 24 | (b[at + 1] & 255) << 16 | (b[at + 2] & 255) << 8 | b[at + 3] & 255; }
    private static byte[] head(int type, int a, int b, int len) { return new byte[] { (byte) type, (byte) a, (byte) b, 0, (byte) (len >> 24), (byte) (len >> 16), (byte) (len >> 8), (byte) len }; }

    static void print(InputStream in, OutputStream out, byte[] jpg, Say say) throws Say.Stop {
        final byte[] img = pad(jpg);
        final LinkedBlockingQueue<byte[]> heard = new LinkedBlockingQueue<>();
        Thread ear = new Thread(() -> {
            byte[] b = new byte[1024];
            try { for (int n; (n = in.read(b)) >= 0;) if (n > 0) heard.add(java.util.Arrays.copyOf(b, n)); } catch (IOException e) { }
            heard.add(END);
        }, "printer-ear");
        ear.setDaemon(true);
        ear.start();

        int state = 0;   // 0 hello, 1 info, 2 ready, 3 asked to print, 4 sending, 5 all sent
        long t0 = now(), last = t0, asked = 0, allSent = 0, limit = t0 + 420000;
        int sent = 0;
        byte[] have = new byte[0];
        say.step("join", 0);
        try {
            while (true) {
                if (say.cancelled() && state < 5) throw new Say.Stop("Stopped", state < 4 ? "Nothing was printed." : "Turn the printer off and on before the next card.");
                byte[] got = heard.poll(100, TimeUnit.MILLISECONDS);
                long t = now();
                if (got == END) throw new Say.Stop("The printer hung up", state < 4 ? "Turn it off and on, then try again." : "A card may still come out. Look before printing another.", state < 3);
                if (got != null) { int n = have.length; have = java.util.Arrays.copyOf(have, n + got.length); System.arraycopy(got, 0, have, n, got.length); }
                while (have.length >= 8) {
                    int len = num(have, 4);
                    if (len < 0 || len > 4096) throw new Say.Stop("The printer is not making sense", "Turn it off and on, then try again.");
                    if (have.length < 8 + len) break;
                    byte[] h = java.util.Arrays.copyOf(have, 8), body = java.util.Arrays.copyOfRange(have, 8, 8 + len);
                    have = java.util.Arrays.copyOfRange(have, 8 + len, have.length);
                    int type = h[0] & 255, a = h[1] & 255, code = h[2] & 255;
                    if (type == 0x64 && a == 0 && state == 0) { send(out, head(0x64, 1, 0, 0), null, 0, 0); state = 1; }
                    else if (type == 0x02) { send(out, head(0x02, 1, 3, 0), null, 0, 0); if (state <= 1) state = 2; }
                    else if (type == 0x04 && a == 1 && state == 2) {
                        byte[] b = new byte[8];
                        System.arraycopy(head(0, 0, 0, img.length), 4, b, 0, 4);
                        int job = (int) System.nanoTime();
                        System.arraycopy(head(0, 0, 0, job), 4, b, 4, 4);
                        send(out, head(0x05, 1, 0, 8), b, 0, 8);
                        state = 3; asked = now();
                    } else if (type == 0x04 && a == 3 && state >= 4) {
                        int pass = len >= 8 ? body[7] & 255 : 255;
                        say.step(pass < 4 ? "pass" : "start", pass < 4 ? pass : 0);
                    } else if (type == 0x04 && a == 4) say.step("trouble", code);   // it carries on by itself once this is fixed
                    else if (type == 0x04 && a == 5) throw new Say.Stop("The printer gave up", "Turn it off and on, then try again.");
                    else if (type == 0x04 && a == 6 && state >= 4) return;
                    else if (type == 0x01 && state == 3) {
                        if (a != 5 || code != 1) throw new Say.Stop("The printer said no", "Turn it off and on, then try again.");
                        send(out, head(0x07, 0, 0, 0), null, 0, 0);
                        state = 4; say.step("send", 0);
                    } else if (type == 0x08 && state >= 4 && len == 8) {
                        int off = num(body, 0), n = num(body, 4);
                        if (off < 0 || n <= 0 || off > img.length || n > img.length - off) throw new Say.Stop("The printer is not making sense", "Turn it off and on, then try again.");
                        send(out, head(0x09, a, code, n), null, 0, 0);
                        for (int k = 0; k < n; k += 990) { send(out, null, img, off + k, Math.min(990, n - k)); say.step("send", (int) ((off + k) * 1000L / img.length)); }
                        sent = Math.max(sent, off + n);
                        if (sent >= img.length) { if (state == 4) { state = 5; allSent = now(); } say.step("start", 0); }
                    } else if (type == 0x65 && state >= 3) throw new Say.Stop("The printer gave up", "Turn it off and on, then try again.");
                }
                t = now();
                if (state < 2 && t - t0 > 12000) throw new Say.Stop("The printer is not answering", "Turn it off and on, then try again.", true);
                if (state == 2 && t - t0 > 60000) throw new Say.Stop("The printer never got ready", "Check the paper and the battery, then try again.");
                if (state == 3 && t - asked > 12000) throw new Say.Stop("The printer never started", "Turn it off and on, then try again.");
                if (t > limit) throw new Say.Stop("The printer took too long", "A card may still come out. Look before printing another.");
                if (state >= 2 && t - last >= KEEP_ALIVE) { last = t; send(out, head(0x03, 0, 0, 0), null, 0, 0); }
            }
        } catch (IOException e) {
            throw new Say.Stop("Lost the printer", state < 4 ? "Move closer and try again." : "A card may still come out. Look before printing another.", state < 3);
        } catch (InterruptedException e) { throw new Say.Stop("Stopped", "Look at the printer before printing another."); }
    }
    private static void send(OutputStream out, byte[] h, byte[] b, int off, int n) throws IOException {
        if (h != null && b != null) { ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(h, 0, h.length); o.write(b, off, n); out.write(o.toByteArray()); }
        else if (h != null) out.write(h);
        else out.write(b, off, n);
        out.flush();
    }
    private static long now() { return System.nanoTime() / 1000000; }
}
