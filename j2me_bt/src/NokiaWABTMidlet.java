import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Vector;
import javax.bluetooth.DeviceClass;
import javax.bluetooth.DiscoveryAgent;
import javax.bluetooth.DiscoveryListener;
import javax.bluetooth.LocalDevice;
import javax.bluetooth.RemoteDevice;
import javax.bluetooth.ServiceRecord;
import javax.bluetooth.UUID;
import javax.microedition.io.Connector;
import javax.microedition.io.StreamConnection;
import javax.microedition.lcdui.Alert;
import javax.microedition.lcdui.AlertType;
import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Choice;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Form;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.List;
import javax.microedition.lcdui.StringItem;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.ToneControl;
import javax.microedition.midlet.MIDlet;
import javax.microedition.rms.RecordStore;

public class NokiaWABTMidlet extends MIDlet implements CommandListener, DiscoveryListener {
    private static final String RMS_NAME = "wabt_sw_cfg";
    private static final int CHATS_PER_PAGE = 6;
    private static final int MSGS_PER_PAGE = 8;

    private Display display;

    private String btAddr = "";
    private String btServiceUrl = "";

    private StreamConnection btConn;
    private InputStream btIn;
    private OutputStream btOut;
    private final Object reqLock = new Object();
    private final Object respLock = new Object();
    private Vector pendingResp = null;
    private boolean respReady = false;
    private volatile boolean readerAlive = false;
    private boolean notifEnabled = true;
    private int notifTone = 0; // 0..6 preset nada notif
    private static final String[] TONE_NAMES = new String[] {
        "WA Chime",
        "Nokia SMS Klasik",
        "Nokia Tune Mini",
        "Ding-Dong Lembut",
        "Beep Singkat (1x)",
        "Kencang (3x)",
        "Getar Saja"
    };
    private List toneList;
    private final Object notifLock = new Object();
    private long lastNotifTs = 0L;

    private Form settingsForm;
    private TextField tfAddr;
    private StringItem stInfo;

    private List btDeviceList;
    private Vector btDevices = new Vector();
    private final Object scanLock = new Object();
    private boolean scanning = false;
    private final Object sdpLock = new Object();
    private boolean searchingSdp = false;
    private String foundSdpUrl = "";

    private SplashCanvas splashCanvas;
    private ChatListCanvas chatListCanvas;
    private int currentTab = 0; // 0 = chat, 1 = group
    private int currentPage = 1;
    private int totalPages = 1;
    private int privUnread = 0;
    private int grpUnread = 0;
    private volatile boolean busyLoading = false;

    private ChatCanvas chatCanvas;
    private Vector rawMessages = new Vector();
    private int msgOffset = 0;
    private boolean hasMoreMsgs = false;
    private boolean currentCanReply = true;
    private String currentKey = "";
    private String currentName = "";

    private TextBox replyBox;
    private Form exitConfirmForm;
    private Displayable exitReturnScreen;

    private Command cmdScan = new Command("Scan Android", Command.OK, 1);
    private Command cmdConnect = new Command("Hubungkan", Command.SCREEN, 2);
    private Command cmdExit = new Command("Keluar", Command.SCREEN, 9);
    private Command cmdConfirmExit = new Command("Ya, Keluar", Command.SCREEN, 1);
    private Command cmdCancelExit = new Command("Batal", Command.CANCEL, 1);

    private Command cmdPickDev = new Command("Pilih", Command.OK, 1);
    private Command cmdOpen = new Command("Buka", Command.OK, 1);
    private Command cmdRefresh = new Command("Refresh (#)", Command.SCREEN, 2);
    private Command cmdSwitchTab = new Command("Tab Chat/Grup", Command.SCREEN, 3);
    private Command cmdToggleNotif = new Command("Notif: ON/OFF", Command.SCREEN, 4);
    private Command cmdPickTone = new Command("Pilih Nada", Command.SCREEN, 5);
    private Command cmdTestNotif = new Command("Tes Notif", Command.SCREEN, 6);
    private Command cmdPreviewTone = new Command("Tes Nada", Command.OK, 1);
    private Command cmdSaveTone = new Command("Pakai Nada", Command.SCREEN, 2);
    private Command cmdSettings = new Command("Ganti Android", Command.SCREEN, 7);

    private Command cmdReply = new Command("Balas (5)", Command.OK, 1);
    private Command cmdLoadMore = new Command("Pesan Lama (*)", Command.SCREEN, 2);
    private Command cmdBack = new Command("Kembali", Command.BACK, 3);
    private Command cmdSend = new Command("Kirim", Command.OK, 1);

    private boolean started = false;
    private volatile int animTick = 0;
    private volatile boolean animThreadAlive = false;

    protected void startApp() {
        if (!started) {
            started = true;
            display = Display.getDisplay(this);
            loadConfig();
            if (cleanMac(btAddr).length() == 12) {
                showSplash("Menghubungkan ke Android...");
                connectInBackground();
            } else {
                showSettingsScreen();
            }
        }
    }

    protected void pauseApp() {
    }

    protected void destroyApp(boolean unconditional) {
        animThreadAlive = false;
        closeBt();
    }

    private boolean needsAnimation() {
        if (display == null) return false;
        Displayable cur = display.getCurrent();
        if (cur == null) return false;
        if (cur == splashCanvas) return true;
        if (cur == chatListCanvas && chatListCanvas.loading) return true;
        if (cur == chatCanvas && chatCanvas.loading) return true;
        return false;
    }

    private void ensureAnimRunning() {
        if (animThreadAlive) return;
        animThreadAlive = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    while (animThreadAlive) {
                        if (!needsAnimation()) {
                            animThreadAlive = false;
                            break;
                        }
                        animTick = (animTick + 1) & 0x3FFF;
                        Displayable cur = display != null ? display.getCurrent() : null;
                        if (cur instanceof Canvas) ((Canvas) cur).repaint();
                        try { Thread.sleep(170); } catch (Exception e) { break; }
                    }
                } finally {
                    animThreadAlive = false;
                }
            }
        }).start();
    }

    private void drawLoadingBar(Graphics g, int w, int y) {
        g.setColor(0xB2DFDB);
        g.fillRect(0, y, w, 3);
        int segW = w / 3;
        if (segW < 36) segW = 36;
        int span = w + segW;
        int pos = ((animTick * 18) % span) - segW;
        int x1 = pos < 0 ? 0 : pos;
        int x2 = pos + segW > w ? w : pos + segW;
        g.setColor(0x25D366);
        if (x2 > x1) g.fillRect(x1, y, x2 - x1, 3);
    }

    private void drawMiniSpinner(Graphics g, int cx, int cy, int r, int color) {
        int angle = (animTick * 45) % 360;
        g.setColor(0x128C7E);
        g.drawArc(cx - r, cy - r, r * 2, r * 2, 0, 360);
        g.setColor(color);
        g.drawArc(cx - r, cy - r, r * 2, r * 2, angle, 130);
        if (r > 3) {
            int r2 = r - 1;
            g.drawArc(cx - r2, cy - r2, r2 * 2, r2 * 2, angle, 130);
        }
    }

    private void closeBt() {
        readerAlive = false;
        if (btIn != null) { try { btIn.close(); } catch (Exception e) {} btIn = null; }
        if (btOut != null) { try { btOut.close(); } catch (Exception e) {} btOut = null; }
        if (btConn != null) { try { btConn.close(); } catch (Exception e) {} btConn = null; }
        synchronized (respLock) {
            respReady = true;
            pendingResp = null;
            respLock.notifyAll();
        }
        if (chatListCanvas != null) chatListCanvas.repaint();
    }

    private void openSocketAndStartReader(String url) throws IOException {
        closeBt();
        btConn = (StreamConnection) Connector.open(url);
        btOut = btConn.openOutputStream();
        btIn = btConn.openInputStream();
        final InputStream localIn = btIn;
        readerAlive = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    while (readerAlive && localIn == btIn) {
                        String line = readLineUtf8(localIn);
                        if (line == null) break;
                        if (line.length() == 0) continue;
                        if (line.startsWith("PUSH|")) {
                            handlePushEvent(line);
                        } else if (line.startsWith("LEN|")) {
                            int count = 0;
                            try { count = Integer.parseInt(line.substring(4).trim()); } catch (Exception e) {}
                            Vector res = new Vector();
                            for (int i = 0; i < count; i++) {
                                String l = readLineUtf8(localIn);
                                if (l == null) break;
                                res.addElement(l);
                            }
                            synchronized (respLock) {
                                pendingResp = res;
                                respReady = true;
                                respLock.notifyAll();
                            }
                        } else {
                            Vector res = new Vector();
                            res.addElement(line);
                            synchronized (respLock) {
                                pendingResp = res;
                                respReady = true;
                                respLock.notifyAll();
                            }
                        }
                    }
                } catch (Exception e) {
                } finally {
                    if (localIn == btIn) {
                        closeBt();
                    }
                }
            }
        }).start();
    }

    private void handlePushEvent(String line) {
        // Format: PUSH|MSG|<key>|<name>|<preview>
        String[] parts = splitByPipe(line);
        if (parts.length < 4) return;
        String type = parts[1];
        if (!"MSG".equals(type)) return;

        final String pushKey = parts[2];
        final String pushName = parts[3];

        if (notifEnabled) {
            playNotifAlert(false);
        }

        Displayable cur = display != null ? display.getCurrent() : null;
        if (cur == chatCanvas && pushKey.equals(currentKey)) {
            fetchMessages(false);
        } else if (cur == chatListCanvas) {
            fetchChats(currentTab, 1);
        } else if (cur == chatCanvas && chatCanvas != null) {
            chatCanvas.setStatus(cat("Baru: ", pushName));
        }
    }

    private byte[] getToneSequence(int preset) {
        if (preset == 1) {
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 48,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 100,
                88, 1, ToneControl.SILENCE, 1, 88, 1, ToneControl.SILENCE, 1, 88, 1,
                ToneControl.SILENCE, 2,
                88, 3, ToneControl.SILENCE, 1, 88, 3,
                ToneControl.SILENCE, 2,
                88, 1, ToneControl.SILENCE, 1, 88, 1, ToneControl.SILENCE, 1, 88, 1
            };
        }
        if (preset == 2) {
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 45,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 100,
                88, 1, 86, 1, 78, 2, 80, 2,
                85, 1, 83, 1, 74, 2, 76, 2,
                83, 1, 81, 1, 73, 2, 76, 2, 81, 4
            };
        }
        if (preset == 3) {
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 30,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 65,
                79, 2, ToneControl.SILENCE, 1, 76, 4
            };
        }
        if (preset == 4) {
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 36,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 90,
                81, 2
            };
        }
        if (preset == 5) {
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 42,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 100,
                84, 2, ToneControl.SILENCE, 1, 88, 2, ToneControl.SILENCE, 1, 91, 3,
                ToneControl.SILENCE, 2,
                84, 2, ToneControl.SILENCE, 1, 88, 2, ToneControl.SILENCE, 1, 91, 3
            };
        }
        return new byte[] {
            ToneControl.VERSION, 1,
            ToneControl.TEMPO, 36,
            ToneControl.RESOLUTION, 16,
            ToneControl.SET_VOLUME, 100,
            76, 1, 79, 1, 84, 3,
            ToneControl.SILENCE, 1,
            79, 1, 84, 3
        };
    }

    private int getToneTailSleepMs(int preset) {
        if (preset == 1 || preset == 2 || preset == 5) return 1450;
        if (preset == 4) return 200;
        return 750;
    }

    private void showTonePicker() {
        toneList = new List("Pilih Nada Notif", Choice.IMPLICIT);
        for (int i = 0; i < TONE_NAMES.length; i++) {
            String lbl = (i == notifTone) ? cat("[*] ", TONE_NAMES[i]) : TONE_NAMES[i];
            toneList.append(lbl, null);
        }
        if (notifTone >= 0 && notifTone < TONE_NAMES.length) {
            toneList.setSelectedIndex(notifTone, true);
        }
        toneList.setSelectCommand(cmdPreviewTone);
        toneList.addCommand(cmdSaveTone);
        toneList.addCommand(cmdBack);
        toneList.setCommandListener(this);
        display.setCurrent(toneList);
    }

    private void playNotifAlert(final boolean showDiag) {
        playNotifAlert(showDiag, notifTone, false);
    }

    private void playNotifAlert(final boolean showDiag, final int toneIdx, final boolean isPreview) {
        new Thread(new Runnable() {
            public void run() {
                synchronized (notifLock) {
                    long now = System.currentTimeMillis();
                    if (!showDiag && !isPreview && (now - lastNotifTs) < 1200L) return;
                    lastNotifTs = now;

                    int safeTone = (toneIdx >= 0 && toneIdx < TONE_NAMES.length) ? toneIdx : 0;
                    boolean vibOk = false;
                    String toneStatus = TONE_NAMES[safeTone];
                    try {
                        if (display != null) {
                            display.flashBacklight(2500);
                            vibOk = display.vibrate(350);
                        }
                    } catch (Exception e) {}

                    if (safeTone == 6) {
                        try { Thread.sleep(480); } catch (Exception e) {}
                        try { if (display != null) display.vibrate(350); } catch (Exception e) {}
                    } else {
                        boolean played = false;
                        Player p = null;
                        try {
                            p = Manager.createPlayer(Manager.TONE_DEVICE_LOCATOR);
                            p.realize();
                            ToneControl tc = (ToneControl) p.getControl("ToneControl");
                            if (tc == null) {
                                tc = (ToneControl) p.getControl("javax.microedition.media.control.ToneControl");
                            }
                            if (tc != null) {
                                tc.setSequence(getToneSequence(safeTone));
                                p.prefetch();
                                p.start();
                                played = true;
                                try { Thread.sleep(500); } catch (Exception e) {}
                                try { if (display != null) display.vibrate(350); } catch (Exception e) {}
                                try { Thread.sleep(getToneTailSleepMs(safeTone)); } catch (Exception e) {}
                            }
                        } catch (Exception e) {
                            toneStatus = cat("SeqErr:", e.toString());
                        } finally {
                            if (p != null) {
                                try { p.stop(); } catch (Exception e) {}
                                try { p.close(); } catch (Exception e) {}
                            }
                        }

                        if (!played) {
                            try {
                                Manager.playTone(79, 140, 100);
                                try { Thread.sleep(360); } catch (Exception e) {}
                                try { if (display != null) display.vibrate(350); } catch (Exception e) {}
                                Manager.playTone(84, 240, 100);
                                try { Thread.sleep(300); } catch (Exception e) {}
                                toneStatus = "PlayTone OK";
                            } catch (Exception e) {
                                toneStatus = cat("Err:", e.toString());
                                try {
                                    if (display != null) AlertType.ALARM.playSound(display);
                                } catch (Exception e2) {}
                            }
                        }
                    }

                    if (showDiag && display != null) {
                        String btSt = (btConn != null && readerAlive) ? "AKTIF" : "PUTUS";
                        String vibSt = vibOk ? "OK" : "OFF/Ditolak";
                        String msg = new StringBuffer("BT Push: ").append(btSt)
                            .append("\nGetar: ").append(vibSt)
                            .append("\nNada: ").append(toneStatus)
                            .append("\nJika diam, cek Profil HP (bukan Silent & aktifkan Warning tones).")
                            .toString();
                        Alert a = new Alert("Hasil Tes Notif", msg, null, null);
                        a.setTimeout(5000);
                        if (chatListCanvas != null) display.setCurrent(a, chatListCanvas);
                        else display.setCurrent(a);
                    }
                }
            }
        }).start();
    }

    private void loadConfig() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RMS_NAME, true);
            int n = rs.getNumRecords();
            if (n >= 2) {
                byte[] b1 = rs.getRecord(1);
                byte[] b2 = rs.getRecord(2);
                if (b1 != null) btAddr = new String(b1, "UTF-8");
                if (b2 != null) btServiceUrl = new String(b2, "UTF-8");
            }
            if (n >= 3) {
                byte[] b3 = rs.getRecord(3);
                if (b3 != null && b3.length > 0) {
                    String[] p = splitByPipe(new String(b3, "UTF-8"));
                    if (p.length >= 1) notifEnabled = !"0".equals(p[0].trim());
                    if (p.length >= 2) {
                        try {
                            int t = Integer.parseInt(p[1].trim());
                            if (t >= 0 && t < TONE_NAMES.length) notifTone = t;
                        } catch (Exception e) {}
                    }
                }
            }
        } catch (Exception e) {
        } finally {
            if (rs != null) try { rs.closeRecordStore(); } catch (Exception e) {}
        }
    }

    private void saveConfig() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RMS_NAME, true);
            byte[] b1 = btAddr.getBytes("UTF-8");
            byte[] b2 = btServiceUrl.getBytes("UTF-8");
            byte[] b3 = new StringBuffer(notifEnabled ? "1" : "0").append("|").append(notifTone).toString().getBytes("UTF-8");
            while (rs.getNumRecords() < 3) {
                rs.addRecord(new byte[0], 0, 0);
            }
            rs.setRecord(1, b1, 0, b1.length);
            rs.setRecord(2, b2, 0, b2.length);
            rs.setRecord(3, b3, 0, b3.length);
        } catch (Exception e) {
        } finally {
            if (rs != null) try { rs.closeRecordStore(); } catch (Exception e) {}
        }
    }

    private void showSplash(String msg) {
        if (splashCanvas == null) {
            splashCanvas = new SplashCanvas();
            splashCanvas.addCommand(cmdSettings);
            splashCanvas.addCommand(cmdExit);
            splashCanvas.setCommandListener(this);
        }
        splashCanvas.setStatus(msg);
        display.setCurrent(splashCanvas);
        ensureAnimRunning();
    }

    private void showSettingsScreen() {
        settingsForm = new Form("NokiaWABT Setup");
        tfAddr = new TextField("MAC BT Android (opsional):", btAddr, 20, TextField.ANY);
        stInfo = new StringItem("Cara:", "1) Start Bridge & tekan 'Buat Terlihat' di Android. 2) Tekan 'Scan Android' di sini.");
        settingsForm.append(tfAddr);
        settingsForm.append(stInfo);
        settingsForm.addCommand(cmdScan);
        settingsForm.addCommand(cmdConnect);
        if (chatListCanvas != null) settingsForm.addCommand(cmdBack);
        settingsForm.addCommand(cmdExit);
        settingsForm.setCommandListener(this);
        display.setCurrent(settingsForm);
    }

    private void showExitConfirm(Displayable returnTo) {
        exitReturnScreen = returnTo;
        exitConfirmForm = new Form("Keluar WhatsApp?");
        exitConfirmForm.append(new StringItem("", "Yakin ingin keluar dari WhatsApp BT? Koneksi notifikasi Bluetooth akan terputus."));
        exitConfirmForm.addCommand(cmdConfirmExit);
        exitConfirmForm.addCommand(cmdCancelExit);
        exitConfirmForm.setCommandListener(this);
        display.setCurrent(exitConfirmForm);
    }

    private void showAlert(String title, String msg, AlertType type, Displayable next) {
        Alert alert = new Alert(title, msg, null, type);
        alert.setTimeout(3000);
        if (next != null) {
            display.setCurrent(alert, next);
        } else {
            display.setCurrent(alert);
        }
    }

    private void startBluetoothScan() {
        showSplash("Mencari HP Android...");
        btDevices.removeAllElements();
        new Thread(new Runnable() {
            public void run() {
                try {
                    LocalDevice local = LocalDevice.getLocalDevice();
                    DiscoveryAgent agent = local.getDiscoveryAgent();

                    RemoteDevice[] preknown = agent.retrieveDevices(DiscoveryAgent.PREKNOWN);
                    if (preknown != null) {
                        for (int i = 0; i < preknown.length; i++) addUniqueDevice(preknown[i]);
                    }

                    scanning = true;
                    agent.startInquiry(DiscoveryAgent.GIAC, NokiaWABTMidlet.this);
                    synchronized (scanLock) {
                        while (scanning) {
                            scanLock.wait();
                        }
                    }

                    btDeviceList = new List("Pilih HP Android", Choice.IMPLICIT);
                    if (btDevices.size() == 0) {
                        btDeviceList.append("(Tidak ada perangkat BT)", null);
                    } else {
                        for (int i = 0; i < btDevices.size(); i++) {
                            RemoteDevice rd = (RemoteDevice) btDevices.elementAt(i);
                            String name = rd.getBluetoothAddress();
                            try {
                                String fn = rd.getFriendlyName(false);
                                if (fn != null && fn.length() > 0) {
                                    name = cat(fn, " (", rd.getBluetoothAddress(), ")");
                                }
                            } catch (Exception e) {}
                            btDeviceList.append(name, null);
                        }
                    }
                    btDeviceList.setSelectCommand(cmdPickDev);
                    btDeviceList.addCommand(cmdBack);
                    btDeviceList.setCommandListener(NokiaWABTMidlet.this);
                    display.setCurrent(btDeviceList);
                } catch (Exception e) {
                    showSettingsScreen();
                    stInfo.setText(cat("Scan gagal: ", e.toString()));
                }
            }
        }).start();
    }

    private void addUniqueDevice(RemoteDevice rd) {
        String addr = rd.getBluetoothAddress();
        for (int i = 0; i < btDevices.size(); i++) {
            RemoteDevice existing = (RemoteDevice) btDevices.elementAt(i);
            if (existing.getBluetoothAddress().equals(addr)) return;
        }
        btDevices.addElement(rd);
    }

    public void deviceDiscovered(RemoteDevice btDevice, DeviceClass cod) {
        addUniqueDevice(btDevice);
    }

    public void inquiryCompleted(int discType) {
        synchronized (scanLock) {
            scanning = false;
            scanLock.notifyAll();
        }
    }

    public void servicesDiscovered(int transID, ServiceRecord[] servRecord) {
        if (servRecord != null && servRecord.length > 0 && foundSdpUrl.length() == 0) {
            String u = servRecord[0].getConnectionURL(ServiceRecord.NOAUTHENTICATE_NOENCRYPT, false);
            if (u != null && u.length() > 0) foundSdpUrl = u;
        }
    }

    public void serviceSearchCompleted(int transID, int respCode) {
        synchronized (sdpLock) {
            searchingSdp = false;
            sdpLock.notifyAll();
        }
    }

    private String findSdpUrl(RemoteDevice rd) {
        foundSdpUrl = "";
        try {
            DiscoveryAgent agent = LocalDevice.getLocalDevice().getDiscoveryAgent();
            UUID[] uuids = new UUID[1];
            uuids[0] = new UUID(0x1101);
            searchingSdp = true;
            agent.searchServices(null, uuids, rd, this);
            synchronized (sdpLock) {
                while (searchingSdp) {
                    sdpLock.wait(8000);
                    searchingSdp = false;
                }
            }
        } catch (Exception e) {
        }
        return foundSdpUrl;
    }

    private String findSdpByMac(String mac) {
        try {
            DiscoveryAgent agent = LocalDevice.getLocalDevice().getDiscoveryAgent();
            RemoteDevice[] devs = agent.retrieveDevices(DiscoveryAgent.PREKNOWN);
            if (devs != null) {
                for (int i = 0; i < devs.length; i++) {
                    if (devs[i].getBluetoothAddress().equalsIgnoreCase(mac)) {
                        String u = findSdpUrl(devs[i]);
                        if (u != null && u.length() > 0) return u;
                    }
                }
            }
            devs = agent.retrieveDevices(DiscoveryAgent.CACHED);
            if (devs != null) {
                for (int i = 0; i < devs.length; i++) {
                    if (devs[i].getBluetoothAddress().equalsIgnoreCase(mac)) {
                        String u = findSdpUrl(devs[i]);
                        if (u != null && u.length() > 0) return u;
                    }
                }
            }
        } catch (Exception e) {
        }
        return "";
    }

    private String cleanMac(String raw) {
        StringBuffer sb = new StringBuffer();
        String s = raw == null ? "" : raw.trim().toUpperCase();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')) sb.append(c);
        }
        return sb.toString();
    }

    private void ensureConnected() throws IOException {
        if (btConn != null && btIn != null && btOut != null) return;
        closeBt();
        String mac = cleanMac(btAddr);
        if (mac.length() != 12) {
            throw new IOException("Pilih HP Android lewat Scan dulu");
        }

        // 1. Fast-connect memakai savedServiceUrl
        if (btServiceUrl != null && btServiceUrl.length() > 0) {
            try {
                openSocketAndStartReader(btServiceUrl);
                return;
            } catch (IOException e) {
                closeBt();
            }
        }

        // 2. Fallback: direct SDP search UUID 0x1101 ke MAC tersimpan (tanpa inquiry)
        String sdpUrl = findSdpByMac(mac);
        if (sdpUrl != null && sdpUrl.length() > 0) {
            btServiceUrl = sdpUrl;
            saveConfig();
            openSocketAndStartReader(btServiceUrl);
            return;
        }

        throw new IOException("Layanan Android Bridge tidak ditemukan. Pastikan Start Bridge aktif.");
    }

    private Vector btRequest(String cmdLine) throws IOException {
        synchronized (reqLock) {
            try {
                ensureConnected();
                return sendAndWait(cmdLine);
            } catch (IOException e) {
                closeBt();
                ensureConnected();
                return sendAndWait(cmdLine);
            }
        }
    }

    private Vector sendAndWait(String cmdLine) throws IOException {
        synchronized (respLock) {
            respReady = false;
            pendingResp = null;
        }
        byte[] outBytes = cat(cmdLine, "\n").getBytes("UTF-8");
        btOut.write(outBytes);
        btOut.flush();

        synchronized (respLock) {
            long deadline = System.currentTimeMillis() + 15000L;
            while (!respReady) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) break;
                try {
                    respLock.wait(remain);
                } catch (InterruptedException e) {
                    break;
                }
            }
            if (!respReady || pendingResp == null) {
                throw new IOException("Timeout/putus dari Android");
            }
            return pendingResp;
        }
    }

    private static String readLineUtf8(InputStream is) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = is.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), "UTF-8");
    }

    private void doConnectFromSettings() {
        btAddr = cleanMac(tfAddr.getString());
        saveConfig();
        showSplash("Menghubungkan ke Android...");
        connectInBackground();
    }

    private void connectInBackground() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Vector lines = btRequest("STATUS");
                    String res = lines.size() > 0 ? (String) lines.elementAt(0) : "ERR|Kosong";
                    String[] parts = splitByPipe(res);
                    if (parts.length >= 2 && "OK".equals(parts[0])) {
                        saveConfig();
                        if ("need_notif".equals(parts[1])) {
                            showSettingsScreen();
                            stInfo.setText("Aktifkan Akses Notifikasi WA di HP Android dulu!");
                            showAlert("Izin Notifikasi", "Aktifkan 'Akses Notifikasi WA' di aplikasi Android Bridge.", AlertType.WARNING, settingsForm);
                        } else {
                            currentTab = 0;
                            currentPage = 1;
                            fetchChats(currentTab, currentPage);
                        }
                    } else {
                        showSettingsScreen();
                        stInfo.setText(cat("Gagal: ", res));
                        showAlert("Gagal", res, AlertType.ERROR, settingsForm);
                    }
                } catch (Exception e) {
                    showSettingsScreen();
                    stInfo.setText(cat("Error BT: ", e.toString()));
                    showAlert("BT Gagal", e.toString(), AlertType.ERROR, settingsForm);
                }
            }
        }).start();
    }

    private void fetchChats(final int tab, final int page) {
        if (busyLoading) return;
        busyLoading = true;
        currentTab = tab;
        currentPage = page < 1 ? 1 : page;

        if (chatListCanvas == null) {
            chatListCanvas = new ChatListCanvas();
            chatListCanvas.addCommand(cmdOpen);
            chatListCanvas.addCommand(cmdRefresh);
            chatListCanvas.addCommand(cmdSwitchTab);
            chatListCanvas.addCommand(cmdToggleNotif);
            chatListCanvas.addCommand(cmdPickTone);
            chatListCanvas.addCommand(cmdTestNotif);
            chatListCanvas.addCommand(cmdSettings);
            chatListCanvas.addCommand(cmdExit);
            chatListCanvas.setCommandListener(this);
        }
        chatListCanvas.setLoading(true);
        if (display.getCurrent() != chatListCanvas) {
            display.setCurrent(chatListCanvas);
        }
        ensureAnimRunning();

        new Thread(new Runnable() {
            public void run() {
                try {
                    String tabParam = (tab == 1) ? "group" : "chat";
                    String cmd = new StringBuffer("CHATS|").append(tabParam)
                        .append("|").append(currentPage)
                        .append("|").append(CHATS_PER_PAGE).toString();
                    Vector lines = btRequest(cmd);
                    if (lines.size() == 0) {
                        chatListCanvas.setLoading(false);
                        showAlert("Error", "Respon kosong", AlertType.ERROR, chatListCanvas);
                        return;
                    }
                    String header = (String) lines.elementAt(0);
                    if (!header.startsWith("OK|")) {
                        chatListCanvas.setLoading(false);
                        showAlert("Error", header, AlertType.ERROR, chatListCanvas);
                        return;
                    }
                    // OK|count|page|totalPages|privUnread|grpUnread
                    String[] hParts = splitByPipe(header);
                    if (hParts.length >= 4) {
                        try { currentPage = Integer.parseInt(hParts[2].trim()); } catch (Exception e) {}
                        try { totalPages = Integer.parseInt(hParts[3].trim()); } catch (Exception e) {}
                    }
                    if (hParts.length >= 6) {
                        try { privUnread = Integer.parseInt(hParts[4].trim()); } catch (Exception e) {}
                        try { grpUnread = Integer.parseInt(hParts[5].trim()); } catch (Exception e) {}
                    }

                    Vector items = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String[] cols = splitByPipe((String) lines.elementAt(i));
                        if (cols.length >= 4) {
                            ChatItem ci = new ChatItem();
                            ci.key = cols[0];
                            ci.name = cols[1];
                            ci.time = cols[2];
                            ci.preview = cols[3];
                            ci.isGroup = (tab == 1);
                            ci.unread = 0;
                            if (cols.length >= 5) {
                                try { ci.unread = Integer.parseInt(cols[4].trim()); } catch (Exception e) {}
                            }
                            ci.canReply = (cols.length < 6 || "1".equals(cols[5].trim()));
                            items.addElement(ci);
                        }
                    }
                    chatListCanvas.setPageItems(items);
                } catch (Exception e) {
                    chatListCanvas.setLoading(false);
                    showAlert("Error BT", e.toString(), AlertType.ERROR, chatListCanvas);
                } finally {
                    busyLoading = false;
                }
            }
        }).start();
    }

    private void openChatRoom(final String key, final String name) {
        currentKey = key;
        currentName = name;
        rawMessages.removeAllElements();
        msgOffset = 0;
        hasMoreMsgs = false;
        currentCanReply = true;

        chatCanvas = new ChatCanvas(name);
        chatCanvas.setLoadingState(true, "memuat...");
        chatCanvas.addCommand(cmdReply);
        chatCanvas.addCommand(cmdRefresh);
        chatCanvas.addCommand(cmdBack);
        chatCanvas.setCommandListener(this);
        display.setCurrent(chatCanvas);
        ensureAnimRunning();
        fetchMessages(false);
    }

    private void fetchMessages(final boolean loadOlder) {
        if (busyLoading) return;
        busyLoading = true;
        final int reqOffset = loadOlder ? msgOffset : 0;
        if (chatCanvas != null) {
            chatCanvas.setLoadingState(true, loadOlder ? "muat lama..." : "memuat...");
            ensureAnimRunning();
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("MSGS|").append(currentKey)
                        .append("|").append(MSGS_PER_PAGE)
                        .append("|").append(reqOffset).toString();
                    Vector lines = btRequest(cmd);
                    if (lines.size() == 0) {
                        if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        return;
                    }
                    String header = (String) lines.elementAt(0);
                    if (!header.startsWith("OK|")) {
                        if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        showAlert("Error", header, AlertType.ERROR, chatCanvas);
                        return;
                    }
                    // OK|count|hasMore|canReply
                    String[] hParts = splitByPipe(header);
                    hasMoreMsgs = (hParts.length >= 3 && "1".equals(hParts[2].trim()));
                    currentCanReply = (hParts.length < 4 || "1".equals(hParts[3].trim()));

                    Vector chunk = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String[] cols = splitByPipe((String) lines.elementAt(i));
                        if (cols.length >= 4) {
                            String[] clean = new String[5];
                            clean[0] = cols[0];
                            clean[1] = cols[1];
                            clean[2] = cols[2];
                            clean[3] = cols[3];
                            clean[4] = "0";
                            chunk.addElement(clean);
                        }
                    }

                    if (loadOlder) {
                        for (int i = 0; i < rawMessages.size(); i++) chunk.addElement(rawMessages.elementAt(i));
                        rawMessages = chunk;
                    } else {
                        rawMessages = chunk;
                    }
                    msgOffset = rawMessages.size();

                    chatCanvas.removeCommand(cmdLoadMore);
                    if (hasMoreMsgs) chatCanvas.addCommand(cmdLoadMore);
                    chatCanvas.setMessages(rawMessages, hasMoreMsgs, loadOlder);
                    chatCanvas.setLoadingState(false, currentCanReply ? "#Refr | 5:Balas" : "Notif ditutup di HP");
                } catch (Exception e) {
                    if (chatCanvas != null) chatCanvas.setLoadingState(false, "terputus | #Refr");
                    showAlert("Error Pesan", e.toString(), AlertType.ERROR, chatCanvas);
                } finally {
                    busyLoading = false;
                }
            }
        }).start();
    }

    private void showReplyBox() {
        if (!currentCanReply) {
            showAlert("Info", "Notifikasi chat ini sudah ditutup di Android. Tunggu pesan baru masuk.", AlertType.INFO, chatCanvas);
            return;
        }
        replyBox = new TextBox(cat("Balas ", currentName), "", 300, TextField.ANY);
        replyBox.addCommand(cmdSend);
        replyBox.addCommand(cmdBack);
        replyBox.setCommandListener(this);
        display.setCurrent(replyBox);
    }

    private void sendCurrentReply() {
        final String text = replyBox.getString().replace('\r', ' ').replace('\n', ' ').trim();
        if (text.length() == 0) {
            showAlert("Peringatan", "Pesan tidak boleh kosong", AlertType.WARNING, replyBox);
            return;
        }
        display.setCurrent(chatCanvas);
        final String[] pending = new String[] { "1", "Saya", "...", text, "1" };
        rawMessages.addElement(pending);
        if (chatCanvas != null) {
            chatCanvas.setMessages(rawMessages, hasMoreMsgs, false);
            chatCanvas.setLoadingState(true, "mengirim...");
            ensureAnimRunning();
        }

        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("SEND|").append(currentKey).append("|").append(text).toString();
                    Vector lines = btRequest(cmd);
                    String res = lines.size() > 0 ? (String) lines.elementAt(0) : "ERR|Kosong";
                    if (res.startsWith("OK|")) {
                        fetchMessages(false);
                    } else {
                        pending[2] = "! Gagal";
                        pending[4] = "2";
                        if (chatCanvas != null) {
                            chatCanvas.setMessages(rawMessages, hasMoreMsgs, false);
                            chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        }
                        showAlert("Gagal Kirim", res, AlertType.ERROR, chatCanvas);
                    }
                } catch (Exception e) {
                    pending[2] = "! Gagal";
                    pending[4] = "2";
                    if (chatCanvas != null) {
                        chatCanvas.setMessages(rawMessages, hasMoreMsgs, false);
                        chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                    }
                    showAlert("Error Kirim", e.toString(), AlertType.ERROR, chatCanvas);
                }
            }
        }).start();
    }

    public void commandAction(Command c, Displayable d) {
        if (c == cmdExit) {
            showExitConfirm(d);
        } else if (c == cmdConfirmExit) {
            destroyApp(true);
            notifyDestroyed();
        } else if (c == cmdCancelExit) {
            if (exitReturnScreen != null) display.setCurrent(exitReturnScreen);
            else if (chatListCanvas != null) display.setCurrent(chatListCanvas);
            else showSettingsScreen();
        } else if (c == cmdScan) {
            startBluetoothScan();
        } else if (c == cmdConnect) {
            doConnectFromSettings();
        } else if (c == cmdSettings) {
            showSettingsScreen();
        } else if (c == cmdPickDev || (c == List.SELECT_COMMAND && d == btDeviceList)) {
            int idx = btDeviceList.getSelectedIndex();
            if (idx >= 0 && idx < btDevices.size()) {
                final RemoteDevice rd = (RemoteDevice) btDevices.elementAt(idx);
                btAddr = rd.getBluetoothAddress();
                showSplash("Mencari layanan Android Bridge...");
                new Thread(new Runnable() {
                    public void run() {
                        btServiceUrl = findSdpUrl(rd);
                        saveConfig();
                        connectInBackground();
                    }
                }).start();
            }
        } else if (c == cmdRefresh) {
            if (d == chatListCanvas) fetchChats(currentTab, 1);
            else if (d == chatCanvas) fetchMessages(false);
        } else if (c == cmdSwitchTab && d == chatListCanvas) {
            fetchChats(currentTab == 0 ? 1 : 0, 1);
        } else if (c == cmdToggleNotif) {
            notifEnabled = !notifEnabled;
            saveConfig();
            showAlert("Notifikasi", notifEnabled ? "Notif Getar & Bunyi: AKTIF" : "Notif Getar & Bunyi: MATI (Senyap)", AlertType.INFO, chatListCanvas);
        } else if (c == cmdPickTone) {
            showTonePicker();
        } else if ((c == cmdPreviewTone || c == List.SELECT_COMMAND) && d == toneList) {
            int idx = toneList.getSelectedIndex();
            if (idx >= 0 && idx < TONE_NAMES.length) {
                playNotifAlert(false, idx, true);
            }
        } else if (c == cmdSaveTone && d == toneList) {
            int idx = toneList.getSelectedIndex();
            if (idx >= 0 && idx < TONE_NAMES.length) {
                notifTone = idx;
                notifEnabled = true;
                saveConfig();
                showAlert("Nada Disimpan", cat("Aktif: ", TONE_NAMES[notifTone]), AlertType.INFO, chatListCanvas);
            }
        } else if (c == cmdTestNotif) {
            playNotifAlert(true);
        } else if (c == cmdLoadMore && d == chatCanvas) {
            if (hasMoreMsgs) fetchMessages(true);
        } else if (c == cmdOpen && d == chatListCanvas) {
            ChatItem sel = chatListCanvas.getSelected();
            if (sel != null) {
                sel.unread = 0;
                openChatRoom(sel.key, sel.name);
            }
        } else if (c == cmdReply) {
            showReplyBox();
        } else if (c == cmdSend) {
            sendCurrentReply();
        } else if (c == cmdBack) {
            if (d == btDeviceList) {
                showSettingsScreen();
            } else if (d == settingsForm && chatListCanvas != null) {
                display.setCurrent(chatListCanvas);
            } else if (d == toneList && chatListCanvas != null) {
                display.setCurrent(chatListCanvas);
            } else if (d == chatCanvas) {
                display.setCurrent(chatListCanvas);
                fetchChats(currentTab, 1);
            } else if (d == replyBox) {
                display.setCurrent(chatCanvas);
            }
        }
    }

    private static String[] splitByPipe(String s) {
        Vector v = new Vector();
        int start = 0;
        int idx;
        while ((idx = s.indexOf('|', start)) != -1) {
            v.addElement(s.substring(start, idx));
            start = idx + 1;
        }
        v.addElement(s.substring(start));
        String[] arr = new String[v.size()];
        for (int i = 0; i < v.size(); i++) arr[i] = (String) v.elementAt(i);
        return arr;
    }

    private static String cat(String a, String b) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).toString();
    }

    private static String cat(String a, String b, String c, String d) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b)
            .append(c == null ? "" : c).append(d == null ? "" : d).toString();
    }

    private static String fitText(String s, Font f, int maxW) {
        if (s == null) return "";
        if (f.stringWidth(s) <= maxW) return s;
        int len = s.length();
        while (len > 0 && f.stringWidth(cat(s.substring(0, len), "...")) > maxW) len--;
        return cat(s.substring(0, len), "...");
    }

    private static class ChatItem {
        String key;
        String name;
        String time;
        String preview;
        boolean isGroup;
        int unread;
        boolean canReply;
    }

    private class ChatListCanvas extends Canvas {
        private Vector pageItems = new Vector();
        private int selected = 0;
        private int topIndex = 0;
        private boolean loading = false;

        private final Font fHeader = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
        private final Font fName = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setLoading(boolean l) { this.loading = l; repaint(); }

        void setPageItems(Vector newItems) {
            this.pageItems = newItems;
            this.loading = false;
            this.selected = 0;
            this.topIndex = 0;
            repaint();
        }

        ChatItem getSelected() {
            if (selected >= 0 && selected < pageItems.size()) return (ChatItem) pageItems.elementAt(selected);
            return null;
        }

        protected void keyPressed(int keyCode) { handleKey(keyCode); }
        protected void keyRepeated(int keyCode) { handleKey(keyCode); }

        private void handleKey(int keyCode) {
            if (keyCode == KEY_POUND) { fetchChats(currentTab, 1); return; }
            if (keyCode == KEY_NUM0) { if (currentPage < totalPages) fetchChats(currentTab, currentPage + 1); return; }
            if (keyCode == KEY_STAR) { if (currentPage > 1) fetchChats(currentTab, currentPage - 1); return; }

            int action = getGameAction(keyCode);
            int headerH = 50;
            int footerH = 16;
            int rowH = 42;
            int visibleRows = (getHeight() - headerH - footerH) / rowH;
            if (visibleRows < 1) visibleRows = 1;

            if (action == LEFT || keyCode == KEY_NUM4) {
                if (currentTab != 0) fetchChats(0, 1);
            } else if (action == RIGHT || keyCode == KEY_NUM6) {
                if (currentTab != 1) fetchChats(1, 1);
            } else if (action == UP || keyCode == KEY_NUM2) {
                if (selected > 0) {
                    selected--;
                    if (selected < topIndex) topIndex = selected;
                    repaint();
                }
            } else if (action == DOWN || keyCode == KEY_NUM8) {
                if (selected < pageItems.size() - 1) {
                    selected++;
                    if (selected >= topIndex + visibleRows) topIndex = selected - visibleRows + 1;
                    repaint();
                }
            } else if (action == FIRE || keyCode == KEY_NUM5) {
                ChatItem sel = getSelected();
                if (sel != null) {
                    sel.unread = 0;
                    openChatRoom(sel.key, sel.name);
                }
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int titleH = 26;
            int tabH = 24;
            int headerH = titleH + tabH;
            int footerH = 16;
            int rowH = 42;

            g.setColor(0xFFFFFF);
            g.fillRect(0, headerH, w, h - headerH - footerH);

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, headerH);
            g.setColor((btConn != null && readerAlive) ? 0x25D366 : 0xEF5350);
            g.fillArc(6, 9, 8, 8, 0, 360);
            g.setColor(0xFFFFFF);
            g.setFont(fHeader);
            g.drawString("WhatsApp BT", 18, 3, Graphics.TOP | Graphics.LEFT);
            g.setColor(0xA5D6A7);
            g.setFont(fSub);
            if (loading) {
                drawMiniSpinner(g, w - 13, 12, 5, 0x25D366);
                g.drawString("muat", w - 23, 6, Graphics.TOP | Graphics.RIGHT);
            } else {
                String rightLabel = new StringBuffer("Hal ").append(currentPage).append("/").append(totalPages).toString();
                g.drawString(rightLabel, w - 8, 6, Graphics.TOP | Graphics.RIGHT);
            }

            int halfW = w / 2;
            String tab0 = privUnread > 0 ? new StringBuffer("CHAT (").append(privUnread).append(")").toString() : "CHAT";
            String tab1 = grpUnread > 0 ? new StringBuffer("GRUP (").append(grpUnread).append(")").toString() : "GRUP";

            g.setFont(fName);
            g.setColor(currentTab == 0 ? 0xFFFFFF : 0xA5D6A7);
            g.drawString(tab0, halfW / 2, titleH + 4, Graphics.TOP | Graphics.HCENTER);
            g.setColor(currentTab == 1 ? 0xFFFFFF : 0xA5D6A7);
            g.drawString(tab1, halfW + (halfW / 2), titleH + 4, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0x25D366);
            if (currentTab == 0) g.fillRect(4, headerH - 3, halfW - 8, 3);
            else g.fillRect(halfW + 4, headerH - 3, halfW - 8, 3);

            if (loading) {
                drawLoadingBar(g, w, headerH);
            }

            if (pageItems.size() == 0) {
                g.setColor(0x667781);
                g.setFont(fSub);
                String emptyMsg = loading ? "Memuat notifikasi WA..." : "Belum ada chat masuk (#Refr)";
                g.drawString(emptyMsg, w / 2, headerH + 30, Graphics.TOP | Graphics.HCENTER);
            } else {
                g.setClip(0, headerH, w, h - headerH - footerH);
                int y = headerH;
                for (int i = topIndex; i < pageItems.size() && y < h - footerH; i++) {
                    ChatItem ci = (ChatItem) pageItems.elementAt(i);
                    boolean isSel = (i == selected);
                    if (isSel) {
                        g.setColor(0xBBDEFB);
                        g.fillRect(0, y, w, rowH);
                        g.setColor(0x1565C0);
                        g.fillRect(0, y, 5, rowH);
                        g.drawLine(0, y, w, y);
                        g.drawLine(0, y + rowH - 1, w, y + rowH - 1);
                    }

                    int avSize = 26;
                    int avX = 9;
                    int avY = y + (rowH - avSize) / 2;
                    g.setColor(ci.isGroup ? 0x1565C0 : ((i % 2 == 0) ? 0x25D366 : 0x128C7E));
                    g.fillArc(avX, avY, avSize, avSize, 0, 360);
                    g.setColor(0xFFFFFF);
                    g.setFont(fName);
                    String initial = ci.name.length() > 0 ? ci.name.substring(0, 1).toUpperCase() : "?";
                    g.drawString(initial, avX + avSize / 2, avY + 5, Graphics.TOP | Graphics.HCENTER);

                    int textX = avX + avSize + 8;
                    int timeW = fSub.stringWidth(ci.time) + 10;
                    int nameMaxW = w - textX - timeW;

                    g.setColor(isSel ? 0x0D47A1 : 0x111B21);
                    g.setFont(fName);
                    g.drawString(fitText(ci.name, fName, nameMaxW), textX, y + 4, Graphics.TOP | Graphics.LEFT);

                    g.setColor(ci.unread > 0 ? 0x075E54 : (isSel ? 0x0D47A1 : 0x667781));
                    g.setFont(fSub);
                    g.drawString(ci.time, w - 6, y + 4, Graphics.TOP | Graphics.RIGHT);

                    int badgeW = 0;
                    if (ci.unread > 0) {
                        String bText = ci.unread > 99 ? "99+" : String.valueOf(ci.unread);
                        int bw = fSub.stringWidth(bText) + 10;
                        if (bw < 18) bw = 18;
                        int bh = 15;
                        int bx = w - bw - 6;
                        int by = y + 22;
                        g.setColor(0x25D366);
                        g.fillRoundRect(bx, by, bw, bh, 8, 8);
                        g.setColor(0xFFFFFF);
                        g.setFont(fName);
                        g.drawString(bText, bx + bw / 2, by, Graphics.TOP | Graphics.HCENTER);
                        badgeW = bw + 10;
                    }

                    g.setColor(isSel ? 0x111B21 : 0x667781);
                    g.setFont(ci.unread > 0 ? fName : fSub);
                    g.drawString(fitText(ci.preview, ci.unread > 0 ? fName : fSub, w - textX - 8 - badgeW), textX, y + 21, Graphics.TOP | Graphics.LEFT);

                    if (!isSel) {
                        g.setColor(0xEEEEEE);
                        g.drawLine(textX, y + rowH - 1, w, y + rowH - 1);
                    }
                    y += rowH;
                }
                g.setClip(0, 0, w, h);
            }

            g.setColor(0xF0F2F5);
            g.fillRect(0, h - footerH, w, footerH);
            g.setColor(0xCCCCCC);
            g.drawLine(0, h - footerH, w, h - footerH);
            g.setColor(0x075E54);
            g.setFont(fSub);
            g.drawString("#Refr  *Prev  0Next", w / 2, h - footerH + 1, Graphics.TOP | Graphics.HCENTER);
        }
    }

    private class ChatCanvas extends Canvas {
        private String title;
        private String status = "#Refr | 5:Balas";
        boolean loading = false;
        private Vector bubbles = new Vector();
        private boolean showLoadMoreBanner = false;
        private int scrollY = 0;
        private int totalHeight = 0;

        private final Font fBold = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fText = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        private final Font fTime = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        ChatCanvas(String title) { this.title = title; }
        void setStatus(String s) { this.status = s; repaint(); }
        void setLoadingState(boolean l, String s) { this.loading = l; this.status = s; repaint(); }

        void setMessages(Vector msgs, boolean moreOlder, boolean keepTop) {
            int w = getWidth();
            if (w <= 0) w = 240;
            int h = getHeight();
            if (h <= 0) h = 320;
            int maxW = (w * 76) / 100;

            this.showLoadMoreBanner = moreOlder;
            Vector built = new Vector();
            int y = moreOlder ? 28 : 6;
            for (int i = 0; i < msgs.size(); i++) {
                String[] cols = (String[]) msgs.elementAt(i);
                boolean fromMe = "1".equals(cols[0]);
                String sender = cols[1];
                String time = cols[2];
                String text = cols[3];

                Vector lines = wrapText(text, fText, maxW - 12);
                int contentW = fTime.stringWidth(time) + 12;
                for (int j = 0; j < lines.size(); j++) {
                    int lw = fText.stringWidth((String) lines.elementAt(j)) + 12;
                    if (lw > contentW) contentW = lw;
                }
                if (!fromMe && sender.length() > 0) {
                    int sw = fBold.stringWidth(sender) + 12;
                    if (sw > contentW) contentW = sw;
                }
                if (contentW > maxW) contentW = maxW;

                int bh = (lines.size() * fText.getHeight()) + fTime.getHeight() + 10;
                if (!fromMe && sender.length() > 0) bh += fBold.getHeight();

                Bubble b = new Bubble();
                b.fromMe = fromMe;
                b.sender = sender;
                b.time = time;
                b.lines = lines;
                b.contentW = contentW;
                b.bh = bh;
                b.pendingState = 0;
                if (cols.length >= 5) {
                    if ("1".equals(cols[4])) b.pendingState = 1;
                    else if ("2".equals(cols[4])) b.pendingState = 2;
                }
                built.addElement(b);
                y += bh + 6;
            }

            this.bubbles = built;
            this.totalHeight = y;
            int viewH = h - 30;
            this.scrollY = keepTop ? 0 : (totalHeight > viewH ? totalHeight - viewH : 0);
            repaint();
        }

        protected void keyPressed(int keyCode) { handleKey(keyCode); }
        protected void keyRepeated(int keyCode) { handleKey(keyCode); }

        private void handleKey(int keyCode) {
            if (keyCode == KEY_POUND) { fetchMessages(false); return; }
            if (keyCode == KEY_STAR) { if (hasMoreMsgs) fetchMessages(true); return; }

            int action = getGameAction(keyCode);
            int step = 28;
            int viewH = getHeight() - 30;
            int maxScroll = totalHeight > viewH ? totalHeight - viewH : 0;
            if (action == UP || keyCode == KEY_NUM2) {
                scrollY -= step;
                if (scrollY < 0) scrollY = 0;
                repaint();
            } else if (action == DOWN || keyCode == KEY_NUM8) {
                scrollY += step;
                if (scrollY > maxScroll) scrollY = maxScroll;
                repaint();
            } else if (action == FIRE || keyCode == KEY_NUM5) {
                showReplyBox();
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int headerH = 30;

            g.setColor(0xECE5DD);
            g.fillRect(0, headerH, w, h - headerH);

            if (bubbles.size() == 0) {
                g.setColor(0x667781);
                g.setFont(fText);
                g.drawString("Belum ada pesan.", w / 2, headerH + 30, Graphics.TOP | Graphics.HCENTER);
            } else {
                g.setClip(0, headerH, w, h - headerH);
                int y = headerH + 6 - scrollY;

                if (showLoadMoreBanner) {
                    if (y + 20 >= headerH && y <= h) {
                        g.setColor(0xE1F5FE);
                        g.fillRoundRect(24, y, w - 48, 18, 6, 6);
                        g.setColor(0x0277BD);
                        g.drawRoundRect(24, y, w - 48, 18, 6, 6);
                        g.setFont(fTime);
                        g.drawString("[* Muat pesan lama]", w / 2, y + 2, Graphics.TOP | Graphics.HCENTER);
                    }
                    y += 22;
                }

                for (int i = 0; i < bubbles.size(); i++) {
                    Bubble b = (Bubble) bubbles.elementAt(i);
                    if (y + b.bh >= headerH && y <= h) {
                        int bx = b.fromMe ? (w - b.contentW - 6) : 6;
                        int fillColor = b.fromMe ? 0xDCF8C6 : 0xFFFFFF;
                        int borderColor = 0xCCCCCC;
                        int timeColor = 0x667781;
                        if (b.pendingState == 1) {
                            fillColor = 0xE8F5E9;
                            borderColor = 0x66BB6A;
                            timeColor = 0x2E7D32;
                        } else if (b.pendingState == 2) {
                            fillColor = 0xFFEBEE;
                            borderColor = 0xE57373;
                            timeColor = 0xC62828;
                        }
                        g.setColor(fillColor);
                        g.fillRect(bx, y, b.contentW, b.bh);
                        g.setColor(borderColor);
                        g.drawRect(bx, y, b.contentW, b.bh);

                        int ty = y + 4;
                        if (!b.fromMe && b.sender.length() > 0) {
                            g.setColor(0x075E54);
                            g.setFont(fBold);
                            g.drawString(b.sender, bx + 6, ty, Graphics.TOP | Graphics.LEFT);
                            ty += fBold.getHeight();
                        }

                        g.setColor(0x111B21);
                        g.setFont(fText);
                        for (int j = 0; j < b.lines.size(); j++) {
                            g.drawString((String) b.lines.elementAt(j), bx + 6, ty, Graphics.TOP | Graphics.LEFT);
                            ty += fText.getHeight();
                        }

                        g.setColor(timeColor);
                        g.setFont(fTime);
                        g.drawString(b.time, bx + b.contentW - 5, ty, Graphics.TOP | Graphics.RIGHT);
                    }
                    y += b.bh + 6;
                }
                g.setClip(0, 0, w, h);
            }

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, headerH);
            g.setColor(0xFFFFFF);
            g.setFont(fBold);
            g.drawString(fitText(title, fBold, loading ? w - 30 : w - 12), 6, 2, Graphics.TOP | Graphics.LEFT);
            g.setColor(0xA5D6A7);
            g.setFont(fTime);
            g.drawString(fitText(status, fTime, loading ? w - 30 : w - 12), 6, 16, Graphics.TOP | Graphics.LEFT);
            if (loading) {
                drawMiniSpinner(g, w - 14, 15, 6, 0x25D366);
                drawLoadingBar(g, w, headerH);
            }
        }

        private Vector wrapText(String text, Font f, int maxW) {
            Vector out = new Vector();
            if (text == null || text.length() == 0) { out.addElement(""); return out; }
            int len = text.length();
            int start = 0;
            while (start < len) {
                int end = start;
                int lastSpace = -1;
                while (end < len) {
                    char ch = text.charAt(end);
                    if (ch == ' ') lastSpace = end;
                    if (f.stringWidth(text.substring(start, end + 1)) > maxW) break;
                    end++;
                }
                if (end == start) end = start + 1;
                else if (end < len && lastSpace > start) end = lastSpace;
                out.addElement(text.substring(start, end).trim());
                start = (end < len && text.charAt(end) == ' ') ? end + 1 : end;
            }
            return out;
        }
    }

    private static class Bubble {
        boolean fromMe;
        String sender;
        String time;
        Vector lines;
        int contentW;
        int bh;
        int pendingState; // 0=normal, 1=mengirim, 2=gagal
    }

    private class SplashCanvas extends Canvas {
        private String status = "Menghubungkan...";
        private final Font fLogo = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_LARGE);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setStatus(String s) { this.status = s; repaint(); }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int cy = h / 2 - 16;

            g.setColor(0xFFFFFF);
            g.fillRect(0, 0, w, h);

            int r = 44;
            g.setColor(0x25D366);
            g.fillArc((w - r) / 2, cy - r, r, r, 0, 360);
            g.setColor(0xFFFFFF);
            g.setFont(fLogo);
            g.drawString("WA", w / 2, cy - r + 11, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0x075E54);
            g.setFont(fLogo);
            g.drawString("WhatsApp BT", w / 2, cy + 10, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0x667781);
            g.setFont(fSub);
            g.drawString(fitText(status, fSub, w - 16), w / 2, cy + 38, Graphics.TOP | Graphics.HCENTER);

            drawMiniSpinner(g, w / 2, cy + 68, 9, 0x25D366);
            int bw = w - 64;
            int bx = 32;
            int by = cy + 86;
            g.setColor(0xE0F2F1);
            g.fillRoundRect(bx, by, bw, 5, 3, 3);
            int seg = bw / 3;
            int pos = ((animTick * 12) % (bw + seg)) - seg;
            int x1 = pos < 0 ? 0 : pos;
            int x2 = pos + seg > bw ? bw : pos + seg;
            g.setColor(0x25D366);
            if (x2 > x1) g.fillRect(bx + x1, by, x2 - x1, 5);
        }
    }
}
