// PURPLE EDIT
package app.dickprint;

/**
 * Prints one card on a Mini 2 Retro with the newer Bluetooth (Low Energy).
 * The messages were worked out by Matthew Petty, github.com/matthew-petty/kodak-p210r-print (MIT license).
 */
final class Newer {
    static final int MIN = 33792;
    interface Link {
        byte[] status() throws java.io.IOException;            // the printer's 16 byte status
        void write(byte[] packet) throws java.io.IOException;  // comes back once the phone has sent it
        int room();                                            // biggest packet the link takes
    }
    static void print(Link link, byte[] jpg, Say say, int gap, int poll) throws Say.Stop {
        boolean over = false;
        try {
            byte[] s = link.status();
            if (s.length < 12) throw new Say.Stop("Wrong printer", "That one does not take cards the Mini 2 Retro way.");
            if (s[1] != 0) throw new Say.Stop("The printer is busy", "Let it finish, then try again.");
            for (int k = 0; ((s[6] & 255) << 8 | s[7] & 255) >= 55; k++) {
                if (say.cancelled()) throw new Say.Stop("Stopped", "Nothing was printed.");
                if (k > 180) throw new Say.Stop("Printer is too hot", "Let it cool down, then try again.");
                say.step("hot", 0); Thread.sleep(poll); s = link.status();
            }
            byte[] img = java.util.Arrays.copyOf(jpg, Math.max(MIN, jpg.length));
            int piece = Math.max(20, Math.min(200, link.room() - 5));
            link.write(new byte[] { (byte) (img.length >> 16), (byte) (img.length >> 8), (byte) img.length, 0, 0, 0, 1, 0, 0, 0 });
            Thread.sleep(gap * 10L);
            for (int at = 0; at < img.length;) {
                if (say.cancelled()) throw new Say.Stop("Stopped", "Turn the printer off and on before the next card.");
                int n = Math.min(piece, img.length - at);
                byte[] p = new byte[5 + n];
                p[0] = (byte) (at >> 16); p[1] = (byte) (at >> 8); p[2] = (byte) at; p[3] = (byte) (n >> 8); p[4] = (byte) n;
                System.arraycopy(img, at, p, 5, n);
                link.write(p);
                at += n;
                say.step("send", (int) (at * 1000L / img.length));
                Thread.sleep(gap);   // any faster and the printer drops pieces
            }
            over = true;
            say.step("start", 0);
            boolean busy = false;
            int bad = 0;
            for (int k = 0; k < 300; k++) {
                Thread.sleep(poll);
                try { s = link.status(); bad = 0; } catch (java.io.IOException e) { if (++bad > 4) throw e; continue; }
                if (s[1] == 1) { busy = true; if (s[2] >= 0 && s[2] < 4) say.step("pass", s[2]); }
                if (busy && s[1] == 0 && s[11] > 0 && s[10] >= s[11]) return;
                if (s[1] == 0 && s[3] != 0 && (busy || k > 8)) throw new Say.Stop(s[3] == 6 ? "Printer battery is low" : "Printer trouble " + (s[3] & 255), "Fix the printer, then try again.");
                if (!busy && k > 60) throw new Say.Stop("The printer never started", "Check the paper, turn it off and on, then try again.");
            }
            throw new Say.Stop("The printer took too long", "A card may still come out. Look before printing another.");
        } catch (java.io.IOException e) {
            throw new Say.Stop("Lost the printer", over ? "A card may still come out. Look before printing another." : "Move closer and try again.");
        } catch (InterruptedException e) { throw new Say.Stop("Stopped", "Look at the printer before printing another."); }
    }
}
