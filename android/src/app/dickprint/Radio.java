// PURPLE EDIT
package app.dickprint;

import android.bluetooth.*;
import android.content.*;
import android.os.Build;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Finds the printer, works out which Bluetooth it has, connects and prints. Runs on its own thread. */
final class Radio {
    private static final UUID SERIAL = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private static final UUID SVC = UUID.fromString("9877e0cb-a4d5-4860-a50b-ac10d83b6967"), TX = UUID.fromString("9877e0cc-a4d5-4860-a50b-ac10d83b6967"), RX = UUID.fromString("9877e0cd-a4d5-4860-a50b-ac10d83b6967");
    private final Context ctx; private final BluetoothAdapter bt; private final SharedPreferences keep; private final Say say;
    Radio(Context c, BluetoothAdapter b, SharedPreferences k, Say s) { ctx = c; bt = b; keep = k; say = s; }

    static boolean ours(String name) { return name != null && (name.startsWith("Kodak Instant") || name.startsWith("Prinics-")); }

    /** jpg for the older kind, warm for the newer kind, which leans pink and gets the corrected picture. */
    void print(byte[] jpg, byte[] warm) throws Say.Stop {
        say.step("look", 0);
        List<BluetoothDevice> known = new ArrayList<>();
        String mac = keep.getString("mac", null);
        for (BluetoothDevice d : bt.getBondedDevices()) if (ours(d.getName())) { if (d.getAddress().equals(mac)) known.add(0, d); else known.add(d); }
        if (mac != null && (known.isEmpty() || !known.get(0).getAddress().equals(mac))) known.add(0, bt.getRemoteDevice(mac));
        for (BluetoothDevice d : known) {
            try { use(d, d.getAddress().equals(mac) && keep.getBoolean("newer", false), jpg, warm, 2); return; }
            catch (Say.Stop e) { if (!e.retry || say.cancelled()) throw e; }   // not here right now, so search
        }
        BluetoothDevice d = search();
        if (d == null) throw new Say.Stop("No printer found", "Turn the printer on and close the Kodak app on every phone, then try again." + (Build.VERSION.SDK_INT < 31 ? " Location has to be on too, Android wants it for Bluetooth searches." : ""));
        use(d, false, jpg, warm, 3);
    }

    private BluetoothDevice search() throws Say.Stop {
        final BlockingQueue<BluetoothDevice> found = new LinkedBlockingQueue<>();
        BroadcastReceiver ear = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                String n = i.getStringExtra(BluetoothDevice.EXTRA_NAME);
                if (d != null && (ours(n) || ours(d.getName()))) found.add(d);
            }
        };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        ctx.registerReceiver(ear, f);
        try {
            say.step("look", 0);
            for (long end = now() + 30000; now() < end;) {
                if (say.cancelled()) throw new Say.Stop("Stopped", "Nothing was printed.");
                if (!bt.isDiscovering()) bt.startDiscovery();
                BluetoothDevice d = found.poll(500, TimeUnit.MILLISECONDS);
                if (d != null) return d;
            }
            return null;
        } catch (InterruptedException e) { throw new Say.Stop("Stopped", "Nothing was printed."); }
        finally { bt.cancelDiscovery(); ctx.unregisterReceiver(ear); }
    }

    private void use(BluetoothDevice d, boolean newer, byte[] jpg, byte[] warm, int tries) throws Say.Stop {
        String n = d.getName();
        newer |= d.getType() == BluetoothDevice.DEVICE_TYPE_LE || n != null && n.startsWith("Prinics-");
        bt.cancelDiscovery();
        say.step("join", 0);
        if (newer) low(d, warm); else serial(d, jpg, tries);
    }
    private void remember(BluetoothDevice d, boolean newer) { keep.edit().putString("mac", d.getAddress()).putBoolean("newer", newer).apply(); }

    private void serial(BluetoothDevice d, byte[] jpg, int tries) throws Say.Stop {
        for (int go = 0; go < tries; go++) {
            if (say.cancelled()) throw new Say.Stop("Stopped", "Nothing was printed.");
            BluetoothSocket s = null;
            boolean open = false;
            try {
                // the printer needs no pairing. The last try pairs anyway, for phones that insist
                s = go < 2 ? d.createInsecureRfcommSocketToServiceRecord(SERIAL) : d.createRfcommSocketToServiceRecord(SERIAL);
                s.connect();
                open = true;
                remember(d, false);
                Classic.print(s.getInputStream(), s.getOutputStream(), jpg, say);
                return;
            } catch (IOException e) { nap(700); }
            catch (Say.Stop e) { if (!e.retry || go == tries - 1) throw e; nap(1500); }
            finally { if (s != null) try { if (open) nap(300); s.close(); } catch (IOException e) { } }
        }
        throw new Say.Stop("The printer is not answering", "Close the Kodak app on every phone, turn the printer off and on, then try again.", true);
    }

    private void low(BluetoothDevice d, byte[] jpg) throws Say.Stop {
        Gatt g = new Gatt();
        try {
            g.open(d);
            remember(d, true);
            Newer.print(g, jpg, say, 20, 600);
        } catch (IOException e) { throw new Say.Stop("The printer is not answering", "Close the Kodak app on every phone, turn the printer off and on, then try again.", true); }
        finally { g.close(); }
    }

    private final class Gatt extends BluetoothGattCallback implements Newer.Link {
        private final LinkedBlockingQueue<Integer> done = new LinkedBlockingQueue<>();
        private BluetoothGatt gatt; private BluetoothGattCharacteristic tx, rx; private volatile int mtu = 23; private volatile boolean up; private volatile byte[] got;
        void open(BluetoothDevice d) throws IOException, Say.Stop {
            for (int go = 0; go < 3 && !up; go++) {
                if (say.cancelled()) throw new Say.Stop("Stopped", "Nothing was printed.");
                done.clear();
                gatt = d.connectGatt(ctx, false, this, BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) throw new IOException("no gatt");
                Integer r = take(10000);
                if (r == null || r != 0 || !up) { up = false; gatt.close(); nap(500); }
            }
            if (!up) throw new IOException("no link");
            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            done.clear();
            if (gatt.requestMtu(512)) take(5000);
            done.clear();
            if (!gatt.discoverServices()) throw new IOException("services");
            Integer r = take(10000);
            BluetoothGattService s = r != null && r == 0 ? gatt.getService(SVC) : null;
            if (s == null) throw new Say.Stop("Wrong printer", "That one does not take cards the Mini 2 Retro way.");
            tx = s.getCharacteristic(TX); rx = s.getCharacteristic(RX);
            if (tx == null || rx == null) throw new Say.Stop("Wrong printer", "That one does not take cards the Mini 2 Retro way.");
            tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        }
        private Integer take(int ms) throws IOException { try { return done.poll(ms, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { throw new IOException(e); } }
        @Override public int room() { return mtu - 3; }
        @Override public byte[] status() throws IOException {
            if (!up) throw new IOException("down");
            done.clear(); got = null;
            if (!gatt.readCharacteristic(rx)) throw new IOException("read");
            Integer r = take(5000);
            if (r == null || r != 0 || got == null) throw new IOException("read " + r);
            return got;
        }
        @Override public void write(byte[] p) throws IOException {
            for (long end = now() + 5000; now() < end && up;) {
                done.clear();
                tx.setValue(p);
                if (gatt.writeCharacteristic(tx)) { Integer r = take(5000); if (r != null && r == 0) return; throw new IOException("write " + r); }
                nap(10);   // the phone is still busy with the last one
            }
            throw new IOException("write");
        }
        void close() { if (gatt != null) { up = false; gatt.disconnect(); nap(300); gatt.close(); } }
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) { up = status == 0 && state == BluetoothProfile.STATE_CONNECTED; done.add(up ? 0 : status == 0 ? 1 : status); }
        @Override public void onMtuChanged(BluetoothGatt g, int m, int status) { if (status == 0) mtu = m; done.add(status); }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) { done.add(status); }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { got = c.getValue(); done.add(status); }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { done.add(status); }
    }
    static void nap(int ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
    private static long now() { return System.nanoTime() / 1000000; }
}
