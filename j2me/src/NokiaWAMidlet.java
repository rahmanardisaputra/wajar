import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Vector;
import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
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
import javax.microedition.lcdui.Image;
import javax.microedition.lcdui.ImageItem;
import javax.microedition.lcdui.List;
import javax.microedition.lcdui.StringItem;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.RecordControl;
import javax.microedition.media.control.ToneControl;
import javax.microedition.media.control.VideoControl;
import javax.microedition.media.control.VolumeControl;
import javax.microedition.midlet.MIDlet;
import javax.microedition.rms.RecordStore;

public class NokiaWAMidlet extends MIDlet implements CommandListener {
    private static final String RMS_NAME = "nokiawa_http_cfg";
    private static final int CHATS_PER_PAGE = 6;
    private static final int MSGS_PER_PAGE = 8;

    private Display display;

    private String serverUrl = "http://your-server.example.com";
    private String pin = "1234";
    private boolean hasSavedConfig = false;

    // Auto-Notif Long-Polling & Bunyi/Getar
    // 0 = Realtime (long-poll 20d), 1 = Hemat (cek tiap 30d), 2 = OFF (manual)
    private int autoSyncMode = 0;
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
    private volatile boolean syncRunning = false;
    private volatile boolean syncOnline = false;
    private volatile boolean mediaBusy = false;
    private volatile long lastEventSeq = 0L;
    private HttpConnection activeSyncConn = null;
    private final Object notifLock = new Object();
    private long lastNotifTs = 0L;

    // Animasi loading (hanya hidup saat loading aktif -> 0% boros baterai)
    private volatile int animTick = 0;
    private volatile boolean animThreadAlive = false;
    private volatile int mediaProgressPct = -1;

    private Form settingsForm;
    private TextField tfUrl;
    private TextField tfPin;
    private StringItem stInfo;

    private Form exitConfirmForm;
    private Displayable exitReturnScreen;

    private SplashCanvas splashCanvas;
    private QrCanvas qrCanvas;
    private Form pairForm;
    private TextField tfPairPhone;
    private PairCodeCanvas pairCodeCanvas;

    private ChatListCanvas chatListCanvas;
    private int currentTab = 0; // 0 = chat, 1 = group
    private int currentPage = 1;
    private int totalPages = 1;
    private int privUnread = 0;
    private int grpUnread = 0;
    private volatile boolean busyLoading = false;

    private List contactList;
    private Vector contactJids = new Vector();
    private Vector contactNames = new Vector();

    // Kelola Kontak & Ubah Nama langsung dari Nokia
    private List manageContactList;
    private Vector manageJids = new Vector();
    private Vector manageNames = new Vector();
    private Form editContactForm;
    private TextField tfEditPhone;
    private TextField tfEditName;
    private String editingJid = "";
    private Displayable editReturnScreen;

    private ChatCanvas chatCanvas;
    private Vector rawMessages = new Vector();
    private int msgOffset = 0;
    private boolean hasMoreMsgs = false;

    // Media dalam chat (Foto, Stiker, Voice Note, Video)
    private List mediaList;
    private Vector mediaIds = new Vector();
    private Vector mediaTypes = new Vector();
    private Form photoForm;
    private String previewVideoId = "";
    private String previewVideoLabel = "";

    private Form audioForm;
    private StringItem audioStatusItem;
    private Player audioPlayer;
    private byte[] lastAudioBytes;

    private VideoPlayerCanvas videoCanvas;
    private Player videoPlayer;
    private VideoControl videoCtrl;
    private byte[] lastVideoBytes;

    private RecordVnCanvas recordVnCanvas;
    private Player recPlayer;
    private RecordControl recCtrl;
    private ByteArrayOutputStream recOut;
    private String recExt = "amr";
    private volatile boolean isRecording = false;
    private long recStartMs = 0L;

    private CameraCanvas cameraCanvas;
    private Player camPlayer;
    private VideoControl camCtrl;

    private String currentJid = "";
    private String currentName = "";

    private TextBox replyBox;
    private Form newChatForm;
    private TextField tfNewNumber;

    private Command cmdConnect = new Command("Hubungkan", Command.OK, 1);
    private Command cmdExit = new Command("Keluar", Command.SCREEN, 9);
    private Command cmdConfirmExit = new Command("Ya, Keluar", Command.SCREEN, 1);
    private Command cmdCancelExit = new Command("Batal", Command.CANCEL, 1);

    private Command cmdOpen = new Command("Buka", Command.OK, 1);
    private Command cmdRefresh = new Command("Refresh (#)", Command.SCREEN, 2);
    private Command cmdNewChat = new Command("Chat Baru", Command.SCREEN, 3);
    private Command cmdManageContacts = new Command("Kelola Kontak", Command.SCREEN, 4);
    private Command cmdSwitchTab = new Command("Tab Chat/Grup", Command.SCREEN, 5);
    private Command cmdAutoSync = new Command("Auto-Notif", Command.SCREEN, 6);
    private Command cmdToggleNotif = new Command("Bunyi: ON/OFF", Command.SCREEN, 7);
    private Command cmdPickTone = new Command("Pilih Nada", Command.SCREEN, 7);
    private Command cmdTestNotif = new Command("Tes Notif", Command.SCREEN, 7);
    private Command cmdPreviewTone = new Command("Tes Nada", Command.OK, 1);
    private Command cmdSaveTone = new Command("Pakai Nada", Command.SCREEN, 2);
    private Command cmdSettings = new Command("Pengaturan", Command.SCREEN, 8);
    private Command cmdLogout = new Command("Logout WA", Command.SCREEN, 8);

    private Command cmdCheckLogin = new Command("Cek Status (5)", Command.OK, 1);
    private Command cmdRefreshQr = new Command("Refresh QR (#)", Command.SCREEN, 2);
    private Command cmdPairMode = new Command("Kode 8 Digit", Command.SCREEN, 3);
    private Command cmdReqPair = new Command("Minta Kode", Command.OK, 1);

    private Command cmdReply = new Command("Balas (5)", Command.OK, 1);
    private Command cmdLoadMore = new Command("Pesan Lama (*)", Command.SCREEN, 2);
    private Command cmdOpenMedia = new Command("Buka Media (7)", Command.SCREEN, 3);
    private Command cmdRecordVn = new Command("Rekam VN", Command.SCREEN, 4);
    private Command cmdCamera = new Command("Foto Kamera", Command.SCREEN, 5);
    private Command cmdRenameChat = new Command("Ubah Nama", Command.SCREEN, 6);
    private Command cmdSaveContact = new Command("Simpan", Command.OK, 1);
    private Command cmdDelContact = new Command("Reset Nama", Command.SCREEN, 2);
    private Command cmdPlayVideo = new Command("Putar Video (3GP)", Command.OK, 1);
    private Command cmdReplay = new Command("Putar Ulang", Command.OK, 1);
    private Command cmdStopMedia = new Command("Stop", Command.SCREEN, 2);
    private Command cmdRecToggle = new Command("Mulai/Stop (5)", Command.OK, 1);
    private Command cmdSnap = new Command("Jepret (5)", Command.OK, 1);
    private Command cmdBack = new Command("Kembali", Command.BACK, 7);
    private Command cmdSend = new Command("Kirim", Command.OK, 1);
    private Command cmdStartChat = new Command("Mulai", Command.OK, 1);

    private boolean started = false;

    protected void startApp() {
        if (!started) {
            started = true;
            display = Display.getDisplay(this);
            loadConfig();
            if (hasSavedConfig && serverUrl.length() > 7) {
                showSplash("Menghubungkan (Terenkripsi)...");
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
        stopSyncLoop();
        releaseAudioPlayer();
        releaseVideoPlayer();
        releaseCamera();
        abortRecorder();
    }

    // ============================================================
    // Mesin Animasi Ringan (berjalan HANYA saat loading aktif)
    // ============================================================
    private boolean needsAnimation() {
        if (display == null) return false;
        Displayable cur = display.getCurrent();
        if (cur == null) return false;
        if (cur == splashCanvas) return true;
        if (cur == chatListCanvas && chatListCanvas.loading) return true;
        if (cur == chatCanvas && chatCanvas.loading) return true;
        if (cur == videoCanvas && videoCanvas.loading) return true;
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
                        if (cur instanceof Canvas) {
                            ((Canvas) cur).repaint();
                        }
                        try { Thread.sleep(170); } catch (Exception e) { break; }
                    }
                } finally {
                    animThreadAlive = false;
                }
            }
        }).start();
    }

    private void drawLoadingBar(Graphics g, int w, int y, int pct) {
        g.setColor(0xB2DFDB);
        g.fillRect(0, y, w, 3);
        g.setColor(0x25D366);
        if (pct >= 0) {
            int p = pct > 100 ? 100 : pct;
            int barW = (w * p) / 100;
            g.fillRect(0, y, barW, 3);
        } else {
            int segW = w / 3;
            if (segW < 36) segW = 36;
            int span = w + segW;
            int pos = ((animTick * 18) % span) - segW;
            int x1 = pos < 0 ? 0 : pos;
            int x2 = pos + segW > w ? w : pos + segW;
            if (x2 > x1) g.fillRect(x1, y, x2 - x1, 3);
        }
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

    // ============================================================
    // Konfigurasi RMS
    // ============================================================
    private void loadConfig() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RMS_NAME, true);
            int n = rs.getNumRecords();
            if (n >= 2) {
                byte[] b1 = rs.getRecord(1);
                byte[] b2 = rs.getRecord(2);
                if (b1 != null && b1.length > 0) {
                    serverUrl = new String(b1, "UTF-8");
                    hasSavedConfig = true;
                }
                if (b2 != null && b2.length > 0) {
                    pin = new String(b2, "UTF-8");
                }
            }
            if (n >= 3) {
                byte[] b3 = rs.getRecord(3);
                if (b3 != null && b3.length > 0) {
                    String[] p = splitByPipe(new String(b3, "UTF-8"));
                    if (p.length >= 2) {
                        try { autoSyncMode = Integer.parseInt(p[0].trim()); } catch (Exception e) {}
                        notifEnabled = !"0".equals(p[1].trim());
                    }
                    if (p.length >= 3) {
                        try {
                            int t = Integer.parseInt(p[2].trim());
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
            byte[] b1 = serverUrl.getBytes("UTF-8");
            byte[] b2 = pin.getBytes("UTF-8");
            byte[] b3 = new StringBuffer().append(autoSyncMode)
                .append("|").append(notifEnabled ? "1" : "0")
                .append("|").append(notifTone).toString().getBytes("UTF-8");
            while (rs.getNumRecords() < 3) {
                rs.addRecord(new byte[0], 0, 0);
            }
            rs.setRecord(1, b1, 0, b1.length);
            rs.setRecord(2, b2, 0, b2.length);
            rs.setRecord(3, b3, 0, b3.length);
            hasSavedConfig = true;
        } catch (Exception e) {
        } finally {
            if (rs != null) try { rs.closeRecordStore(); } catch (Exception e) {}
        }
    }

    // ============================================================
    // Notifikasi ToneControl + Getar 2x + Long-Polling Auto-Sync
    // ============================================================
    private String getSyncModeLabel() {
        if (autoSyncMode == 0) return "Realtime (Long-Poll)";
        if (autoSyncMode == 1) return "Hemat (Cek 30 detik)";
        return "MATI (Manual #)";
    }

    private void stopSyncLoop() {
        syncRunning = false;
        syncOnline = false;
        HttpConnection c = activeSyncConn;
        activeSyncConn = null;
        if (c != null) {
            try { c.close(); } catch (Exception e) {}
        }
        if (chatListCanvas != null) chatListCanvas.repaint();
    }

    private void startSyncLoopIfNeeded() {
        if (autoSyncMode == 2) {
            stopSyncLoop();
            return;
        }
        if (syncRunning) return;
        syncRunning = true;
        new Thread(new Runnable() {
            public void run() {
                while (syncRunning && autoSyncMode != 2) {
                    try {
                        if (mediaBusy || busyLoading) {
                            try { Thread.sleep(1500); } catch (Exception e) {}
                            continue;
                        }
                        int waitSec = (autoSyncMode == 0) ? 20 : 0;
                        String cmd = new StringBuffer("SYNC|").append(lastEventSeq)
                            .append("|").append(waitSec).toString();
                        String res = rpcTextForSync(cmd);
                        if (!syncRunning) break;
                        if (res != null && res.startsWith("OK|")) {
                            syncOnline = true;
                            if (chatListCanvas != null) chatListCanvas.repaint();
                            // OK|eventSeq|hasNew|jid|name|privUnread|grpUnread
                            String[] p = splitByPipe(res);
                            if (p.length >= 3) {
                                try {
                                    long seq = Long.parseLong(p[1].trim());
                                    if (seq > lastEventSeq) lastEventSeq = seq;
                                } catch (Exception e) {}
                                if (p.length >= 7) {
                                    try { privUnread = Integer.parseInt(p[5].trim()); } catch (Exception e) {}
                                    try { grpUnread = Integer.parseInt(p[6].trim()); } catch (Exception e) {}
                                }
                                if ("1".equals(p[2].trim())) {
                                    String pushJid = p.length >= 4 ? p[3] : "";
                                    String pushName = p.length >= 5 ? p[4] : "Pesan baru";
                                    onIncomingSyncEvent(pushJid, pushName);
                                }
                            }
                        }
                        int pauseMs = (autoSyncMode == 0) ? 1500 : 30000;
                        sleepInterruptible(pauseMs);
                    } catch (Exception e) {
                        syncOnline = false;
                        if (chatListCanvas != null) chatListCanvas.repaint();
                        sleepInterruptible(6000);
                    }
                }
                syncOnline = false;
                if (chatListCanvas != null) chatListCanvas.repaint();
            }
        }).start();
    }

    private void sleepInterruptible(int totalMs) {
        int waited = 0;
        while (syncRunning && waited < totalMs) {
            int step = totalMs - waited;
            if (step > 500) step = 500;
            try { Thread.sleep(step); } catch (Exception e) { break; }
            waited += step;
        }
    }

    private void onIncomingSyncEvent(String pushJid, String pushName) {
        if (notifEnabled) {
            playNotifAlert(false);
        }
        Displayable cur = display != null ? display.getCurrent() : null;
        if (cur == chatCanvas && pushJid.equals(currentJid)) {
            fetchMessages(false);
        } else if (cur == chatListCanvas) {
            fetchChats(currentTab, 1);
        } else if (cur == chatCanvas && chatCanvas != null) {
            chatCanvas.setStatus(cat("Baru: ", pushName));
        }
    }

    private byte[] getToneSequence(int preset) {
        if (preset == 1) {
            // Nokia SMS Klasik (... -- ... Morse SMS)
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
            // Nokia Tune Mini (Gran Vals)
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
            // Ding-Dong Lembut
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 30,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 65,
                79, 2, ToneControl.SILENCE, 1, 76, 4
            };
        }
        if (preset == 4) {
            // Beep Singkat (1x)
            return new byte[] {
                ToneControl.VERSION, 1,
                ToneControl.TEMPO, 36,
                ToneControl.RESOLUTION, 16,
                ToneControl.SET_VOLUME, 90,
                81, 2
            };
        }
        if (preset == 5) {
            // Kencang (3x)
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
        // Default 0: WA Chime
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
                        // Getar Saja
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
                        String syncSt = syncOnline ? "ONLINE" : (autoSyncMode == 2 ? "MATI" : "MENUNGGU");
                        String vibSt = vibOk ? "OK" : "OFF/Ditolak";
                        String msg = new StringBuffer("Auto-Notif: ").append(getSyncModeLabel())
                            .append("\nSync: ").append(syncSt)
                            .append("\nGetar: ").append(vibSt)
                            .append("\nNada: ").append(toneStatus)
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

    // ============================================================
    // Layar Dasar, Setup & Konfirmasi Keluar
    // ============================================================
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
        settingsForm = new Form("Nokia WA Setup");
        tfUrl = new TextField("URL Server:", serverUrl, 120, TextField.URL);
        tfPin = new TextField("Kunci/PIN Server:", pin, 40, TextField.PASSWORD);
        stInfo = new StringItem("Info:", "Terenkripsi ChaCha20 + HMAC. Mode 2G Portable.");
        settingsForm.append(tfUrl);
        settingsForm.append(tfPin);
        settingsForm.append(stInfo);
        settingsForm.addCommand(cmdConnect);
        settingsForm.addCommand(cmdLogout);
        if (chatListCanvas != null) settingsForm.addCommand(cmdBack);
        settingsForm.addCommand(cmdExit);
        settingsForm.setCommandListener(this);
        display.setCurrent(settingsForm);
    }

    private void showExitConfirm(Displayable returnTo) {
        exitReturnScreen = returnTo;
        exitConfirmForm = new Form("Keluar WhatsApp?");
        exitConfirmForm.append(new StringItem("", "Yakin ingin keluar dari NokiaWA? Auto-Notif 2G akan berhenti."));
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

    private void doConnect() {
        String rawUrl = tfUrl.getString().trim();
        if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) {
            rawUrl = cat("http://", rawUrl);
        }
        while (rawUrl.endsWith("/")) {
            rawUrl = rawUrl.substring(0, rawUrl.length() - 1);
        }
        serverUrl = rawUrl;
        pin = tfPin.getString().trim();
        saveConfig();

        showSplash("Menghubungkan (Terenkripsi)...");
        connectInBackground();
    }

    private void connectInBackground() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText("STATUS");
                    String[] parts = splitByPipe(res);
                    if (parts.length >= 2 && "OK".equals(parts[0])) {
                        if (parts.length >= 4) {
                            try { lastEventSeq = Long.parseLong(parts[3].trim()); } catch (Exception e) {}
                        }
                        String state = parts[1];
                        if ("connected".equals(state)) {
                            syncOnline = true;
                            currentTab = 0;
                            currentPage = 1;
                            fetchChats(currentTab, currentPage);
                            startSyncLoopIfNeeded();
                        } else if ("qr".equals(state)) {
                            stopSyncLoop();
                            showQrLoginScreen();
                        } else {
                            stopSyncLoop();
                            showQrLoginScreen();
                            if (qrCanvas != null) {
                                String detail = parts.length >= 3 ? parts[2] : state;
                                qrCanvas.setMessage(cat("Status: ", detail));
                            }
                        }
                    } else {
                        showSettingsScreen();
                        stInfo.setText(cat("Gagal: ", res));
                        showAlert("Gagal", res, AlertType.ERROR, settingsForm);
                    }
                } catch (Exception e) {
                    showSettingsScreen();
                    stInfo.setText(cat("Error: ", e.toString()));
                    showAlert("Koneksi Gagal", e.toString(), AlertType.ERROR, settingsForm);
                }
            }
        }).start();
    }

    private void showQrLoginScreen() {
        if (qrCanvas == null) {
            qrCanvas = new QrCanvas();
            qrCanvas.addCommand(cmdCheckLogin);
            qrCanvas.addCommand(cmdRefreshQr);
            qrCanvas.addCommand(cmdPairMode);
            qrCanvas.addCommand(cmdSettings);
            qrCanvas.addCommand(cmdExit);
            qrCanvas.setCommandListener(this);
        }
        qrCanvas.setQrImage(null, "Memuat QR WhatsApp...");
        display.setCurrent(qrCanvas);
        fetchQrImage();
    }

    private void fetchQrImage() {
        if (qrCanvas != null) {
            qrCanvas.setMessage("Mengambil QR terbaru...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] data = rpcBytes("QR");
                    if (data.length == 0) {
                        if (qrCanvas != null) {
                            qrCanvas.setQrImage(null, "QR belum siap. Tekan # atau pakai Kode 8 Digit.");
                        }
                        return;
                    }
                    if (data.length < 32) {
                        String s = new String(data, "UTF-8");
                        if ("CONNECTED".equals(s)) {
                            currentTab = 0;
                            currentPage = 1;
                            fetchChats(currentTab, currentPage);
                            startSyncLoopIfNeeded();
                            return;
                        }
                    }
                    Image qrImg = Image.createImage(data, 0, data.length);
                    if (qrCanvas != null) {
                        qrCanvas.setQrImage(qrImg, "Scan dari WA Android | 5:Cek");
                    }
                } catch (Exception e) {
                    if (qrCanvas != null) {
                        qrCanvas.setQrImage(null, cat("Gagal QR: ", e.getMessage()));
                    }
                }
            }
        }).start();
    }

    private void showPairPhoneForm() {
        pairForm = new Form("Login Kode 8 Digit");
        tfPairPhone = new TextField("Nomor WA Anda (08...):", "", 20, TextField.PHONENUMBER);
        pairForm.append(tfPairPhone);
        pairForm.append(new StringItem("Cara:", "WA Android > Perangkat Tertaut > Tautkan dgn no. telepon."));
        pairForm.addCommand(cmdReqPair);
        pairForm.addCommand(cmdBack);
        pairForm.setCommandListener(this);
        display.setCurrent(pairForm);
    }

    private void requestPairingCode() {
        final String phone = tfPairPhone.getString().trim();
        if (phone.length() < 9) {
            showAlert("Peringatan", "Masukkan nomor WA yang benar", AlertType.WARNING, pairForm);
            return;
        }
        if (pairCodeCanvas == null) {
            pairCodeCanvas = new PairCodeCanvas();
            pairCodeCanvas.addCommand(cmdCheckLogin);
            pairCodeCanvas.addCommand(cmdBack);
            pairCodeCanvas.setCommandListener(this);
        }
        pairCodeCanvas.setCode("...", "Meminta kode ke WhatsApp...");
        display.setCurrent(pairCodeCanvas);

        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText(cat("PAIR|", phone));
                    String[] parts = splitByPipe(res);
                    if (parts.length >= 2 && "OK".equals(parts[0])) {
                        pairCodeCanvas.setCode(parts[1], "Masukkan di WA Android lalu tekan 5");
                    } else {
                        pairCodeCanvas.setCode("GAGAL", res);
                    }
                } catch (Exception e) {
                    pairCodeCanvas.setCode("ERROR", e.toString());
                }
            }
        }).start();
    }

    private void doLogoutSession() {
        stopSyncLoop();
        showSplash("Mereset sesi WhatsApp...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText("LOGOUT");
                    showAlert("Logout", res, AlertType.INFO, null);
                    try { Thread.sleep(2000); } catch (Exception e) {}
                    showQrLoginScreen();
                } catch (Exception e) {
                    showSettingsScreen();
                    showAlert("Gagal Logout", e.toString(), AlertType.ERROR, settingsForm);
                }
            }
        }).start();
    }

    // ============================================================
    // Daftar Chat & Ruang Chat
    // ============================================================
    private void fetchChats(final int tab, final int page) {
        if (busyLoading) return;
        busyLoading = true;
        currentTab = tab;
        currentPage = page < 1 ? 1 : page;

        if (chatListCanvas == null) {
            chatListCanvas = new ChatListCanvas();
            chatListCanvas.addCommand(cmdOpen);
            chatListCanvas.addCommand(cmdRefresh);
            chatListCanvas.addCommand(cmdNewChat);
            chatListCanvas.addCommand(cmdManageContacts);
            chatListCanvas.addCommand(cmdSwitchTab);
            chatListCanvas.addCommand(cmdAutoSync);
            chatListCanvas.addCommand(cmdToggleNotif);
            chatListCanvas.addCommand(cmdPickTone);
            chatListCanvas.addCommand(cmdTestNotif);
            chatListCanvas.addCommand(cmdSettings);
            chatListCanvas.addCommand(cmdLogout);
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
                    String res = rpcText(cmd);
                    Vector lines = splitLines(res);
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
                    String[] hParts = splitByPipe(header);
                    if (hParts.length >= 4) {
                        try { currentPage = Integer.parseInt(hParts[2].trim()); } catch (Exception e) {}
                        try { totalPages = Integer.parseInt(hParts[3].trim()); } catch (Exception e) {}
                    }
                    if (hParts.length >= 6) {
                        try { privUnread = Integer.parseInt(hParts[4].trim()); } catch (Exception e) {}
                        try { grpUnread = Integer.parseInt(hParts[5].trim()); } catch (Exception e) {}
                    }
                    if (hParts.length >= 7) {
                        try {
                            long seq = Long.parseLong(hParts[6].trim());
                            if (seq > lastEventSeq) lastEventSeq = seq;
                        } catch (Exception e) {}
                    }

                    Vector items = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String[] cols = splitByPipe((String) lines.elementAt(i));
                        if (cols.length >= 4) {
                            ChatItem ci = new ChatItem();
                            ci.jid = cols[0];
                            ci.name = cols[1];
                            ci.time = cols[2];
                            ci.preview = cols[3];
                            ci.isGroup = ci.jid.endsWith("@g.us");
                            ci.unread = 0;
                            if (cols.length >= 5) {
                                try { ci.unread = Integer.parseInt(cols[4].trim()); } catch (Exception e) {}
                            }
                            items.addElement(ci);
                        }
                    }
                    syncOnline = true;
                    chatListCanvas.setPageItems(items);
                } catch (Exception e) {
                    chatListCanvas.setLoading(false);
                    showAlert("Error Chat", e.toString(), AlertType.ERROR, chatListCanvas);
                } finally {
                    busyLoading = false;
                }
            }
        }).start();
    }

    private void openChatRoom(final String jid, final String name) {
        currentJid = jid;
        currentName = name;
        rawMessages.removeAllElements();
        mediaIds.removeAllElements();
        mediaTypes.removeAllElements();
        msgOffset = 0;
        hasMoreMsgs = false;

        chatCanvas = new ChatCanvas(name);
        chatCanvas.setLoadingState(true, "memuat...");
        chatCanvas.addCommand(cmdReply);
        chatCanvas.addCommand(cmdRefresh);
        chatCanvas.addCommand(cmdRecordVn);
        chatCanvas.addCommand(cmdCamera);
        chatCanvas.addCommand(cmdRenameChat);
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
                    String cmd = new StringBuffer("MSGS|").append(currentJid)
                        .append("|").append(MSGS_PER_PAGE)
                        .append("|").append(reqOffset).toString();
                    String res = rpcText(cmd);
                    Vector lines = splitLines(res);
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
                    String[] hParts = splitByPipe(header);
                    hasMoreMsgs = (hParts.length >= 3 && "1".equals(hParts[2].trim()));
                    if (hParts.length >= 4) {
                        try {
                            long seq = Long.parseLong(hParts[3].trim());
                            if (seq > lastEventSeq) lastEventSeq = seq;
                        } catch (Exception e) {}
                    }

                    Vector chunk = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String[] cols = splitByPipe((String) lines.elementAt(i));
                        if (cols.length >= 4) {
                            String[] clean = new String[7];
                            clean[0] = cols[0];
                            clean[1] = cols[1];
                            clean[2] = cols[2];
                            clean[3] = cols[3];
                            clean[4] = (cols.length >= 5) ? cols[4] : "";
                            clean[5] = (cols.length >= 6) ? cols[5] : (clean[4].length() > 0 ? "I" : "");
                            clean[6] = "0";
                            chunk.addElement(clean);
                        }
                    }

                    if (loadOlder) {
                        for (int i = 0; i < rawMessages.size(); i++) {
                            chunk.addElement(rawMessages.elementAt(i));
                        }
                        rawMessages = chunk;
                    } else {
                        rawMessages = chunk;
                    }
                    msgOffset = rawMessages.size();

                    rebuildChatDisplay(loadOlder);
                    if (chatCanvas != null) {
                        chatCanvas.setLoadingState(false, mediaIds.size() > 0 ? "5:Balas | 7:Media | #Refr" : "#Refr | 5:Balas");
                    }
                } catch (Exception e) {
                    if (chatCanvas != null) {
                        chatCanvas.setLoadingState(false, "offline | #Refr");
                    }
                    showAlert("Error Pesan", e.toString(), AlertType.ERROR, chatCanvas);
                } finally {
                    busyLoading = false;
                }
            }
        }).start();
    }

    private String[] appendPendingBubble(String text) {
        String[] pending = new String[7];
        pending[0] = "1";
        pending[1] = "Saya";
        pending[2] = "...";
        pending[3] = text;
        pending[4] = "";
        pending[5] = "";
        pending[6] = "1";
        rawMessages.addElement(pending);
        rebuildChatDisplay(false);
        return pending;
    }

    private void rebuildChatDisplay(boolean keepTop) {
        Vector displayMsgs = new Vector();
        Vector newMediaIds = new Vector();
        Vector newMediaTypes = new Vector();
        Vector newMediaLabels = new Vector();

        for (int i = 0; i < rawMessages.size(); i++) {
            String[] orig = (String[]) rawMessages.elementAt(i);
            String[] copy = new String[7];
            for (int k = 0; k < 7; k++) copy[k] = (k < orig.length && orig[k] != null) ? orig[k] : "";
            if (copy[4].length() > 0) {
                newMediaIds.addElement(copy[4]);
                String mType = copy[5].length() > 0 ? copy[5] : "I";
                newMediaTypes.addElement(mType);
                int num = newMediaIds.size();
                String tag = "Foto";
                if ("A".equals(mType)) tag = "VN";
                else if ("V".equals(mType)) tag = "Video";
                String lbl = new StringBuffer("#").append(num).append(" [").append(tag)
                    .append(" ").append(copy[2]).append("] ").append(copy[3]).toString();
                newMediaLabels.addElement(lbl);
                copy[3] = new StringBuffer("[#").append(num).append("] ").append(copy[3]).toString();
            }
            displayMsgs.addElement(copy);
        }

        mediaIds = newMediaIds;
        mediaTypes = newMediaTypes;
        mediaList = new List("Pilih Media", Choice.IMPLICIT);
        for (int i = 0; i < newMediaLabels.size(); i++) {
            mediaList.append((String) newMediaLabels.elementAt(i), null);
        }
        mediaList.setSelectCommand(cmdOpen);
        mediaList.addCommand(cmdBack);
        mediaList.setCommandListener(NokiaWAMidlet.this);

        chatCanvas.removeCommand(cmdLoadMore);
        if (hasMoreMsgs) chatCanvas.addCommand(cmdLoadMore);
        chatCanvas.removeCommand(cmdOpenMedia);
        if (mediaIds.size() > 0) chatCanvas.addCommand(cmdOpenMedia);
        chatCanvas.setMessages(displayMsgs, hasMoreMsgs, keepTop);
    }

    // ============================================================
    // Media Viewer: Foto / Stiker / Voice Note (MP3) / Video (3GP)
    // ============================================================
    private void openMediaMenu() {
        if (mediaIds.size() == 0) {
            showAlert("Info", "Tidak ada foto, VN, atau video di chat ini.", AlertType.INFO, chatCanvas);
        } else if (mediaIds.size() == 1) {
            openMediaAt(0);
        } else {
            display.setCurrent(mediaList);
        }
    }

    private void openMediaAt(int idx) {
        if (idx < 0 || idx >= mediaIds.size()) return;
        String id = (String) mediaIds.elementAt(idx);
        String type = (String) mediaTypes.elementAt(idx);
        String label = cat("#", String.valueOf(idx + 1));
        if ("A".equals(type)) {
            playVoiceNoteById(id, label);
        } else if ("V".equals(type)) {
            viewImageOrVideoThumb(id, label, true);
        } else {
            viewImageOrVideoThumb(id, label, false);
        }
    }

    private void viewImageOrVideoThumb(final String mediaId, final String label, final boolean isVideo) {
        mediaProgressPct = 0;
        if (chatCanvas != null) {
            chatCanvas.setLoadingState(true, isVideo ? "preview video..." : "mengunduh foto...");
            ensureAnimRunning();
        }
        mediaBusy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] imgBytes = rpcBytesProgress(cat("IMG|", mediaId), 1);
                    if (imgBytes.length == 0) {
                        if (isVideo) {
                            previewVideoId = mediaId;
                            previewVideoLabel = label;
                            photoForm = new Form(cat("Video ", label));
                            photoForm.append(new StringItem("Info:", "Preview tidak tersedia. Tekan 'Putar Video (3GP)' untuk mengunduh video."));
                            photoForm.addCommand(cmdPlayVideo);
                            photoForm.addCommand(cmdBack);
                            photoForm.setCommandListener(NokiaWAMidlet.this);
                            if (chatCanvas != null) chatCanvas.setLoadingState(false, "5:Balas | 7:Media | #Refr");
                            display.setCurrent(photoForm);
                            return;
                        }
                        if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        showAlert("Media", "Media sudah kadaluarsa di server (TTL 5 menit).", AlertType.WARNING, chatCanvas);
                        return;
                    }
                    Image img = Image.createImage(imgBytes, 0, imgBytes.length);
                    photoForm = new Form(cat(isVideo ? "Preview Video " : "Foto ", label));
                    photoForm.append(new ImageItem("", img, ImageItem.LAYOUT_CENTER, "Media"));
                    if (isVideo) {
                        previewVideoId = mediaId;
                        previewVideoLabel = label;
                        photoForm.append(new StringItem("", "Tekan 'Putar Video (3GP)' untuk unduh & putar (~80-180 KB)."));
                        photoForm.addCommand(cmdPlayVideo);
                    } else {
                        previewVideoId = "";
                    }
                    photoForm.addCommand(cmdBack);
                    photoForm.setCommandListener(NokiaWAMidlet.this);
                    if (chatCanvas != null) chatCanvas.setLoadingState(false, "5:Balas | 7:Media | #Refr");
                    display.setCurrent(photoForm);
                } catch (Exception e) {
                    if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                    showAlert("Gagal Media", e.toString(), AlertType.ERROR, chatCanvas);
                } finally {
                    mediaProgressPct = -1;
                    mediaBusy = false;
                }
            }
        }).start();
    }

    private void playVoiceNoteById(final String mediaId, final String label) {
        releaseAudioPlayer();
        audioForm = new Form(cat("Voice Note ", label));
        audioStatusItem = new StringItem("Status:", "Mengunduh VN terenkripsi: 0%");
        audioForm.append(audioStatusItem);
        audioForm.addCommand(cmdReplay);
        audioForm.addCommand(cmdStopMedia);
        audioForm.addCommand(cmdBack);
        audioForm.setCommandListener(this);
        display.setCurrent(audioForm);

        mediaProgressPct = 0;
        mediaBusy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] audioBytes = rpcBytesProgress(cat("AUD|", mediaId), 2);
                    if (audioBytes.length == 0) {
                        audioStatusItem.setText("Voice Note sudah kadaluarsa di server (TTL 5 menit).");
                        return;
                    }
                    lastAudioBytes = audioBytes;
                    String info = new StringBuffer("Memutar (").append(audioBytes.length / 1024).append(" KB)...").toString();
                    audioStatusItem.setText(info);
                    startAudioPlayback(audioBytes);
                } catch (Exception e) {
                    audioStatusItem.setText(cat("Gagal VN: ", e.toString()));
                } finally {
                    mediaProgressPct = -1;
                    mediaBusy = false;
                }
            }
        }).start();
    }

    private void startAudioPlayback(byte[] audioBytes) {
        if (audioBytes == null || audioBytes.length == 0) return;
        releaseAudioPlayerKeepBytes();
        try {
            ByteArrayInputStream bais = new ByteArrayInputStream(audioBytes);
            audioPlayer = Manager.createPlayer(bais, "audio/mpeg");
            audioPlayer.realize();
            audioPlayer.prefetch();
            try {
                VolumeControl vc = (VolumeControl) audioPlayer.getControl("VolumeControl");
                if (vc != null) vc.setLevel(100);
            } catch (Exception e) {}
            audioPlayer.start();
            if (audioStatusItem != null) {
                audioStatusItem.setText(new StringBuffer("Sedang diputar (").append(audioBytes.length / 1024).append(" KB).").toString());
            }
        } catch (Exception e) {
            if (audioStatusItem != null) audioStatusItem.setText(cat("Error putar: ", e.toString()));
        }
    }

    private void releaseAudioPlayerKeepBytes() {
        if (audioPlayer != null) {
            try { audioPlayer.stop(); } catch (Exception e) {}
            try { audioPlayer.close(); } catch (Exception e) {}
            audioPlayer = null;
        }
    }

    private void releaseAudioPlayer() {
        releaseAudioPlayerKeepBytes();
        lastAudioBytes = null;
    }

    private void playVideoById(final String mediaId, final String label) {
        releaseVideoPlayer();
        mediaProgressPct = 0;
        videoCanvas = new VideoPlayerCanvas(cat("Video ", label));
        videoCanvas.setLoadingState(true, "Kompres & unduh 3GP...");
        videoCanvas.addCommand(cmdReplay);
        videoCanvas.addCommand(cmdStopMedia);
        videoCanvas.addCommand(cmdBack);
        videoCanvas.setCommandListener(this);
        display.setCurrent(videoCanvas);
        ensureAnimRunning();

        mediaBusy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] vidBytes = rpcBytesProgress(cat("VID|", mediaId), 3);
                    if (vidBytes.length == 0) {
                        videoCanvas.setLoadingState(false, "Video gagal/kadaluarsa di server.");
                        return;
                    }
                    lastVideoBytes = vidBytes;
                    videoCanvas.setLoadingState(false, new StringBuffer("Memutar 3GP (").append(vidBytes.length / 1024).append(" KB)").toString());
                    startVideoPlayback(vidBytes);
                } catch (Exception e) {
                    if (videoCanvas != null) videoCanvas.setLoadingState(false, cat("Error: ", e.getMessage()));
                } finally {
                    mediaProgressPct = -1;
                    mediaBusy = false;
                }
            }
        }).start();
    }

    private void startVideoPlayback(byte[] vidBytes) {
        if (vidBytes == null || vidBytes.length == 0 || videoCanvas == null) return;
        releaseVideoPlayerKeepBytes();
        try {
            ByteArrayInputStream bais = new ByteArrayInputStream(vidBytes);
            videoPlayer = Manager.createPlayer(bais, "video/3gpp");
            videoPlayer.realize();
            videoCtrl = (VideoControl) videoPlayer.getControl("VideoControl");
            if (videoCtrl == null) {
                videoCtrl = (VideoControl) videoPlayer.getControl("javax.microedition.media.control.VideoControl");
            }
            if (videoCtrl != null) {
                videoCtrl.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, videoCanvas);
                int cw = videoCanvas.getWidth();
                int ch = videoCanvas.getHeight();
                int vw = cw - 16;
                int vh = ch - 56;
                if (vw > 176) vw = 176;
                if (vh > 144) vh = 144;
                try { videoCtrl.setDisplaySize(vw, vh); } catch (Exception e) {}
                videoCtrl.setDisplayLocation((cw - vw) / 2, 34);
                videoCtrl.setVisible(true);
            }
            videoPlayer.prefetch();
            try {
                VolumeControl vc = (VolumeControl) videoPlayer.getControl("VolumeControl");
                if (vc != null) vc.setLevel(100);
            } catch (Exception e) {}
            videoPlayer.start();
        } catch (Exception e) {
            if (videoCanvas != null) videoCanvas.setStatus(cat("Gagal putar: ", e.toString()));
        }
    }

    private void releaseVideoPlayerKeepBytes() {
        if (videoCtrl != null) {
            try { videoCtrl.setVisible(false); } catch (Exception e) {}
            videoCtrl = null;
        }
        if (videoPlayer != null) {
            try { videoPlayer.stop(); } catch (Exception e) {}
            try { videoPlayer.close(); } catch (Exception e) {}
            videoPlayer = null;
        }
    }

    private void releaseVideoPlayer() {
        releaseVideoPlayerKeepBytes();
        lastVideoBytes = null;
    }

    // ============================================================
    // Rekam & Kirim Voice Note (AMR) dari Nokia X2-02
    // ============================================================
    private void openRecordVnScreen() {
        abortRecorder();
        recordVnCanvas = new RecordVnCanvas();
        recordVnCanvas.setInfo("Tekan 5 untuk mulai rekam VN");
        recordVnCanvas.addCommand(cmdRecToggle);
        recordVnCanvas.addCommand(cmdBack);
        recordVnCanvas.setCommandListener(this);
        display.setCurrent(recordVnCanvas);
    }

    private void toggleRecordVn() {
        if (!isRecording) {
            startRecordingVn();
        } else {
            stopAndSendVn();
        }
    }

    private void startRecordingVn() {
        mediaBusy = true;
        recordVnCanvas.setInfo("Menyiapkan mikrofon...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    recOut = new ByteArrayOutputStream();
                    try {
                        recPlayer = Manager.createPlayer("capture://audio?encoding=amr");
                        recExt = "amr";
                    } catch (Exception e1) {
                        recPlayer = Manager.createPlayer("capture://audio");
                        recExt = "wav";
                    }
                    recPlayer.realize();
                    recCtrl = (RecordControl) recPlayer.getControl("RecordControl");
                    if (recCtrl == null) {
                        recCtrl = (RecordControl) recPlayer.getControl("javax.microedition.media.control.RecordControl");
                    }
                    if (recCtrl == null) {
                        throw new IOException("RecordControl tidak didukung HP ini");
                    }
                    try { recCtrl.setRecordSizeLimit(65536); } catch (Exception e) {}
                    recCtrl.setRecordStream(recOut);
                    recCtrl.startRecord();
                    recPlayer.start();
                    isRecording = true;
                    recStartMs = System.currentTimeMillis();
                    recordVnCanvas.setInfo("MEREKAM... Tekan 5 untuk Kirim");
                    // Loop update timer tampilan setiap 500ms
                    while (isRecording) {
                        recordVnCanvas.repaint();
                        try { Thread.sleep(500); } catch (Exception e) { break; }
                        if ((System.currentTimeMillis() - recStartMs) > 45000L) {
                            stopAndSendVn();
                            break;
                        }
                    }
                } catch (Exception e) {
                    abortRecorder();
                    mediaBusy = false;
                    if (recordVnCanvas != null) recordVnCanvas.setInfo(cat("Gagal rekam: ", e.toString()));
                }
            }
        }).start();
    }

    private void stopAndSendVn() {
        if (!isRecording) return;
        isRecording = false;
        if (recordVnCanvas != null) recordVnCanvas.setInfo("Mengirim VN terenkripsi...");
        new Thread(new Runnable() {
            public void run() {
                byte[] data = null;
                try {
                    if (recCtrl != null) {
                        try { recCtrl.stopRecord(); } catch (Exception e) {}
                        recCtrl.commit();
                    }
                    if (recPlayer != null) {
                        try { recPlayer.stop(); } catch (Exception e) {}
                        try { recPlayer.close(); } catch (Exception e) {}
                    }
                    if (recOut != null) data = recOut.toByteArray();
                } catch (Exception e) {
                    showAlert("Gagal Simpan VN", e.toString(), AlertType.ERROR, chatCanvas);
                    abortRecorder();
                    mediaBusy = false;
                    return;
                } finally {
                    recCtrl = null;
                    recPlayer = null;
                    recOut = null;
                }

                if (data == null || data.length < 32) {
                    mediaBusy = false;
                    showAlert("VN Kosong", "Rekaman terlalu pendek.", AlertType.WARNING, chatCanvas);
                    return;
                }
                display.setCurrent(chatCanvas);
                final String[] pending = appendPendingBubble("[Mengirim Voice Note...]");
                if (chatCanvas != null) {
                    chatCanvas.setLoadingState(true, new StringBuffer("kirim VN ").append(data.length / 1024).append("KB...").toString());
                    ensureAnimRunning();
                }
                try {
                    String hdr = new StringBuffer("SENDVN|").append(currentJid).append("|").append(recExt).toString();
                    byte[] resp = rpcBinary(hdr, data);
                    String res = new String(resp, "UTF-8");
                    if (res.startsWith("OK|")) {
                        fetchMessages(false);
                    } else {
                        pending[2] = "! Gagal";
                        pending[6] = "2";
                        rebuildChatDisplay(false);
                        if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        showAlert("Gagal Kirim VN", res, AlertType.ERROR, chatCanvas);
                    }
                } catch (Exception e) {
                    pending[2] = "! Gagal";
                    pending[6] = "2";
                    rebuildChatDisplay(false);
                    if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                    showAlert("Error Kirim VN", e.toString(), AlertType.ERROR, chatCanvas);
                } finally {
                    mediaBusy = false;
                }
            }
        }).start();
    }

    private void abortRecorder() {
        isRecording = false;
        if (recCtrl != null) {
            try { recCtrl.stopRecord(); } catch (Exception e) {}
            try { recCtrl.reset(); } catch (Exception e) {}
            recCtrl = null;
        }
        if (recPlayer != null) {
            try { recPlayer.stop(); } catch (Exception e) {}
            try { recPlayer.close(); } catch (Exception e) {}
            recPlayer = null;
        }
        recOut = null;
    }

    // ============================================================
    // Kamera Nokia X2-02 -> Kirim Foto
    // ============================================================
    private void openCameraScreen() {
        releaseCamera();
        mediaBusy = true;
        cameraCanvas = new CameraCanvas();
        cameraCanvas.setInfo("Membuka kamera...");
        cameraCanvas.addCommand(cmdSnap);
        cameraCanvas.addCommand(cmdBack);
        cameraCanvas.setCommandListener(this);
        display.setCurrent(cameraCanvas);

        new Thread(new Runnable() {
            public void run() {
                try {
                    // Nokia Series 40 (X2-02) mewajibkan capture://image agar getSnapshot() didukung
                    try {
                        camPlayer = Manager.createPlayer("capture://image");
                    } catch (Exception eImg) {
                        camPlayer = Manager.createPlayer("capture://video");
                    }
                    camPlayer.realize();
                    camCtrl = (VideoControl) camPlayer.getControl("VideoControl");
                    if (camCtrl == null) {
                        camCtrl = (VideoControl) camPlayer.getControl("javax.microedition.media.control.VideoControl");
                    }
                    if (camCtrl == null) {
                        throw new IOException("Kamera tidak didukung");
                    }
                    camCtrl.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, cameraCanvas);
                    int cw = cameraCanvas.getWidth();
                    int ch = cameraCanvas.getHeight();
                    try { camCtrl.setDisplaySize(cw - 8, ch - 46); } catch (Exception e) {}
                    camCtrl.setDisplayLocation(4, 24);
                    camCtrl.setVisible(true);
                    try { camPlayer.prefetch(); } catch (Exception e) {}
                    camPlayer.start();
                    cameraCanvas.setInfo("Tekan 5 untuk Jepret & Kirim");
                } catch (Exception e) {
                    releaseCamera();
                    mediaBusy = false;
                    showAlert("Kamera Gagal", e.toString(), AlertType.ERROR, chatCanvas);
                }
            }
        }).start();
    }

    private void snapAndSendCamera() {
        if (camCtrl == null) return;
        cameraCanvas.setInfo("Mengambil foto...");
        new Thread(new Runnable() {
            public void run() {
                byte[] jpg = null;
                Exception lastErr = null;
                String[] encodings = new String[] {
                    "encoding=jpeg&width=320&height=240",
                    "encoding=jpeg&width=640&height=480",
                    "encoding=jpeg&width=160&height=120",
                    "encoding=jpeg",
                    null
                };
                System.gc();
                for (int i = 0; i < encodings.length; i++) {
                    try {
                        jpg = camCtrl.getSnapshot(encodings[i]);
                        if (jpg != null && jpg.length >= 100) {
                            break;
                        }
                    } catch (Exception ex) {
                        lastErr = ex;
                    }
                }
                if (jpg == null && lastErr != null) {
                    releaseCamera();
                    mediaBusy = false;
                    showAlert("Jepret Gagal", lastErr.toString(), AlertType.ERROR, chatCanvas);
                    return;
                }
                // Tutup kamera SEBELUM enkripsi agar RAM X2-02 lega
                releaseCamera();
                if (jpg == null || jpg.length < 100) {
                    mediaBusy = false;
                    showAlert("Foto Kosong", "Gagal menangkap gambar.", AlertType.WARNING, chatCanvas);
                    return;
                }
                display.setCurrent(chatCanvas);
                final String[] pending = appendPendingBubble("[Mengirim Foto Kamera...]");
                if (chatCanvas != null) {
                    chatCanvas.setLoadingState(true, new StringBuffer("kirim foto ").append(jpg.length / 1024).append("KB...").toString());
                    ensureAnimRunning();
                }
                try {
                    String hdr = new StringBuffer("SENDIMG|").append(currentJid).append("|").toString();
                    byte[] resp = rpcBinary(hdr, jpg);
                    String res = new String(resp, "UTF-8");
                    if (res.startsWith("OK|")) {
                        fetchMessages(false);
                    } else {
                        pending[2] = "! Gagal";
                        pending[6] = "2";
                        rebuildChatDisplay(false);
                        if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        showAlert("Gagal Kirim Foto", res, AlertType.ERROR, chatCanvas);
                    }
                } catch (Exception e) {
                    pending[2] = "! Gagal";
                    pending[6] = "2";
                    rebuildChatDisplay(false);
                    if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                    showAlert("Error Kirim Foto", e.toString(), AlertType.ERROR, chatCanvas);
                } finally {
                    mediaBusy = false;
                }
            }
        }).start();
    }

    private void releaseCamera() {
        if (camCtrl != null) {
            try { camCtrl.setVisible(false); } catch (Exception e) {}
            camCtrl = null;
        }
        if (camPlayer != null) {
            try { camPlayer.stop(); } catch (Exception e) {}
            try { camPlayer.close(); } catch (Exception e) {}
            camPlayer = null;
        }
    }

    // ============================================================
    // Balas Teks & Chat Baru
    // ============================================================
    private void showReplyBox() {
        replyBox = new TextBox(cat("Kirim ke ", currentName), "", 300, TextField.ANY);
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
        final String[] pending = appendPendingBubble(text);
        if (chatCanvas != null) {
            chatCanvas.setLoadingState(true, "mengirim...");
            ensureAnimRunning();
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("SEND|").append(currentJid).append("|").append(text).toString();
                    String res = rpcText(cmd);
                    if (res.startsWith("OK|")) {
                        fetchMessages(false);
                    } else {
                        pending[2] = "! Gagal";
                        pending[6] = "2";
                        rebuildChatDisplay(false);
                        if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                        showAlert("Gagal Kirim", res, AlertType.ERROR, chatCanvas);
                    }
                } catch (Exception e) {
                    pending[2] = "! Gagal";
                    pending[6] = "2";
                    rebuildChatDisplay(false);
                    if (chatCanvas != null) chatCanvas.setLoadingState(false, "#Refr | 5:Balas");
                    showAlert("Error Kirim", e.toString(), AlertType.ERROR, chatCanvas);
                }
            }
        }).start();
    }

    // ============================================================
    // Kelola Kontak & Ubah Nama Langsung di NokiaWA
    // ============================================================
    private void showManageContactsScreen() {
        if (chatListCanvas != null) {
            chatListCanvas.setLoading(true);
            ensureAnimRunning();
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText("CONTACTS");
                    Vector lines = splitLines(res);
                    if (chatListCanvas != null) chatListCanvas.setLoading(false);
                    manageContactList = new List("Kelola Kontak", Choice.IMPLICIT);
                    manageJids.removeAllElements();
                    manageNames.removeAllElements();

                    manageJids.addElement("__ADD__");
                    manageNames.addElement("");
                    manageContactList.append("[+ Tambah Kontak Baru]", null);

                    if (lines.size() > 0 && ((String) lines.elementAt(0)).startsWith("OK|")) {
                        for (int i = 1; i < lines.size(); i++) {
                            String[] cols = splitByPipe((String) lines.elementAt(i));
                            if (cols.length >= 2) {
                                String id = cols[0];
                                String nm = cols[1];
                                String bare = cols.length >= 3 ? cols[2] : id;
                                manageJids.addElement(id);
                                manageNames.addElement(nm);
                                String lbl = nm.equals(bare) ? nm : new StringBuffer(nm).append(" (").append(bare).append(")").toString();
                                manageContactList.append(lbl, null);
                            }
                        }
                    }
                    manageContactList.setSelectCommand(cmdOpen);
                    manageContactList.addCommand(cmdBack);
                    manageContactList.setCommandListener(NokiaWAMidlet.this);
                    display.setCurrent(manageContactList);
                } catch (Exception e) {
                    if (chatListCanvas != null) chatListCanvas.setLoading(false);
                    showAlert("Error Kontak", e.toString(), AlertType.ERROR, chatListCanvas);
                }
            }
        }).start();
    }

    private void showEditContactForm(String jid, String currentAlias, Displayable backTo) {
        editingJid = jid == null ? "" : jid;
        editReturnScreen = backTo;
        editContactForm = new Form(editingJid.length() == 0 ? "Tambah Kontak" : "Edit Nama Kontak");
        if (editingJid.length() == 0) {
            tfEditPhone = new TextField("Nomor WA (08...):", "", 25, TextField.PHONENUMBER);
            editContactForm.append(tfEditPhone);
        } else {
            tfEditPhone = null;
            int at = editingJid.indexOf('@');
            String bare = at > 0 ? editingJid.substring(0, at) : editingJid;
            editContactForm.append(new StringItem("ID / Nomor:", bare));
        }
        tfEditName = new TextField("Nama Tampil:", currentAlias == null ? "" : currentAlias, 36, TextField.ANY);
        editContactForm.append(tfEditName);
        editContactForm.addCommand(cmdSaveContact);
        if (editingJid.length() > 0) editContactForm.addCommand(cmdDelContact);
        editContactForm.addCommand(cmdBack);
        editContactForm.setCommandListener(this);
        display.setCurrent(editContactForm);
    }

    private void saveEditedContact() {
        final String target = editingJid.length() > 0 ? editingJid : (tfEditPhone != null ? tfEditPhone.getString().trim() : "");
        final String newName = tfEditName != null ? tfEditName.getString().replace('|', ' ').replace('\r', ' ').replace('\n', ' ').trim() : "";
        if (target.length() == 0 || newName.length() == 0) {
            showAlert("Peringatan", "Nomor/ID dan nama wajib diisi.", AlertType.WARNING, editContactForm);
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("SAVECONTACT|").append(target).append("|").append(newName).toString();
                    String res = rpcText(cmd);
                    if (res.startsWith("OK|")) {
                        if (editReturnScreen == chatCanvas && chatCanvas != null) {
                            currentName = newName;
                            chatCanvas.setChatTitle(newName);
                            showAlert("Tersimpan", cat("Nama diubah: ", newName), AlertType.INFO, chatCanvas);
                        } else {
                            showManageContactsScreen();
                        }
                    } else {
                        showAlert("Gagal Simpan", res, AlertType.ERROR, editContactForm);
                    }
                } catch (Exception e) {
                    showAlert("Error Simpan", e.toString(), AlertType.ERROR, editContactForm);
                }
            }
        }).start();
    }

    private void deleteEditedContactAlias() {
        if (editingJid.length() == 0) return;
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText(cat("DELCONTACT|", editingJid));
                    if (res.startsWith("OK|")) {
                        String[] p = splitByPipe(res);
                        String fallbackName = p.length >= 2 ? p[1] : editingJid;
                        if (editReturnScreen == chatCanvas && chatCanvas != null) {
                            currentName = fallbackName;
                            chatCanvas.setChatTitle(fallbackName);
                            showAlert("Direset", cat("Nama kembali: ", fallbackName), AlertType.INFO, chatCanvas);
                        } else {
                            showManageContactsScreen();
                        }
                    } else {
                        showAlert("Gagal Reset", res, AlertType.ERROR, editContactForm);
                    }
                } catch (Exception e) {
                    showAlert("Error", e.toString(), AlertType.ERROR, editContactForm);
                }
            }
        }).start();
    }

    private void showContactsPicker() {
        chatListCanvas.setLoading(true);
        ensureAnimRunning();
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText("CONTACTS");
                    Vector lines = splitLines(res);
                    chatListCanvas.setLoading(false);
                    contactList = new List("Pilih Kontak", Choice.IMPLICIT);
                    contactJids.removeAllElements();
                    contactNames.removeAllElements();

                    contactJids.addElement("__MANUAL__");
                    contactNames.addElement("Ketik Nomor");
                    contactList.append("[+ Ketik Nomor Manual]", null);

                    if (lines.size() > 0 && ((String) lines.elementAt(0)).startsWith("OK|")) {
                        for (int i = 1; i < lines.size(); i++) {
                            String[] cols = splitByPipe((String) lines.elementAt(i));
                            if (cols.length >= 2) {
                                contactJids.addElement(cols[0]);
                                contactNames.addElement(cols[1]);
                                contactList.append(cols[1], null);
                            }
                        }
                    }
                    contactList.setSelectCommand(cmdOpen);
                    contactList.addCommand(cmdBack);
                    contactList.setCommandListener(NokiaWAMidlet.this);
                    display.setCurrent(contactList);
                } catch (Exception e) {
                    chatListCanvas.setLoading(false);
                    showNewChatForm();
                }
            }
        }).start();
    }

    private void showNewChatForm() {
        newChatForm = new Form("Chat Baru");
        tfNewNumber = new TextField("Nomor WA (mis. 0812...):", "", 25, TextField.PHONENUMBER);
        newChatForm.append(tfNewNumber);
        newChatForm.addCommand(cmdStartChat);
        newChatForm.addCommand(cmdBack);
        newChatForm.setCommandListener(this);
        display.setCurrent(newChatForm);
    }

    // ============================================================
    // Command Listener
    // ============================================================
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
        } else if (c == cmdConnect) {
            doConnect();
        } else if (c == cmdSettings) {
            showSettingsScreen();
        } else if (c == cmdLogout) {
            doLogoutSession();
        } else if (c == cmdCheckLogin) {
            showSplash("Memeriksa login WhatsApp...");
            connectInBackground();
        } else if (c == cmdRefreshQr) {
            fetchQrImage();
        } else if (c == cmdPairMode) {
            showPairPhoneForm();
        } else if (c == cmdReqPair) {
            requestPairingCode();
        } else if (c == cmdRefresh) {
            if (d == chatListCanvas) fetchChats(currentTab, 1);
            else if (d == chatCanvas) fetchMessages(false);
        } else if (c == cmdSwitchTab && d == chatListCanvas) {
            fetchChats(currentTab == 0 ? 1 : 0, 1);
        } else if (c == cmdAutoSync) {
            autoSyncMode = (autoSyncMode + 1) % 3;
            saveConfig();
            stopSyncLoop();
            startSyncLoopIfNeeded();
            showAlert("Auto-Notif 2G", cat("Mode: ", getSyncModeLabel()), AlertType.INFO, chatListCanvas);
        } else if (c == cmdToggleNotif) {
            notifEnabled = !notifEnabled;
            saveConfig();
            showAlert("Notifikasi", notifEnabled ? "Bunyi & Getar: AKTIF" : "Bunyi & Getar: SENYAP", AlertType.INFO, chatListCanvas);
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
                openChatRoom(sel.jid, sel.name);
            }
        } else if ((c == cmdOpen || c == List.SELECT_COMMAND) && d == mediaList) {
            int idx = mediaList.getSelectedIndex();
            openMediaAt(idx);
        } else if (c == cmdNewChat) {
            showContactsPicker();
        } else if (c == cmdManageContacts) {
            showManageContactsScreen();
        } else if ((c == cmdOpen || c == List.SELECT_COMMAND) && d == manageContactList) {
            int idx = manageContactList.getSelectedIndex();
            if (idx >= 0 && idx < manageJids.size()) {
                String jid = (String) manageJids.elementAt(idx);
                String name = (String) manageNames.elementAt(idx);
                if ("__ADD__".equals(jid)) showEditContactForm("", "", manageContactList);
                else showEditContactForm(jid, name, manageContactList);
            }
        } else if (c == cmdRenameChat && d == chatCanvas) {
            showEditContactForm(currentJid, currentName, chatCanvas);
        } else if (c == cmdSaveContact && d == editContactForm) {
            saveEditedContact();
        } else if (c == cmdDelContact && d == editContactForm) {
            deleteEditedContactAlias();
        } else if ((c == cmdOpen || c == List.SELECT_COMMAND) && d == contactList) {
            int idx = contactList.getSelectedIndex();
            if (idx >= 0 && idx < contactJids.size()) {
                String jid = (String) contactJids.elementAt(idx);
                String name = (String) contactNames.elementAt(idx);
                if ("__MANUAL__".equals(jid)) showNewChatForm();
                else openChatRoom(jid, name);
            }
        } else if (c == cmdStartChat) {
            String num = tfNewNumber.getString().trim();
            if (num.length() > 0) openChatRoom(num, num);
        } else if (c == cmdReply) {
            showReplyBox();
        } else if (c == cmdOpenMedia) {
            openMediaMenu();
        } else if (c == cmdPlayVideo && previewVideoId.length() > 0) {
            playVideoById(previewVideoId, previewVideoLabel);
        } else if (c == cmdReplay) {
            if (d == audioForm) startAudioPlayback(lastAudioBytes);
            else if (d == videoCanvas) startVideoPlayback(lastVideoBytes);
        } else if (c == cmdStopMedia) {
            if (d == audioForm) {
                releaseAudioPlayerKeepBytes();
                if (audioStatusItem != null) audioStatusItem.setText("Berhenti. Tekan 'Putar Ulang'.");
            } else if (d == videoCanvas) {
                releaseVideoPlayerKeepBytes();
                if (videoCanvas != null) videoCanvas.setStatus("Berhenti. Tekan 'Putar Ulang'.");
            }
        } else if (c == cmdRecordVn) {
            openRecordVnScreen();
        } else if (c == cmdRecToggle && d == recordVnCanvas) {
            toggleRecordVn();
        } else if (c == cmdCamera) {
            openCameraScreen();
        } else if (c == cmdSnap && d == cameraCanvas) {
            snapAndSendCamera();
        } else if (c == cmdSend) {
            sendCurrentReply();
        } else if (c == cmdBack) {
            if (d == pairForm || d == pairCodeCanvas) {
                showQrLoginScreen();
            } else if (d == settingsForm && chatListCanvas != null) {
                display.setCurrent(chatListCanvas);
            } else if (d == chatCanvas) {
                display.setCurrent(chatListCanvas);
                fetchChats(currentTab, 1);
            } else if (d == newChatForm || d == contactList || d == manageContactList || d == toneList) {
                display.setCurrent(chatListCanvas);
                if (d == manageContactList) fetchChats(currentTab, currentPage);
            } else if (d == editContactForm) {
                if (editReturnScreen != null) display.setCurrent(editReturnScreen);
                else display.setCurrent(chatListCanvas);
            } else if (d == audioForm) {
                releaseAudioPlayer();
                display.setCurrent(chatCanvas);
            } else if (d == videoCanvas) {
                releaseVideoPlayer();
                display.setCurrent(chatCanvas);
            } else if (d == recordVnCanvas) {
                abortRecorder();
                mediaBusy = false;
                display.setCurrent(chatCanvas);
            } else if (d == cameraCanvas) {
                releaseCamera();
                mediaBusy = false;
                display.setCurrent(chatCanvas);
            } else if (d == replyBox || d == photoForm || d == mediaList) {
                display.setCurrent(chatCanvas);
            }
        }
    }

    // ============================================================
    // Transport RPC Terenkripsi (ChaCha20 + HMAC-SHA256)
    // ============================================================
    private String rpcText(String cmd) throws IOException {
        byte[] plain = rpcBytes(cmd);
        return new String(plain, "UTF-8");
    }

    private byte[] rpcBytes(String cmd) throws IOException {
        return rpcBinary(cmd, null);
    }

    private byte[] rpcBytesProgress(String cmd, int progressTarget) throws IOException {
        return doEncryptedPost(cmd.getBytes("UTF-8"), false, progressTarget);
    }

    private byte[] rpcBinary(String headerLine, byte[] binaryPayload) throws IOException {
        byte[] hdrBytes = headerLine.getBytes("UTF-8");
        byte[] reqPlain;
        if (binaryPayload != null && binaryPayload.length > 0) {
            reqPlain = new byte[hdrBytes.length + 1 + binaryPayload.length];
            System.arraycopy(hdrBytes, 0, reqPlain, 0, hdrBytes.length);
            reqPlain[hdrBytes.length] = (byte) '\n';
            System.arraycopy(binaryPayload, 0, reqPlain, hdrBytes.length + 1, binaryPayload.length);
        } else {
            reqPlain = hdrBytes;
        }
        return doEncryptedPost(reqPlain, false, 0);
    }

    private String rpcTextForSync(String cmd) throws IOException {
        byte[] plain = doEncryptedPost(cmd.getBytes("UTF-8"), true, 0);
        return new String(plain, "UTF-8");
    }

    private byte[] doEncryptedPost(byte[] reqPlain, boolean trackAsSync, int progressTarget) throws IOException {
        HttpConnection conn = null;
        OutputStream os = null;
        InputStream is = null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            byte[] reqEnc = CryptoUtil.encryptPacket(pin, reqPlain);

            conn = (HttpConnection) Connector.open(cat(serverUrl, "/j2me/rpc"), Connector.READ_WRITE, true);
            if (trackAsSync) activeSyncConn = conn;
            conn.setRequestMethod(HttpConnection.POST);
            conn.setRequestProperty("Connection", "close");
            conn.setRequestProperty("User-Agent", "NokiaX2-02/2.0 Profile/MIDP-2.1 Configuration/CLDC-1.1");
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("Content-Length", String.valueOf(reqEnc.length));
            os = conn.openOutputStream();
            os.write(reqEnc);
            os.close();
            os = null;

            int code = conn.getResponseCode();
            if (code == 401) {
                throw new IOException("PIN/Kunci salah (401)");
            }
            if (code == 429) {
                throw new IOException("Terlalu banyak salah PIN, diblokir 15 mnt (429)");
            }
            if (code >= 400) {
                throw new IOException(cat("HTTP Error ", String.valueOf(code)));
            }

            long totalLen = conn.getLength();
            is = conn.openInputStream();
            byte[] buf = new byte[1024];
            int len;
            long readTotal = 0L;
            int lastShownPct = -1;
            while ((len = is.read(buf)) != -1) {
                baos.write(buf, 0, len);
                readTotal += len;
                if (progressTarget > 0 && totalLen > 0) {
                    int pct = (int) ((readTotal * 100L) / totalLen);
                    if (pct > 100) pct = 100;
                    if (pct >= lastShownPct + 5 || pct == 100) {
                        lastShownPct = pct;
                        mediaProgressPct = pct;
                        if (progressTarget == 1 && chatCanvas != null) {
                            chatCanvas.setStatus(new StringBuffer("mengunduh ").append(pct).append("%...").toString());
                        } else if (progressTarget == 2 && audioStatusItem != null) {
                            audioStatusItem.setText(new StringBuffer("Mengunduh VN: ").append(pct).append("%...").toString());
                        } else if (progressTarget == 3 && videoCanvas != null) {
                            videoCanvas.setStatus(new StringBuffer("Mengunduh 3GP: ").append(pct).append("%").toString());
                        }
                    }
                }
            }
            byte[] respEnc = baos.toByteArray();
            byte[] respPlain = CryptoUtil.decryptPacket(pin, respEnc);
            if (respPlain == null) {
                throw new IOException("Dekripsi/MAC gagal");
            }
            return respPlain;
        } finally {
            if (trackAsSync && activeSyncConn == conn) activeSyncConn = null;
            if (os != null) try { os.close(); } catch (Exception e) {}
            if (is != null) try { is.close(); } catch (Exception e) {}
            if (conn != null) try { conn.close(); } catch (Exception e) {}
        }
    }

    private static Vector splitLines(String s) {
        Vector v = new Vector();
        if (s == null || s.length() == 0) return v;
        int start = 0;
        int len = s.length();
        for (int i = 0; i < len; i++) {
            char ch = s.charAt(i);
            if (ch == '\n' || ch == '\r') {
                if (i > start) v.addElement(s.substring(start, i));
                start = i + 1;
            }
        }
        if (start < len) v.addElement(s.substring(start));
        return v;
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

    private static String fitText(String s, Font f, int maxW) {
        if (s == null) return "";
        if (f.stringWidth(s) <= maxW) return s;
        int len = s.length();
        while (len > 0 && f.stringWidth(cat(s.substring(0, len), "...")) > maxW) {
            len--;
        }
        return cat(s.substring(0, len), "...");
    }

    // ============================================================
    // UI Canvases
    // ============================================================
    private static class ChatItem {
        String jid;
        String name;
        String time;
        String preview;
        boolean isGroup;
        int unread;
    }

    private class ChatListCanvas extends Canvas {
        private Vector pageItems = new Vector();
        private int selected = 0;
        private int topIndex = 0;
        private boolean loading = false;

        private final Font fHeader = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
        private final Font fName = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setLoading(boolean l) {
            this.loading = l;
            repaint();
        }

        void setPageItems(Vector newItems) {
            this.pageItems = newItems;
            this.loading = false;
            this.selected = 0;
            this.topIndex = 0;
            repaint();
        }

        ChatItem getSelected() {
            if (selected >= 0 && selected < pageItems.size()) {
                return (ChatItem) pageItems.elementAt(selected);
            }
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
                    openChatRoom(sel.jid, sel.name);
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
            // Titik indikator status sync/koneksi: hijau=online, kuning=manual, merah=putus
            g.setColor(syncOnline ? 0x25D366 : (autoSyncMode == 2 ? 0xFFD54F : 0xEF5350));
            g.fillArc(6, 9, 8, 8, 0, 360);
            g.setColor(0xFFFFFF);
            g.setFont(fHeader);
            g.drawString("WhatsApp 2G", 18, 3, Graphics.TOP | Graphics.LEFT);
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
            String tab0 = privUnread > 0
                ? new StringBuffer("CHAT (").append(privUnread).append(")").toString()
                : "CHAT";
            String tab1 = grpUnread > 0
                ? new StringBuffer("GRUP (").append(grpUnread).append(")").toString()
                : "GRUP";

            g.setFont(fName);
            g.setColor(currentTab == 0 ? 0xFFFFFF : 0xA5D6A7);
            g.drawString(tab0, halfW / 2, titleH + 4, Graphics.TOP | Graphics.HCENTER);
            g.setColor(currentTab == 1 ? 0xFFFFFF : 0xA5D6A7);
            g.drawString(tab1, halfW + (halfW / 2), titleH + 4, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0x25D366);
            if (currentTab == 0) g.fillRect(4, headerH - 3, halfW - 8, 3);
            else g.fillRect(halfW + 4, headerH - 3, halfW - 8, 3);

            if (loading) {
                drawLoadingBar(g, w, headerH, -1);
            }

            if (pageItems.size() == 0) {
                g.setColor(0x667781);
                g.setFont(fSub);
                String emptyMsg = loading ? "Memuat chat..."
                    : (currentTab == 0 ? "Belum ada chat pribadi." : "Belum ada grup.");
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

        void setChatTitle(String t) { this.title = t; repaint(); }
        void setStatus(String s) { this.status = s; repaint(); }
        void setLoadingState(boolean l, String s) {
            this.loading = l;
            this.status = s;
            repaint();
        }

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
                if (cols.length >= 7) {
                    if ("1".equals(cols[6])) b.pendingState = 1;
                    else if ("2".equals(cols[6])) b.pendingState = 2;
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
            if (keyCode == KEY_NUM7) { openMediaMenu(); return; }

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
                drawLoadingBar(g, w, headerH, mediaProgressPct);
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

    private class VideoPlayerCanvas extends Canvas {
        private String title;
        private String status = "Memuat...";
        boolean loading = false;
        private final Font fHdr = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        VideoPlayerCanvas(String title) { this.title = title; }
        void setStatus(String s) { this.status = s; repaint(); }
        void setLoadingState(boolean l, String s) {
            this.loading = l;
            this.status = s;
            repaint();
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0x111111);
            g.fillRect(0, 0, w, h);

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, 24);
            g.setColor(0xFFFFFF);
            g.setFont(fHdr);
            g.drawString(title, w / 2, 4, Graphics.TOP | Graphics.HCENTER);

            if (loading) {
                int cy = h / 2 - 12;
                drawMiniSpinner(g, w / 2, cy - 16, 10, 0x25D366);
                int bw = w - 48;
                int bx = 24;
                int by = cy + 6;
                g.setColor(0x333333);
                g.fillRoundRect(bx, by, bw, 8, 4, 4);
                g.setColor(0x25D366);
                if (mediaProgressPct > 0) {
                    int p = mediaProgressPct > 100 ? 100 : mediaProgressPct;
                    g.fillRoundRect(bx, by, (bw * p) / 100, 8, 4, 4);
                } else {
                    int sw = bw / 3;
                    int pos = (animTick * 12) % (bw + sw) - sw;
                    int x1 = pos < 0 ? 0 : pos;
                    int x2 = pos + sw > bw ? bw : pos + sw;
                    if (x2 > x1) g.fillRect(bx + x1, by, x2 - x1, 8);
                }
            }

            g.setColor(0xA5D6A7);
            g.setFont(fSub);
            g.drawString(fitText(status, fSub, w - 12), w / 2, h - 20, Graphics.TOP | Graphics.HCENTER);
        }
    }

    private class RecordVnCanvas extends Canvas {
        private String info = "";
        private final Font fBig = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_LARGE);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setInfo(String s) { this.info = s; repaint(); }

        protected void keyPressed(int keyCode) {
            int action = getGameAction(keyCode);
            if (action == FIRE || keyCode == KEY_NUM5) {
                toggleRecordVn();
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0xFFFFFF);
            g.fillRect(0, 0, w, h);

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, 26);
            g.setColor(0xFFFFFF);
            g.setFont(fSub);
            g.drawString(cat("Rekam VN -> ", fitText(currentName, fSub, w - 95)), w / 2, 5, Graphics.TOP | Graphics.HCENTER);

            int cy = h / 2 - 20;
            g.setColor(isRecording ? 0xD32F2F : 0x25D366);
            g.fillArc((w - 54) / 2, cy - 27, 54, 54, 0, 360);
            g.setColor(0xFFFFFF);
            g.setFont(fBig);
            g.drawString(isRecording ? "REC" : "MIC", w / 2, cy - 10, Graphics.TOP | Graphics.HCENTER);

            if (isRecording) {
                long sec = (System.currentTimeMillis() - recStartMs) / 1000L;
                g.setColor(0xD32F2F);
                g.setFont(fBig);
                g.drawString(new StringBuffer().append(sec).append(" detik").toString(), w / 2, cy + 38, Graphics.TOP | Graphics.HCENTER);
            }

            g.setColor(0x333333);
            g.setFont(fSub);
            g.drawString(fitText(info, fSub, w - 16), w / 2, cy + 68, Graphics.TOP | Graphics.HCENTER);
        }
    }

    private class CameraCanvas extends Canvas {
        private String info = "";
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setInfo(String s) { this.info = s; repaint(); }

        protected void keyPressed(int keyCode) {
            int action = getGameAction(keyCode);
            if (action == FIRE || keyCode == KEY_NUM5) {
                snapAndSendCamera();
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0x000000);
            g.fillRect(0, 0, w, h);

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, 22);
            g.setColor(0xFFFFFF);
            g.setFont(fSub);
            g.drawString("Kamera NokiaWA", w / 2, 3, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0xA5D6A7);
            g.drawString(fitText(info, fSub, w - 12), w / 2, h - 18, Graphics.TOP | Graphics.HCENTER);
        }
    }

    private class QrCanvas extends Canvas {
        private Image qrImg;
        private String msg = "Memuat QR...";
        private final Font fHdr = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setQrImage(Image img, String m) {
            this.qrImg = img;
            this.msg = m;
            repaint();
        }

        void setMessage(String m) {
            this.msg = m;
            repaint();
        }

        protected void keyPressed(int keyCode) {
            if (keyCode == KEY_POUND) { fetchQrImage(); return; }
            int action = getGameAction(keyCode);
            if (action == FIRE || keyCode == KEY_NUM5) {
                showSplash("Memeriksa login WhatsApp...");
                connectInBackground();
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int headerH = 24;
            int footerH = 22;

            g.setColor(0xFFFFFF);
            g.fillRect(0, 0, w, h);

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, headerH);
            g.setColor(0xFFFFFF);
            g.setFont(fHdr);
            g.drawString("Login WA (Scan QR)", w / 2, 4, Graphics.TOP | Graphics.HCENTER);

            if (qrImg != null) {
                int availH = h - headerH - footerH;
                int y = headerH + (availH - qrImg.getHeight()) / 2;
                if (y < headerH + 2) y = headerH + 2;
                g.drawImage(qrImg, w / 2, y, Graphics.TOP | Graphics.HCENTER);
            } else {
                g.setColor(0x111B21);
                g.setFont(fSub);
                g.drawString(msg, w / 2, h / 2 - 8, Graphics.TOP | Graphics.HCENTER);
            }

            g.setColor(0xF0F2F5);
            g.fillRect(0, h - footerH, w, footerH);
            g.setColor(0x075E54);
            g.setFont(fSub);
            g.drawString(fitText(msg, fSub, w - 8), w / 2, h - footerH + 3, Graphics.TOP | Graphics.HCENTER);
        }
    }

    private class PairCodeCanvas extends Canvas {
        private String code = "...";
        private String hint = "";
        private final Font fBig = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_LARGE);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setCode(String c, String h) {
            this.code = c;
            this.hint = h;
            repaint();
        }

        protected void keyPressed(int keyCode) {
            int action = getGameAction(keyCode);
            if (action == FIRE || keyCode == KEY_NUM5) {
                showSplash("Memeriksa login WhatsApp...");
                connectInBackground();
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0xFFFFFF);
            g.fillRect(0, 0, w, h);

            g.setColor(0x075E54);
            g.fillRect(0, 0, w, 28);
            g.setColor(0xFFFFFF);
            g.setFont(fSub);
            g.drawString("Kode Pairing 8 Digit", w / 2, 6, Graphics.TOP | Graphics.HCENTER);

            int cy = h / 2 - 16;
            g.setColor(0xE8F5E9);
            g.fillRoundRect(16, cy - 8, w - 32, 42, 10, 10);
            g.setColor(0x075E54);
            g.drawRoundRect(16, cy - 8, w - 32, 42, 10, 10);
            g.setFont(fBig);
            g.drawString(code, w / 2, cy + 4, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0x333333);
            g.setFont(fSub);
            g.drawString(fitText(hint, fSub, w - 16), w / 2, cy + 48, Graphics.TOP | Graphics.HCENTER);
            g.setColor(0x667781);
            g.drawString("Tekan 5 setelah menautkan", w / 2, cy + 68, Graphics.TOP | Graphics.HCENTER);
        }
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
            g.drawString("WhatsApp", w / 2, cy + 10, Graphics.TOP | Graphics.HCENTER);

            g.setColor(0x667781);
            g.setFont(fSub);
            g.drawString(fitText(status, fSub, w - 16), w / 2, cy + 38, Graphics.TOP | Graphics.HCENTER);

            // Animasi spinner + bar loading di splash screen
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
