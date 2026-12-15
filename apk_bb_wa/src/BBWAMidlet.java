import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Hashtable;
import java.util.Vector;
import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
import javax.microedition.lcdui.Alert;
import javax.microedition.lcdui.AlertType;
import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Choice;
import javax.microedition.lcdui.ChoiceGroup;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Form;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.VideoControl;
import javax.microedition.midlet.MIDlet;
import javax.microedition.rms.RecordStore;

/**
 * WokaBBWA — Klien WhatsApp Bridge khusus BlackBerry Bold 9900 (Dakota / BBOS 7)
 * Kompatibel penuh dengan server Android com.woka.waserver (POST /j2me/rpc ChaCha20 + HMAC-SHA256).
 *
 * Fitur utama BB 9900:
 * - Koneksi tanpa BIS: Auto (Wi-Fi -> Direct TCP), Wi-Fi (;interface=wifi), Direct TCP (;deviceside=true[;apn=...]), Standar.
 * - True Multitasking / Minimize ke Background dengan long-poll SYNC + getar/suara/lampu notifikasi.
 * - Layar landscape 640x480 adaptif: Touchscreen penuh (tap & drag scroll), Optical Trackpad, dan keyboard fisik QWERTY.
 * - Kirim & terima pesan teks, foto kamera, pairing 8 digit, manajemen kontak.
 */
public class BBWAMidlet extends MIDlet implements CommandListener {

    private static final String RMS_NAME = "WokaBBWA_Cfg1";
    private static final int CHATS_PER_PAGE = 8;
    private static final int MSGS_PER_PAGE = 14;
    private static final int MAX_INLINE_THUMBS = 12;

    private static final int CONN_AUTO = 0;
    private static final int CONN_WIFI = 1;
    private static final int CONN_TCP = 2;
    private static final int CONN_STD = 3;

    // Warna tema WhatsApp elegan untuk layar tajam 640x480 BB 9900
    private static final int COL_HEADER = 0x075E54;
    private static final int COL_HEADER_DARK = 0x05463E;
    private static final int COL_TAB_BAR = 0x0B6B5F;
    private static final int COL_ACCENT = 0x25D366;
    private static final int COL_BG_LIST = 0xFFFFFF;
    private static final int COL_BG_CHAT = 0xECE5DD;
    private static final int COL_ROW_SEL = 0xE6F7F2;
    private static final int COL_BUBBLE_ME = 0xDCF8C6;
    private static final int COL_BUBBLE_OTHER = 0xFFFFFF;
    private static final int COL_BUBBLE_BORDER = 0xCFD8DC;
    private static final int COL_TEXT_DARK = 0x111B21;
    private static final int COL_TEXT_SUB = 0x54656F;
    private static final int COL_DIVIDER = 0xE2E8EC;
    private static final int COL_FOOTER = 0xF0F2F5;

    private static final int[] AVATAR_COLORS = new int[] {
        0x128C7E, 0x0284C7, 0x7C3AED, 0xDB2777, 0xD97706, 0x059669, 0x4F46E5, 0xDC2626
    };

    private Display display;
    private boolean started = false;
    private volatile boolean exiting = false;

    // Konfigurasi tersimpan di RMS
    private String serverUrl = "http://nokia-ardi.wokaproject.id";
    private String pin = "1234";
    private int connMode = CONN_AUTO;
    private String customApn = "";
    private boolean notifyEnabled = true;
    private boolean wakeOnBgMsg = true;
    private volatile boolean inBackground = false;

    // Cache transport terakhir yang sukses agar Auto-mode cepat
    private volatile boolean preferTcpInAuto = false;
    private volatile String activeTransportLabel = "AUTO";

    // State WA & Sync
    private volatile String waState = "disconnected";
    private volatile String waInfo = "Menghubungkan...";
    private volatile int lastEventSeq = 0;
    private volatile int privUnread = 0;
    private volatile int grpUnread = 0;
    private volatile boolean syncRunning = false;
    private volatile HttpConnection activeSyncConn = null;

    // State List & Chat aktif
    private int activeTab = 0; // 0=Chat, 1=Grup, 2=Kontak
    private int currentPage = 1;
    private int totalPages = 1;
    private Vector chatItems = new Vector();    // ChatItem
    private Vector contactItems = new Vector(); // ContactItem

    private String currentJid = "";
    private String currentTitle = "";
    private Vector msgItems = new Vector();     // MsgItem
    private int msgOffset = 0;
    private boolean msgHasMore = false;

    // Cache thumbnail gambar inline khusus BBWA (RAM terbatas maks 12 gambar)
    private final Object thumbLock = new Object();
    private Hashtable thumbCache = new Hashtable();  // mediaId -> Image
    private Vector thumbOrder = new Vector();        // urutan LRU/FIFO
    private Hashtable thumbFailed = new Hashtable(); // mediaId -> Boolean
    private volatile int thumbLoadGen = 0;

    // Layar-layar aplikasi
    private ChatListCanvas chatListCanvas;
    private ChatRoomCanvas chatRoomCanvas;
    private PhotoViewCanvas photoCanvas;
    private CameraCanvas cameraCanvas;
    private Form settingsForm;
    private Form newChatForm;
    private Form pairForm;
    private Form saveContactForm;
    private TextBox composeBox;

    // Input fields form
    private TextField tfUrl;
    private TextField tfPin;
    private ChoiceGroup cgConnMode;
    private TextField tfApn;
    private ChoiceGroup cgNotify;
    private TextField tfNewPhone;
    private TextField tfNewMsg;
    private TextField tfPairPhone;
    private TextField tfContactPhone;
    private TextField tfContactName;

    // Kamera MMAPI
    private Player camPlayer;
    private VideoControl camCtrl;
    private volatile boolean mediaBusy = false;

    // Commands
    private Command cmdRefresh = new Command("Refresh", Command.SCREEN, 1);
    private Command cmdNewChat = new Command("Chat Baru", Command.SCREEN, 2);
    private Command cmdSaveContact = new Command("Simpan Kontak", Command.SCREEN, 3);
    private Command cmdSettings = new Command("Pengaturan", Command.SCREEN, 4);
    private Command cmdPair = new Command("Pairing 8 Digit", Command.SCREEN, 5);
    private Command cmdMinimize = new Command("Minimize (Background)", Command.SCREEN, 6);
    private Command cmdLogoutWa = new Command("Putuskan Sesi WA", Command.SCREEN, 7);
    private Command cmdExit = new Command("Keluar", Command.EXIT, 9);

    private Command cmdBack = new Command("Kembali", Command.BACK, 1);
    private Command cmdReply = new Command("Balas Pesan", Command.OK, 1);
    private Command cmdCamera = new Command("Kirim Foto", Command.SCREEN, 2);
    private Command cmdViewPhoto = new Command("Lihat Foto", Command.SCREEN, 3);
    private Command cmdLoadOlder = new Command("Muat Pesan Lama", Command.SCREEN, 4);
    private Command cmdSend = new Command("Kirim", Command.OK, 1);
    private Command cmdCancel = new Command("Batal", Command.CANCEL, 2);
    private Command cmdSaveSettings = new Command("Simpan & Tes", Command.OK, 1);
    private Command cmdRequestPair = new Command("Minta Kode", Command.OK, 1);
    private Command cmdDoSaveContact = new Command("Simpan", Command.OK, 1);
    private Command cmdDelContact = new Command("Hapus Kontak", Command.SCREEN, 4);
    private Command cmdSnap = new Command("Jepret & Kirim", Command.OK, 1);

    // ============================================================
    // Siklus Hidup MIDlet (Ramah Multitasking BBOS 7)
    // ============================================================
    protected void startApp() {
        display = Display.getDisplay(this);
        if (!started) {
            started = true;
            exiting = false;
            loadConfig();

            chatListCanvas = new ChatListCanvas();
            chatListCanvas.addCommand(cmdRefresh);
            chatListCanvas.addCommand(cmdNewChat);
            chatListCanvas.addCommand(cmdSaveContact);
            chatListCanvas.addCommand(cmdSettings);
            chatListCanvas.addCommand(cmdPair);
            chatListCanvas.addCommand(cmdMinimize);
            chatListCanvas.addCommand(cmdLogoutWa);
            chatListCanvas.addCommand(cmdExit);
            chatListCanvas.setCommandListener(this);

            display.setCurrent(chatListCanvas);
            chatListCanvas.setStatusText("Menghubungkan ke server...");
            refreshStatusAndChats(true);
            startSyncLoop();
        } else {
            // Kembali dari background (minimize) tanpa mereset sesi atau sync!
            inBackground = false;
            if (display.getCurrent() == null) {
                display.setCurrent(chatRoomCanvas != null && currentJid.length() > 0 ? (Displayable) chatRoomCanvas : chatListCanvas);
            }
            if (!syncRunning && !exiting) {
                startSyncLoop();
            }
        }
    }

    protected void pauseApp() {
        inBackground = true;
        // Jangan matikan syncThread agar tetap menerima notif saat di-minimize di BBOS 7
    }

    protected void destroyApp(boolean unconditional) {
        exiting = true;
        syncRunning = false;
        thumbLoadGen++;
        clearThumbCache();
        closeActiveSync();
        releaseCamera();
    }

    private void minimizeToBackground() {
        // Di BlackBerry OS 7, setCurrent(null) memindahkan MIDlet ke background sambil menjaga thread SYNC tetap hidup
        inBackground = true;
        display.setCurrent(null);
    }

    // ============================================================
    // Penyimpanan Konfigurasi (RMS RecordStore)
    // ============================================================
    private void loadConfig() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RMS_NAME, true);
            if (rs.getNumRecords() >= 1) {
                String raw = new String(rs.getRecord(1), "UTF-8");
                Vector p = splitString(raw, '\n');
                if (p.size() >= 1 && ((String) p.elementAt(0)).trim().length() > 0) {
                    serverUrl = trimTrailingSlashes((String) p.elementAt(0));
                }
                if (p.size() >= 2 && ((String) p.elementAt(1)).trim().length() > 0) {
                    pin = ((String) p.elementAt(1)).trim();
                }
                if (p.size() >= 3) {
                    connMode = parseIntSafe((String) p.elementAt(2), CONN_AUTO);
                    if (connMode < 0 || connMode > 3) connMode = CONN_AUTO;
                }
                if (p.size() >= 4) {
                    customApn = ((String) p.elementAt(3)).trim();
                }
                if (p.size() >= 5) {
                    notifyEnabled = !"0".equals(((String) p.elementAt(4)).trim());
                }
                if (p.size() >= 6) {
                    wakeOnBgMsg = !"0".equals(((String) p.elementAt(5)).trim());
                }
            }
        } catch (Exception e) {
            // Pakai default
        } finally {
            if (rs != null) {
                try { rs.closeRecordStore(); } catch (Exception e) {}
            }
        }
    }

    private void saveConfig() {
        RecordStore rs = null;
        try {
            StringBuffer sb = new StringBuffer();
            sb.append(serverUrl).append('\n');
            sb.append(pin).append('\n');
            sb.append(connMode).append('\n');
            sb.append(customApn).append('\n');
            sb.append(notifyEnabled ? "1" : "0").append('\n');
            sb.append(wakeOnBgMsg ? "1" : "0");
            byte[] data = sb.toString().getBytes("UTF-8");

            rs = RecordStore.openRecordStore(RMS_NAME, true);
            if (rs.getNumRecords() >= 1) {
                rs.setRecord(1, data, 0, data.length);
            } else {
                rs.addRecord(data, 0, data.length);
            }
        } catch (Exception e) {
            // Abaikan error penyimpanan
        } finally {
            if (rs != null) {
                try { rs.closeRecordStore(); } catch (Exception e) {}
            }
        }
    }

    // ============================================================
    // Command Listener
    // ============================================================
    public void commandAction(Command c, Displayable d) {
        if (c == cmdExit) {
            destroyApp(true);
            notifyDestroyed();
            return;
        }
        if (c == cmdMinimize) {
            minimizeToBackground();
            return;
        }
        if (d == chatListCanvas) {
            if (c == cmdRefresh) {
                if (activeTab == 2) fetchContacts();
                else refreshStatusAndChats(false);
            } else if (c == cmdNewChat) {
                openNewChatForm();
            } else if (c == cmdSaveContact) {
                openSaveContactForm("", "");
            } else if (c == cmdSettings) {
                openSettingsForm();
            } else if (c == cmdPair) {
                openPairForm();
            } else if (c == cmdLogoutWa) {
                doLogoutWa();
            }
            return;
        }
        if (d == chatRoomCanvas) {
            if (c == cmdBack) {
                closeChatRoom();
            } else if (c == cmdReply) {
                openComposeBox("");
            } else if (c == cmdCamera) {
                openCameraScreen();
            } else if (c == cmdViewPhoto) {
                openSelectedOrLatestPhoto();
            } else if (c == cmdLoadOlder) {
                loadOlderMessages();
            } else if (c == cmdRefresh) {
                fetchMessages(false);
            } else if (c == cmdSaveContact) {
                openSaveContactForm(currentJid, currentTitle);
            }
            return;
        }
        if (d == composeBox) {
            if (c == cmdSend) {
                String txt = composeBox.getString().trim();
                display.setCurrent(chatRoomCanvas);
                if (txt.length() > 0) {
                    sendTextMessage(currentJid, txt);
                }
            } else {
                display.setCurrent(chatRoomCanvas);
            }
            return;
        }
        if (d == photoCanvas) {
            if (c == cmdBack) {
                photoCanvas = null;
                display.setCurrent(chatRoomCanvas != null ? (Displayable) chatRoomCanvas : chatListCanvas);
            }
            return;
        }
        if (d == cameraCanvas) {
            if (c == cmdSnap) {
                snapAndSendCamera();
            } else if (c == cmdBack) {
                releaseCamera();
                mediaBusy = false;
                display.setCurrent(chatRoomCanvas);
            }
            return;
        }
        if (d == settingsForm) {
            if (c == cmdSaveSettings) {
                String u = trimTrailingSlashes(tfUrl.getString().trim());
                if (u.length() > 0 && !u.startsWith("http://") && !u.startsWith("https://")) {
                    u = cat("http://", u);
                }
                if (u.length() > 0) serverUrl = u;
                String p = tfPin.getString().trim();
                if (p.length() > 0) pin = p;
                connMode = cgConnMode.getSelectedIndex();
                customApn = tfApn.getString().trim();
                notifyEnabled = cgNotify.isSelected(0);
                wakeOnBgMsg = cgNotify.isSelected(1);
                preferTcpInAuto = false;
                saveConfig();
                closeActiveSync();
                display.setCurrent(chatListCanvas);
                chatListCanvas.setStatusText("Menyimpan & menguji koneksi...");
                refreshStatusAndChats(true);
            } else {
                display.setCurrent(chatListCanvas);
            }
            return;
        }
        if (d == newChatForm) {
            if (c == cmdSend) {
                String target = tfNewPhone.getString().trim();
                String msg = tfNewMsg.getString().trim();
                if (target.length() < 6 || msg.length() == 0) {
                    showAlert("Data Kurang", "Nomor WA tujuan dan pesan wajib diisi.", AlertType.WARNING, newChatForm);
                    return;
                }
                display.setCurrent(chatListCanvas);
                sendNewChatMessage(target, msg);
            } else {
                display.setCurrent(chatListCanvas);
            }
            return;
        }
        if (d == pairForm) {
            if (c == cmdRequestPair) {
                String phone = tfPairPhone.getString().trim();
                if (phone.length() < 8) {
                    showAlert("Nomor Salah", "Masukkan nomor WA format 628xxx.", AlertType.WARNING, pairForm);
                    return;
                }
                requestPairingCode(phone);
            } else {
                display.setCurrent(chatListCanvas);
            }
            return;
        }
        if (d == saveContactForm) {
            if (c == cmdDoSaveContact) {
                String num = tfContactPhone.getString().trim();
                String nm = tfContactName.getString().trim();
                if (num.length() < 5 || nm.length() == 0) {
                    showAlert("Data Kurang", "Nomor/JID dan nama kontak wajib diisi.", AlertType.WARNING, saveContactForm);
                    return;
                }
                doSaveContact(num, nm);
            } else if (c == cmdDelContact) {
                String num = tfContactPhone.getString().trim();
                if (num.length() > 0) doDeleteContact(num);
            } else {
                display.setCurrent(currentJid.length() > 0 && chatRoomCanvas != null ? (Displayable) chatRoomCanvas : chatListCanvas);
            }
        }
    }

    // ============================================================
    // Mesin Jaringan BlackBerry Tanpa BIS (Wi-Fi + Direct TCP)
    // ============================================================
    private String buildTransportSuffix(boolean useWifi) {
        if (useWifi) {
            return ";interface=wifi";
        }
        if (customApn != null && customApn.length() > 0) {
            return new StringBuffer(";deviceside=true;apn=").append(customApn).toString();
        }
        return ";deviceside=true";
    }

    private byte[] doEncryptedPost(byte[] reqPlain, boolean trackAsSync) throws IOException {
        byte[] reqEnc = CryptoUtil.encryptPacket(pin, reqPlain);
        String baseEndpoint = new StringBuffer(serverUrl).append("/j2me/rpc").toString();

        if (connMode == CONN_WIFI) {
            activeTransportLabel = "WIFI";
            return postSingleUrl(cat(baseEndpoint, buildTransportSuffix(true)), reqEnc, trackAsSync);
        }
        if (connMode == CONN_TCP) {
            activeTransportLabel = "TCP";
            return postSingleUrl(cat(baseEndpoint, buildTransportSuffix(false)), reqEnc, trackAsSync);
        }
        if (connMode == CONN_STD) {
            activeTransportLabel = "STD";
            return postSingleUrl(baseEndpoint, reqEnc, trackAsSync);
        }

        // Mode AUTO: coba transport terakhir yang sukses, jika gagal otomatis failover
        boolean tryTcpFirst = preferTcpInAuto;
        String firstUrl = cat(baseEndpoint, buildTransportSuffix(!tryTcpFirst));
        String secondUrl = cat(baseEndpoint, buildTransportSuffix(tryTcpFirst));
        try {
            byte[] resp = postSingleUrl(firstUrl, reqEnc, trackAsSync);
            activeTransportLabel = tryTcpFirst ? "TCP" : "WIFI";
            return resp;
        } catch (IOException e1) {
            // Jika error autentikasi PIN (401/429), jangan failover
            String m1 = e1.getMessage();
            if (m1 != null && (m1.indexOf("401") >= 0 || m1.indexOf("429") >= 0)) {
                throw e1;
            }
            try {
                byte[] resp2 = postSingleUrl(secondUrl, reqEnc, trackAsSync);
                preferTcpInAuto = !tryTcpFirst;
                activeTransportLabel = preferTcpInAuto ? "TCP" : "WIFI";
                return resp2;
            } catch (IOException e2) {
                // Fallback terakhir tanpa suffix (untuk emulator/non-BB)
                try {
                    byte[] resp3 = postSingleUrl(baseEndpoint, reqEnc, trackAsSync);
                    activeTransportLabel = "STD";
                    return resp3;
                } catch (IOException e3) {
                    throw e2;
                }
            }
        }
    }

    private byte[] postSingleUrl(String fullUrl, byte[] reqEnc, boolean trackAsSync) throws IOException {
        HttpConnection conn = null;
        OutputStream os = null;
        InputStream is = null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            conn = (HttpConnection) Connector.open(fullUrl, Connector.READ_WRITE, true);
            if (trackAsSync) activeSyncConn = conn;
            conn.setRequestMethod(HttpConnection.POST);
            conn.setRequestProperty("Connection", "close");
            conn.setRequestProperty("User-Agent", "BlackBerry9900/7.1.0 Profile/MIDP-2.0 Configuration/CLDC-1.1");
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("Content-Length", String.valueOf(reqEnc.length));

            os = conn.openOutputStream();
            os.write(reqEnc);
            os.flush();
            os.close();
            os = null;

            int code = conn.getResponseCode();
            if (code == 401) throw new IOException("PIN salah (401)");
            if (code == 429) throw new IOException("Terlalu banyak salah PIN (429)");
            if (code >= 400) throw new IOException(cat("HTTP Error ", String.valueOf(code)));

            is = conn.openInputStream();
            byte[] buf = new byte[2048];
            int len;
            while ((len = is.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            byte[] encResp = baos.toByteArray();
            byte[] plainResp = CryptoUtil.decryptPacket(pin, encResp);
            if (plainResp == null) {
                throw new IOException("Dekripsi gagal / PIN tidak cocok");
            }
            return plainResp;
        } finally {
            if (trackAsSync && activeSyncConn == conn) activeSyncConn = null;
            if (os != null) { try { os.close(); } catch (Exception e) {} }
            if (is != null) { try { is.close(); } catch (Exception e) {} }
            if (conn != null) { try { conn.close(); } catch (Exception e) {} }
        }
    }

    private String rpcText(String cmd) throws IOException {
        byte[] plain = doEncryptedPost(cmd.getBytes("UTF-8"), false);
        return new String(plain, "UTF-8");
    }

    private byte[] rpcBytes(String cmd) throws IOException {
        return doEncryptedPost(cmd.getBytes("UTF-8"), false);
    }

    private byte[] rpcBinary(String headerLine, byte[] payload) throws IOException {
        byte[] hdr = cat(headerLine, "\n").getBytes("UTF-8");
        byte[] full = new byte[hdr.length + payload.length];
        System.arraycopy(hdr, 0, full, 0, hdr.length);
        System.arraycopy(payload, 0, full, hdr.length, payload.length);
        return doEncryptedPost(full, false);
    }

    private void closeActiveSync() {
        HttpConnection c = activeSyncConn;
        activeSyncConn = null;
        if (c != null) {
            try { c.close(); } catch (Exception e) {}
        }
    }

    // ============================================================
    // Background Long-Poll SYNC + Notifikasi BB 9900
    // ============================================================
    private void startSyncLoop() {
        if (syncRunning) return;
        syncRunning = true;
        new Thread(new Runnable() {
            public void run() {
                while (syncRunning && !exiting) {
                    try {
                        if (lastEventSeq <= 0) {
                            Thread.sleep(2500);
                            continue;
                        }
                        String cmd = new StringBuffer("SYNC|").append(lastEventSeq).append("|20").toString();
                        byte[] plain = doEncryptedPost(cmd.getBytes("UTF-8"), true);
                        String res = new String(plain, "UTF-8");
                        if (res.startsWith("OK|")) {
                            Vector p = splitString(res, '|');
                            if (p.size() >= 7) {
                                int newSeq = parseIntSafe((String) p.elementAt(1), lastEventSeq);
                                String evFlag = (String) p.elementAt(2);
                                boolean hasNewMsg = "1".equals(evFlag);
                                boolean hasAckUpdate = "2".equals(evFlag);
                                String evJid = (String) p.elementAt(3);
                                String evName = (String) p.elementAt(4);
                                privUnread = parseIntSafe((String) p.elementAt(5), privUnread);
                                grpUnread = parseIntSafe((String) p.elementAt(6), grpUnread);
                                if (newSeq > lastEventSeq) lastEventSeq = newSeq;

                                if (hasNewMsg) {
                                    triggerIncomingAlert(evName);
                                    if (chatRoomCanvas != null && currentJid.length() > 0 && currentJid.equals(evJid)) {
                                        fetchMessages(false);
                                    }
                                    if (activeTab != 2) {
                                        fetchChatsQuiet();
                                    }
                                    if (chatListCanvas != null && evName.length() > 0) {
                                        chatListCanvas.setStatusText(cat("Pesan baru: ", evName));
                                    }
                                } else if (hasAckUpdate) {
                                    // Update centang 1 / centang 2 / centang 2 biru secara hening tanpa bunyi notif
                                    if (chatRoomCanvas != null && currentJid.length() > 0 && currentJid.equals(evJid)) {
                                        fetchMessages(false);
                                    }
                                } else if (chatListCanvas != null) {
                                    chatListCanvas.repaint();
                                }
                            }
                        }
                    } catch (Exception e) {
                        if (exiting || !syncRunning) break;
                        try { Thread.sleep(4000); } catch (InterruptedException ie) {}
                    }
                }
                syncRunning = false;
            }
        }).start();
    }

    private void triggerIncomingAlert(String senderName) {
        if (!notifyEnabled || display == null) return;
        // 1. Bunyi 2-nada via MMAPI (tetap bisa berbunyi walau MIDlet sedang di background)
        try {
            Manager.playTone(84, 110, 95);
            try { Thread.sleep(120); } catch (InterruptedException ie) {}
            Manager.playTone(91, 170, 100);
        } catch (Exception e) {
            try { AlertType.INFO.playSound(display); } catch (Exception e2) {}
        }

        // 2. Coba getar langsung; di MIDP 2.0, vibrate() mengembalikan false jika app sedang di background
        boolean vibrated = false;
        try { vibrated = display.vibrate(400); } catch (Exception e) {}
        try { display.flashBacklight(1200); } catch (Exception e) {}

        // 3. Jika sedang di background (inBackground atau vibrate ditolak MIDP), bangunkan via Alert agar notif & getar muncul
        if (wakeOnBgMsg && (inBackground || !vibrated || display.getCurrent() == null)) {
            try {
                String from = (senderName != null && senderName.length() > 0) ? senderName : "WhatsApp";
                Displayable target = (chatRoomCanvas != null && currentJid.length() > 0)
                    ? (Displayable) chatRoomCanvas
                    : chatListCanvas;
                Alert notif = new Alert("Pesan WA Baru", cat("Pesan masuk dari ", from), null, AlertType.INFO);
                notif.setTimeout(3500);
                inBackground = false;
                display.setCurrent(notif, target);
                try { display.vibrate(400); } catch (Exception e) {}
                try { display.flashBacklight(1500); } catch (Exception e) {}
            } catch (Exception e) {}
        }
    }

    // ============================================================
    // Aksi RPC (Status, Chats, Contacts, Messages, Send, Pair, Logout)
    // ============================================================
    private void refreshStatusAndChats(final boolean showLoading) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (showLoading && chatListCanvas != null) {
                        chatListCanvas.setStatusText("Memeriksa status WA...");
                    }
                    String st = rpcText("STATUS");
                    if (st.startsWith("OK|")) {
                        Vector p = splitString(st, '|');
                        if (p.size() >= 4) {
                            waState = (String) p.elementAt(1);
                            waInfo = (String) p.elementAt(2);
                            lastEventSeq = parseIntSafe((String) p.elementAt(3), lastEventSeq);
                        }
                    }
                    fetchChatsSync();
                } catch (Exception e) {
                    waState = "disconnected";
                    waInfo = e.getMessage() != null ? e.getMessage() : "Gagal konek";
                    if (chatListCanvas != null) {
                        chatListCanvas.setStatusText(cat("Error: ", waInfo));
                    }
                }
            }
        }).start();
    }

    private void fetchChatsQuiet() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    fetchChatsSync();
                } catch (Exception e) {}
            }
        }).start();
    }

    private void fetchChatsSync() throws IOException {
        String tabName = activeTab == 1 ? "group" : "chat";
        String cmd = new StringBuffer("CHATS|").append(tabName)
            .append('|').append(currentPage)
            .append('|').append(CHATS_PER_PAGE).toString();
        String res = rpcText(cmd);
        Vector lines = splitString(res, '\n');
        if (lines.size() == 0) return;
        String hdr = (String) lines.elementAt(0);
        if (!hdr.startsWith("OK|")) {
            if (chatListCanvas != null) chatListCanvas.setStatusText(hdr);
            return;
        }
        Vector hp = splitString(hdr, '|');
        if (hp.size() >= 7) {
            currentPage = parseIntSafe((String) hp.elementAt(2), 1);
            totalPages = parseIntSafe((String) hp.elementAt(3), 1);
            privUnread = parseIntSafe((String) hp.elementAt(4), 0);
            grpUnread = parseIntSafe((String) hp.elementAt(5), 0);
            int seq = parseIntSafe((String) hp.elementAt(6), lastEventSeq);
            if (seq > lastEventSeq) lastEventSeq = seq;
        }
        Vector next = new Vector();
        for (int i = 1; i < lines.size(); i++) {
            String ln = (String) lines.elementAt(i);
            if (ln.length() == 0) continue;
            Vector f = splitString(ln, '|');
            if (f.size() >= 5) {
                ChatItem ci = new ChatItem();
                ci.jid = (String) f.elementAt(0);
                ci.name = (String) f.elementAt(1);
                ci.time = (String) f.elementAt(2);
                ci.preview = (String) f.elementAt(3);
                ci.unread = parseIntSafe((String) f.elementAt(4), 0);
                next.addElement(ci);
            }
        }
        chatItems = next;
        if (chatListCanvas != null) {
            chatListCanvas.clampSelection();
            String statusMsg = "connected".equals(waState)
                ? new StringBuffer("WA Terhubung (").append(activeTransportLabel).append(") • Hal ").append(currentPage).append('/').append(totalPages).toString()
                : new StringBuffer("WA: ").append(waState).append(" (").append(activeTransportLabel).append(')').toString();
            chatListCanvas.setStatusText(statusMsg);
        }
    }

    private void fetchContacts() {
        if (chatListCanvas != null) chatListCanvas.setStatusText("Memuat kontak...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText("CONTACTS");
                    Vector lines = splitString(res, '\n');
                    if (lines.size() == 0 || !((String) lines.elementAt(0)).startsWith("OK|")) {
                        if (chatListCanvas != null) chatListCanvas.setStatusText("Gagal memuat kontak");
                        return;
                    }
                    Vector next = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String ln = (String) lines.elementAt(i);
                        if (ln.length() == 0) continue;
                        Vector f = splitString(ln, '|');
                        if (f.size() >= 3) {
                            ContactItem ci = new ContactItem();
                            ci.jid = (String) f.elementAt(0);
                            ci.name = (String) f.elementAt(1);
                            ci.bare = (String) f.elementAt(2);
                            next.addElement(ci);
                        }
                    }
                    contactItems = next;
                    if (chatListCanvas != null) {
                        chatListCanvas.clampSelection();
                        chatListCanvas.setStatusText(cat("Kontak tersimpan: ", String.valueOf(next.size())));
                    }
                } catch (Exception e) {
                    if (chatListCanvas != null) chatListCanvas.setStatusText(cat("Error kontak: ", String.valueOf(e.getMessage())));
                }
            }
        }).start();
    }

    private void openChatRoom(String jid, String title) {
        currentJid = jid;
        currentTitle = title;
        msgOffset = 0;
        msgHasMore = false;
        msgItems = new Vector();

        chatRoomCanvas = new ChatRoomCanvas();
        chatRoomCanvas.addCommand(cmdReply);
        chatRoomCanvas.addCommand(cmdCamera);
        chatRoomCanvas.addCommand(cmdViewPhoto);
        chatRoomCanvas.addCommand(cmdLoadOlder);
        chatRoomCanvas.addCommand(cmdRefresh);
        chatRoomCanvas.addCommand(cmdSaveContact);
        chatRoomCanvas.addCommand(cmdBack);
        chatRoomCanvas.setCommandListener(this);
        chatRoomCanvas.setStatusText("Memuat pesan...");
        display.setCurrent(chatRoomCanvas);

        fetchMessages(false);
    }

    private void closeChatRoom() {
        thumbLoadGen++;
        currentJid = "";
        currentTitle = "";
        chatRoomCanvas = null;
        display.setCurrent(chatListCanvas);
        if (activeTab != 2) fetchChatsQuiet();
    }

    private void loadOlderMessages() {
        if (!msgHasMore) {
            if (chatRoomCanvas != null) chatRoomCanvas.setStatusText("Sudah pesan paling lama.");
            return;
        }
        msgOffset += MSGS_PER_PAGE;
        fetchMessages(true);
    }

    private void fetchMessages(final boolean prependOlder) {
        final String targetJid = currentJid;
        if (targetJid.length() == 0) return;
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (chatRoomCanvas != null) chatRoomCanvas.setStatusText("Sinkronisasi pesan...");
                    String cmd = new StringBuffer("MSGS|").append(targetJid)
                        .append('|').append(MSGS_PER_PAGE)
                        .append('|').append(prependOlder ? msgOffset : 0).toString();
                    String res = rpcText(cmd);
                    if (!targetJid.equals(currentJid)) return;

                    Vector lines = splitString(res, '\n');
                    if (lines.size() == 0 || !((String) lines.elementAt(0)).startsWith("OK|")) {
                        if (chatRoomCanvas != null) chatRoomCanvas.setStatusText("Gagal memuat pesan");
                        return;
                    }
                    Vector hp = splitString((String) lines.elementAt(0), '|');
                    if (hp.size() >= 4) {
                        msgHasMore = "1".equals((String) hp.elementAt(2));
                        int seq = parseIntSafe((String) hp.elementAt(3), lastEventSeq);
                        if (seq > lastEventSeq) lastEventSeq = seq;
                    }
                    Vector fetched = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String ln = (String) lines.elementAt(i);
                        if (ln.length() == 0) continue;
                        Vector f = splitString(ln, '|');
                        if (f.size() >= 4) {
                            MsgItem mi = new MsgItem();
                            mi.fromMe = "1".equals((String) f.elementAt(0));
                            mi.sender = (String) f.elementAt(1);
                            mi.time = (String) f.elementAt(2);
                            mi.text = (String) f.elementAt(3);
                            mi.mediaId = f.size() >= 5 ? (String) f.elementAt(4) : "";
                            mi.mediaType = f.size() >= 6 ? (String) f.elementAt(5) : "";
                            mi.ack = f.size() >= 7
                                ? parseIntSafe((String) f.elementAt(6), mi.fromMe ? 2 : 0)
                                : (mi.fromMe ? 2 : 0);
                            fetched.addElement(mi);
                        }
                    }
                    if (prependOlder) {
                        for (int i = 0; i < msgItems.size(); i++) {
                            fetched.addElement(msgItems.elementAt(i));
                        }
                        msgItems = fetched;
                    } else {
                        msgOffset = 0;
                        msgItems = fetched;
                    }
                    if (chatRoomCanvas != null) {
                        chatRoomCanvas.onMessagesUpdated(!prependOlder);
                        chatRoomCanvas.setStatusText("Ketik langsung di QWERTY / Tap bar bawah untuk balas");
                        startInlineThumbLoader(targetJid);
                    }
                } catch (Exception e) {
                    if (chatRoomCanvas != null) chatRoomCanvas.setStatusText(cat("Error: ", String.valueOf(e.getMessage())));
                }
            }
        }).start();
    }

    private void sendTextMessage(final String jid, final String text) {
        final MsgItem pending = new MsgItem();
        pending.fromMe = true;
        pending.sender = "Saya";
        pending.time = "...";
        pending.text = text;
        pending.ack = 1;
        msgItems.addElement(pending);
        if (chatRoomCanvas != null) {
            chatRoomCanvas.onMessagesUpdated(true);
            chatRoomCanvas.setStatusText("Mengirim pesan...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText(new StringBuffer("SEND|").append(jid).append('|').append(text).toString());
                    if (res.startsWith("OK|")) {
                        pending.ack = 2;
                        fetchMessages(false);
                    } else {
                        pending.time = "GAGAL";
                        pending.ack = -1;
                        if (chatRoomCanvas != null) chatRoomCanvas.setStatusText(res);
                    }
                } catch (Exception e) {
                    pending.time = "GAGAL";
                    pending.ack = -1;
                    if (chatRoomCanvas != null) chatRoomCanvas.setStatusText(cat("Gagal kirim: ", String.valueOf(e.getMessage())));
                }
            }
        }).start();
    }

    private void sendNewChatMessage(final String phone, final String text) {
        if (chatListCanvas != null) chatListCanvas.setStatusText(cat3("Mengirim chat ke ", phone, "..."));
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText(new StringBuffer("SEND|").append(phone).append('|').append(text).toString());
                    if (res.startsWith("OK|")) {
                        fetchChatsSync();
                        if (chatListCanvas != null) chatListCanvas.setStatusText(cat("Pesan terkirim ke ", phone));
                    } else {
                        showAlert("Gagal Kirim", res, AlertType.ERROR, chatListCanvas);
                    }
                } catch (Exception e) {
                    showAlert("Error Kirim", e.toString(), AlertType.ERROR, chatListCanvas);
                }
            }
        }).start();
    }

    private void openSelectedOrLatestPhoto() {
        String mediaId = null;
        if (chatRoomCanvas != null) {
            mediaId = chatRoomCanvas.getSelectedMediaId();
        }
        if (mediaId == null || mediaId.length() == 0) {
            for (int i = msgItems.size() - 1; i >= 0; i--) {
                MsgItem m = (MsgItem) msgItems.elementAt(i);
                if (m.mediaId != null && m.mediaId.length() > 0) {
                    mediaId = m.mediaId;
                    break;
                }
            }
        }
        if (mediaId == null || mediaId.length() == 0) {
            showAlert("Info", "Tidak ada foto di chat ini.", AlertType.INFO, chatRoomCanvas);
            return;
        }
        downloadAndShowPhoto(mediaId);
    }

    private Image getCachedThumb(String mediaId) {
        if (mediaId == null || mediaId.length() == 0) return null;
        synchronized (thumbLock) {
            return (Image) thumbCache.get(mediaId);
        }
    }

    private boolean isThumbFailed(String mediaId) {
        if (mediaId == null || mediaId.length() == 0) return false;
        synchronized (thumbLock) {
            return thumbFailed.containsKey(mediaId);
        }
    }

    private void putCachedThumb(String mediaId, Image img) {
        if (mediaId == null || img == null) return;
        synchronized (thumbLock) {
            thumbFailed.remove(mediaId);
            if (!thumbCache.containsKey(mediaId)) {
                thumbOrder.addElement(mediaId);
            }
            thumbCache.put(mediaId, img);
            while (thumbOrder.size() > MAX_INLINE_THUMBS) {
                String oldest = (String) thumbOrder.elementAt(0);
                thumbOrder.removeElementAt(0);
                thumbCache.remove(oldest);
            }
        }
    }

    private void clearThumbCache() {
        synchronized (thumbLock) {
            thumbCache.clear();
            thumbOrder.removeAllElements();
            thumbFailed.clear();
        }
    }

    private void startInlineThumbLoader(final String targetJid) {
        final int gen = ++thumbLoadGen;
        // Kumpulkan daftar mediaId dari pesan terbaru ke terlama yang belum ada di cache
        final Vector queue = new Vector();
        for (int i = msgItems.size() - 1; i >= 0; i--) {
            MsgItem m = (MsgItem) msgItems.elementAt(i);
            if (m.mediaId != null && m.mediaId.length() > 0) {
                if (getCachedThumb(m.mediaId) == null && !isThumbFailed(m.mediaId)) {
                    queue.addElement(m.mediaId);
                }
            }
        }
        if (queue.size() == 0) return;

        new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < queue.size(); i++) {
                    if (exiting || gen != thumbLoadGen || !targetJid.equals(currentJid)) return;
                    String mediaId = (String) queue.elementAt(i);
                    if (getCachedThumb(mediaId) != null) continue;
                    try {
                        byte[] imgBytes = rpcBytes(cat("IMG|", mediaId));
                        if (exiting || gen != thumbLoadGen || !targetJid.equals(currentJid)) return;
                        if (imgBytes != null && imgBytes.length >= 50) {
                            Image decoded = Image.createImage(imgBytes, 0, imgBytes.length);
                            Image thumb = scaleImageFit(decoded, 220, 160);
                            putCachedThumb(mediaId, thumb);
                        } else {
                            synchronized (thumbLock) {
                                thumbFailed.put(mediaId, Boolean.TRUE);
                            }
                        }
                    } catch (Throwable t) {
                        synchronized (thumbLock) {
                            thumbFailed.put(mediaId, Boolean.TRUE);
                        }
                    }
                    if (chatRoomCanvas != null && targetJid.equals(currentJid)) {
                        chatRoomCanvas.onThumbnailLoaded();
                    }
                }
            }
        }).start();
    }

    private static Image scaleImageFit(Image src, int maxW, int maxH) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw <= maxW && sh <= maxH) return src;
        int tw = sw;
        int th = sh;
        if (tw > maxW) {
            th = (th * maxW) / tw;
            tw = maxW;
        }
        if (th > maxH) {
            tw = (tw * maxH) / th;
            th = maxH;
        }
        if (tw < 1) tw = 1;
        if (th < 1) th = 1;
        try {
            int[] srcRgb = new int[sw * sh];
            src.getRGB(srcRgb, 0, sw, 0, 0, sw, sh);
            int[] dstRgb = new int[tw * th];
            for (int y = 0; y < th; y++) {
                int sy = (y * sh) / th;
                int srcRow = sy * sw;
                int dstRow = y * tw;
                for (int x = 0; x < tw; x++) {
                    int sx = (x * sw) / tw;
                    dstRgb[dstRow + x] = srcRgb[srcRow + sx];
                }
            }
            return Image.createRGBImage(dstRgb, tw, th, false);
        } catch (Throwable t) {
            return src;
        }
    }

    private void downloadAndShowPhoto(final String mediaId) {
        if (mediaBusy) return;
        mediaBusy = true;
        synchronized (thumbLock) { thumbFailed.remove(mediaId); }
        if (chatRoomCanvas != null) chatRoomCanvas.setStatusText("Mengunduh foto penuh...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] imgBytes = rpcBytes(cat("IMG|", mediaId));
                    if (imgBytes == null || imgBytes.length < 50) {
                        showAlert("Foto Kosong", "Foto sudah kadaluarsa di RAM server.", AlertType.WARNING, chatRoomCanvas);
                        return;
                    }
                    Image img = Image.createImage(imgBytes, 0, imgBytes.length);
                    if (getCachedThumb(mediaId) == null) {
                        putCachedThumb(mediaId, scaleImageFit(img, 220, 160));
                    }
                    photoCanvas = new PhotoViewCanvas(img);
                    photoCanvas.addCommand(cmdBack);
                    photoCanvas.setCommandListener(BBWAMidlet.this);
                    display.setCurrent(photoCanvas);
                } catch (Throwable t) {
                    showAlert("Gagal Foto", t.toString(), AlertType.ERROR, chatRoomCanvas);
                } finally {
                    mediaBusy = false;
                    if (chatRoomCanvas != null) {
                        chatRoomCanvas.setStatusText("Ketik langsung di QWERTY / Tap bar bawah untuk balas");
                    }
                }
            }
        }).start();
    }

    private void requestPairingCode(final String phone) {
        showAlert("Meminta Kode", cat3("Menghubungi WhatsApp untuk ", phone, "..."), AlertType.INFO, pairForm);
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText(cat("PAIR|", phone));
                    if (res.startsWith("OK|")) {
                        String code = res.substring(3);
                        Alert a = new Alert("Kode Pairing 8 Digit",
                            cat3("Masukkan kode ini di WhatsApp HP utama:\n\n", code, "\n\n(Perangkat Tertaut -> Tautkan dengan nomor telepon)"),
                            null, AlertType.CONFIRMATION);
                        a.setTimeout(Alert.FOREVER);
                        display.setCurrent(a, chatListCanvas);
                    } else {
                        showAlert("Pairing Gagal", res, AlertType.ERROR, pairForm);
                    }
                } catch (Exception e) {
                    showAlert("Error Pairing", e.toString(), AlertType.ERROR, pairForm);
                }
            }
        }).start();
    }

    private void doLogoutWa() {
        if (chatListCanvas != null) chatListCanvas.setStatusText("Memutus sesi WA...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText("LOGOUT");
                    waState = "disconnected";
                    chatItems = new Vector();
                    clearThumbCache();
                    showAlert("Logout WA", res, AlertType.INFO, chatListCanvas);
                    if (chatListCanvas != null) chatListCanvas.setStatusText("Sesi WA diputus.");
                } catch (Exception e) {
                    showAlert("Error Logout", e.toString(), AlertType.ERROR, chatListCanvas);
                }
            }
        }).start();
    }

    private void doSaveContact(final String num, final String name) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    String res = rpcText(new StringBuffer("SAVECONTACT|").append(num).append('|').append(name).toString());
                    if (res.startsWith("OK|")) {
                        if (currentJid.length() > 0 && currentJid.equals(num)) currentTitle = name;
                        showAlert("Tersimpan", cat("Kontak disimpan: ", name), AlertType.CONFIRMATION,
                            currentJid.length() > 0 && chatRoomCanvas != null ? (Displayable) chatRoomCanvas : chatListCanvas);
                        if (activeTab == 2) fetchContacts();
                        else fetchChatsQuiet();
                    } else {
                        showAlert("Gagal", res, AlertType.ERROR, saveContactForm);
                    }
                } catch (Exception e) {
                    showAlert("Error", e.toString(), AlertType.ERROR, saveContactForm);
                }
            }
        }).start();
    }

    private void doDeleteContact(final String num) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    rpcText(cat("DELCONTACT|", num));
                    showAlert("Dihapus", "Nama kontak kustom dihapus.", AlertType.INFO, chatListCanvas);
                    if (activeTab == 2) fetchContacts();
                    else fetchChatsQuiet();
                } catch (Exception e) {
                    showAlert("Error", e.toString(), AlertType.ERROR, saveContactForm);
                }
            }
        }).start();
    }

    // ============================================================
    // Form-Form Input (Native QWERTY BB 9900)
    // ============================================================
    private void openComposeBox(String initialText) {
        composeBox = new TextBox(cat("Balas: ", currentTitle), initialText, 400, TextField.ANY);
        composeBox.addCommand(cmdSend);
        composeBox.addCommand(cmdCancel);
        composeBox.setCommandListener(this);
        display.setCurrent(composeBox);
    }

    private void openSettingsForm() {
        settingsForm = new Form("Pengaturan WokaBBWA");
        tfUrl = new TextField("URL Server (HTTP):", serverUrl, 120, TextField.URL);
        tfPin = new TextField("PIN Server (sama dgn APK):", pin, 16, TextField.PASSWORD);
        cgConnMode = new ChoiceGroup("Jalur Internet BB 9900 (Tanpa BIS):", Choice.EXCLUSIVE);
        cgConnMode.append("Auto (Wi-Fi -> Direct TCP)", null);
        cgConnMode.append("Wi-Fi Saja (;interface=wifi)", null);
        cgConnMode.append("Seluler Direct TCP (;deviceside=true)", null);
        cgConnMode.append("Standar / Emulator (tanpa suffix)", null);
        cgConnMode.setSelectedIndex(connMode, true);
        tfApn = new TextField("APN Seluler (opsional, mis. internet):", customApn, 48, TextField.ANY);
        cgNotify = new ChoiceGroup("Notifikasi Background:", Choice.MULTIPLE);
        cgNotify.append("Bunyi & getar saat pesan masuk", null);
        cgNotify.append("Bangunkan layar (Pop-up) saat di-minimize", null);
        cgNotify.setSelectedIndex(0, notifyEnabled);
        cgNotify.setSelectedIndex(1, wakeOnBgMsg);

        settingsForm.append(tfUrl);
        settingsForm.append(tfPin);
        settingsForm.append(cgConnMode);
        settingsForm.append(tfApn);
        settingsForm.append(cgNotify);
        settingsForm.addCommand(cmdSaveSettings);
        settingsForm.addCommand(cmdCancel);
        settingsForm.setCommandListener(this);
        display.setCurrent(settingsForm);
    }

    private void openNewChatForm() {
        newChatForm = new Form("Chat Baru");
        tfNewPhone = new TextField("Nomor WA Tujuan (628xxx):", "", 24, TextField.PHONENUMBER);
        tfNewMsg = new TextField("Pesan:", "", 300, TextField.ANY);
        newChatForm.append(tfNewPhone);
        newChatForm.append(tfNewMsg);
        newChatForm.addCommand(cmdSend);
        newChatForm.addCommand(cmdCancel);
        newChatForm.setCommandListener(this);
        display.setCurrent(newChatForm);
    }

    private void openPairForm() {
        pairForm = new Form("Pairing WhatsApp (8 Digit)");
        tfPairPhone = new TextField("Nomor WA Anda (628xxx):", "", 20, TextField.PHONENUMBER);
        pairForm.append(tfPairPhone);
        pairForm.append("Gunakan fitur ini jika sesi WA di server Android belum tertaut.");
        pairForm.addCommand(cmdRequestPair);
        pairForm.addCommand(cmdCancel);
        pairForm.setCommandListener(this);
        display.setCurrent(pairForm);
    }

    private void openSaveContactForm(String prefillJid, String prefillName) {
        saveContactForm = new Form("Simpan Nama Kontak");
        tfContactPhone = new TextField("Nomor / JID:", prefillJid, 40, TextField.ANY);
        tfContactName = new TextField("Nama Tampilan:", prefillName, 36, TextField.ANY);
        saveContactForm.append(tfContactPhone);
        saveContactForm.append(tfContactName);
        saveContactForm.addCommand(cmdDoSaveContact);
        if (prefillJid.length() > 0) saveContactForm.addCommand(cmdDelContact);
        saveContactForm.addCommand(cmdCancel);
        saveContactForm.setCommandListener(this);
        display.setCurrent(saveContactForm);
    }

    // ============================================================
    // Kamera BlackBerry OS 7 -> Kirim Foto ke WA
    // ============================================================
    private void openCameraScreen() {
        releaseCamera();
        mediaBusy = true;
        cameraCanvas = new CameraCanvas();
        cameraCanvas.setInfo("Membuka kamera BB...");
        cameraCanvas.addCommand(cmdSnap);
        cameraCanvas.addCommand(cmdBack);
        cameraCanvas.setCommandListener(this);
        display.setCurrent(cameraCanvas);

        new Thread(new Runnable() {
            public void run() {
                try {
                    // Di BBOS 7 biasanya capture://video mendukung viewfinder + getSnapshot; fallback ke capture://image
                    try {
                        camPlayer = Manager.createPlayer("capture://video");
                    } catch (Exception e1) {
                        camPlayer = Manager.createPlayer("capture://image");
                    }
                    camPlayer.realize();
                    camCtrl = (VideoControl) camPlayer.getControl("VideoControl");
                    if (camCtrl == null) {
                        camCtrl = (VideoControl) camPlayer.getControl("javax.microedition.media.control.VideoControl");
                    }
                    if (camCtrl == null) throw new IOException("VideoControl tidak tersedia");

                    camCtrl.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, cameraCanvas);
                    int cw = cameraCanvas.getWidth();
                    int ch = cameraCanvas.getHeight();
                    try { camCtrl.setDisplaySize(cw - 16, ch - 64); } catch (Exception e) {}
                    camCtrl.setDisplayLocation(8, 32);
                    camCtrl.setVisible(true);
                    try { camPlayer.prefetch(); } catch (Exception e) {}
                    camPlayer.start();
                    cameraCanvas.setInfo("Tekan Trackpad / Enter / Tap layar untuk Jepret");
                } catch (Exception e) {
                    releaseCamera();
                    mediaBusy = false;
                    showAlert("Kamera Gagal", e.toString(), AlertType.ERROR, chatRoomCanvas);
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
                    "encoding=jpeg&width=640&height=480",
                    "encoding=jpeg&width=320&height=240",
                    "encoding=jpeg",
                    null
                };
                System.gc();
                for (int i = 0; i < encodings.length; i++) {
                    try {
                        jpg = camCtrl.getSnapshot(encodings[i]);
                        if (jpg != null && jpg.length >= 100) break;
                    } catch (Exception ex) {
                        lastErr = ex;
                    }
                }
                releaseCamera();
                if (jpg == null || jpg.length < 100) {
                    mediaBusy = false;
                    showAlert("Jepret Gagal", lastErr != null ? lastErr.toString() : "Data foto kosong", AlertType.ERROR, chatRoomCanvas);
                    return;
                }
                display.setCurrent(chatRoomCanvas);
                if (chatRoomCanvas != null) {
                    chatRoomCanvas.setStatusText(cat3("Mengirim foto (", String.valueOf(jpg.length / 1024), " KB)..."));
                }
                try {
                    String hdr = new StringBuffer("SENDIMG|").append(currentJid).append('|').toString();
                    byte[] resp = rpcBinary(hdr, jpg);
                    String res = new String(resp, "UTF-8");
                    if (res.startsWith("OK|")) {
                        fetchMessages(false);
                    } else {
                        showAlert("Gagal Kirim Foto", res, AlertType.ERROR, chatRoomCanvas);
                    }
                } catch (Exception e) {
                    showAlert("Error Kirim Foto", e.toString(), AlertType.ERROR, chatRoomCanvas);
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
    // Canvas 1: Daftar Chat / Grup / Kontak (640x480 Touch + Trackpad + QWERTY)
    // ============================================================
    private class ChatListCanvas extends Canvas {
        private int selectedIndex = 0;
        private int scrollOffset = 0;
        private String statusText = "Siap";
        private int pressY = -1;
        private boolean dragged = false;

        private Font fTitle = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
        private Font fBold = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
        private Font fPlain = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        private Font fSmall = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        ChatListCanvas() {
            setFullScreenMode(false);
        }

        void setStatusText(String s) {
            statusText = s != null ? s : "";
            repaint();
        }

        private int itemCount() {
            return activeTab == 2 ? contactItems.size() : chatItems.size();
        }

        void clampSelection() {
            int n = itemCount();
            if (n == 0) {
                selectedIndex = 0;
                scrollOffset = 0;
            } else {
                if (selectedIndex >= n) selectedIndex = n - 1;
                if (selectedIndex < 0) selectedIndex = 0;
            }
            repaint();
        }

        private int headerHeight() {
            return getHeight() >= 400 ? 44 : 30;
        }

        private int tabHeight() {
            return getHeight() >= 400 ? 40 : 28;
        }

        private int footerHeight() {
            return getHeight() >= 400 ? 38 : 26;
        }

        private int rowHeight() {
            return getHeight() >= 400 ? 60 : 42;
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int hdrH = headerHeight();
            int tabH = tabHeight();
            int ftrH = footerHeight();
            int rowH = rowHeight();

            // Background utama
            g.setColor(COL_BG_LIST);
            g.fillRect(0, 0, w, h);

            // Header bar
            g.setColor(COL_HEADER);
            g.fillRect(0, 0, w, hdrH);

            // Indikator status koneksi WA (titik warna)
            int dotCol = "connected".equals(waState) ? COL_ACCENT : ("connecting".equals(waState) ? 0xFBBF24 : 0xEF4444);
            g.setColor(dotCol);
            g.fillArc(12, (hdrH - 12) / 2, 12, 12, 0, 360);

            g.setColor(0xFFFFFF);
            g.setFont(fTitle);
            g.drawString("Woka BB WA", 32, (hdrH - fTitle.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);

            // Tombol cepat kanan header (tappable): [Baru] [Refr] [Set]
            int btnW = w >= 500 ? 74 : 46;
            int btnH = hdrH - 12;
            int btnY = 6;
            drawHeaderBtn(g, w - btnW * 3 - 18, btnY, btnW, btnH, "Baru");
            drawHeaderBtn(g, w - btnW * 2 - 12, btnY, btnW, btnH, "Refr");
            drawHeaderBtn(g, w - btnW - 6, btnY, btnW, btnH, "Set");

            // Tab bar (Chat | Grup | Kontak)
            int tabY = hdrH;
            g.setColor(COL_TAB_BAR);
            g.fillRect(0, tabY, w, tabH);
            int tabW = w / 3;
            String[] labels = new String[] {
                privUnread > 0 ? cat3("Chat (", String.valueOf(privUnread), ")") : "Chat",
                grpUnread > 0 ? cat3("Grup (", String.valueOf(grpUnread), ")") : "Grup",
                "Kontak"
            };
            g.setFont(fBold);
            for (int i = 0; i < 3; i++) {
                int tx = i * tabW;
                g.setColor(i == activeTab ? 0xFFFFFF : 0xB2DFDB);
                g.drawString(labels[i], tx + tabW / 2, tabY + (tabH - fBold.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
                if (i == activeTab) {
                    g.setColor(COL_ACCENT);
                    g.fillRect(tx + 8, tabY + tabH - 4, tabW - 16, 4);
                }
            }

            // Area daftar chat/kontak
            int listTop = hdrH + tabH;
            int listBottom = h - ftrH;
            int listH = listBottom - listTop;
            int visibleRows = Math.max(1, listH / rowH);
            int total = itemCount();

            if (selectedIndex < scrollOffset) scrollOffset = selectedIndex;
            if (selectedIndex >= scrollOffset + visibleRows) scrollOffset = selectedIndex - visibleRows + 1;
            if (scrollOffset < 0) scrollOffset = 0;

            g.setClip(0, listTop, w, listH);
            if (total == 0) {
                g.setColor(COL_TEXT_SUB);
                g.setFont(fBold);
                String empty = activeTab == 2
                    ? "Belum ada kontak. Tekan Menu -> Simpan Kontak."
                    : ("connected".equals(waState) ? "Belum ada obrolan di tab ini." : "WA belum terhubung. Cek Pengaturan / Pairing.");
                g.drawString(empty, w / 2, listTop + listH / 2 - 8, Graphics.TOP | Graphics.HCENTER);
            } else {
                for (int i = scrollOffset; i < total && (i - scrollOffset) <= visibleRows; i++) {
                    int ry = listTop + (i - scrollOffset) * rowH;
                    boolean sel = (i == selectedIndex);
                    if (sel) {
                        g.setColor(COL_ROW_SEL);
                        g.fillRect(0, ry, w, rowH);
                        g.setColor(COL_ACCENT);
                        g.fillRect(0, ry, 5, rowH);
                    }

                    if (activeTab == 2) {
                        ContactItem ct = (ContactItem) contactItems.elementAt(i);
                        drawAvatar(g, 14, ry + (rowH - 36) / 2, 36, ct.name);
                        g.setColor(COL_TEXT_DARK);
                        g.setFont(fBold);
                        g.drawString(truncate(ct.name, fBold, w - 76), 60, ry + 8, Graphics.TOP | Graphics.LEFT);
                        g.setColor(COL_TEXT_SUB);
                        g.setFont(fPlain);
                        g.drawString(truncate(ct.bare, fPlain, w - 76), 60, ry + 12 + fBold.getHeight(), Graphics.TOP | Graphics.LEFT);
                    } else {
                        ChatItem ch = (ChatItem) chatItems.elementAt(i);
                        drawAvatar(g, 14, ry + (rowH - 36) / 2, 36, ch.name);

                        g.setFont(fSmall);
                        int timeW = fSmall.stringWidth(ch.time) + 16;
                        g.setColor(ch.unread > 0 ? COL_HEADER : COL_TEXT_SUB);
                        g.drawString(ch.time, w - 12, ry + 9, Graphics.TOP | Graphics.RIGHT);

                        g.setColor(COL_TEXT_DARK);
                        g.setFont(fBold);
                        g.drawString(truncate(ch.name, fBold, w - 68 - timeW), 60, ry + 8, Graphics.TOP | Graphics.LEFT);

                        int badgeSpace = ch.unread > 0 ? 38 : 14;
                        g.setColor(COL_TEXT_SUB);
                        g.setFont(fPlain);
                        g.drawString(truncate(ch.preview, fPlain, w - 68 - badgeSpace), 60, ry + 12 + fBold.getHeight(), Graphics.TOP | Graphics.LEFT);

                        if (ch.unread > 0) {
                            String uStr = ch.unread > 99 ? "99+" : String.valueOf(ch.unread);
                            int bw = Math.max(22, fSmall.stringWidth(uStr) + 12);
                            int bh = 20;
                            int bx = w - 12 - bw;
                            int by = ry + rowH - bh - 8;
                            g.setColor(COL_ACCENT);
                            g.fillRoundRect(bx, by, bw, bh, 12, 12);
                            g.setColor(0xFFFFFF);
                            g.setFont(fSmall);
                            g.drawString(uStr, bx + bw / 2, by + (bh - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
                        }
                    }

                    g.setColor(COL_DIVIDER);
                    g.drawLine(60, ry + rowH - 1, w, ry + rowH - 1);
                }
            }
            g.setClip(0, 0, w, h);

            // Footer bar (Status + Prev/Next pagination + Minimize)
            g.setColor(COL_FOOTER);
            g.fillRect(0, listBottom, w, ftrH);
            g.setColor(COL_DIVIDER);
            g.drawLine(0, listBottom, w, listBottom);

            g.setFont(fSmall);
            int navW = activeTab != 2 ? 150 : 76;
            g.setColor(COL_TEXT_SUB);
            g.drawString(truncate(statusText, fSmall, w - navW - 16), 10, listBottom + (ftrH - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);

            int fBtnH = ftrH - 10;
            int fBtnY = listBottom + 5;
            if (activeTab != 2) {
                drawFooterBtn(g, w - 146, fBtnY, 44, fBtnH, "<");
                drawFooterBtn(g, w - 98, fBtnY, 44, fBtnH, ">");
                drawFooterBtn(g, w - 50, fBtnY, 44, fBtnH, "Bg");
            } else {
                drawFooterBtn(g, w - 68, fBtnY, 62, fBtnH, "Bg");
            }
        }

        private void drawHeaderBtn(Graphics g, int x, int y, int bw, int bh, String label) {
            g.setColor(COL_HEADER_DARK);
            g.fillRoundRect(x, y, bw, bh, 8, 8);
            g.setColor(0xFFFFFF);
            g.setFont(fSmall);
            g.drawString(label, x + bw / 2, y + (bh - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        }

        private void drawFooterBtn(Graphics g, int x, int y, int bw, int bh, String label) {
            g.setColor(0xFFFFFF);
            g.fillRoundRect(x, y, bw, bh, 6, 6);
            g.setColor(COL_BUBBLE_BORDER);
            g.drawRoundRect(x, y, bw, bh, 6, 6);
            g.setColor(COL_HEADER);
            g.setFont(fSmall);
            g.drawString(label, x + bw / 2, y + (bh - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        }

        private void openSelectedItem() {
            int n = itemCount();
            if (n == 0 || selectedIndex < 0 || selectedIndex >= n) return;
            if (activeTab == 2) {
                ContactItem ct = (ContactItem) contactItems.elementAt(selectedIndex);
                openChatRoom(ct.jid, ct.name);
            } else {
                ChatItem ch = (ChatItem) chatItems.elementAt(selectedIndex);
                openChatRoom(ch.jid, ch.name);
            }
        }

        private void switchTab(int nextTab) {
            if (nextTab == activeTab) return;
            activeTab = nextTab;
            currentPage = 1;
            selectedIndex = 0;
            scrollOffset = 0;
            repaint();
            if (activeTab == 2) fetchContacts();
            else refreshStatusAndChats(true);
        }

        protected void keyPressed(int keyCode) {
            // Tombol Back / Escape fisik BB di halaman utama -> minimize ke background (tidak keluar!)
            if (keyCode == 27) {
                minimizeToBackground();
                return;
            }
            int act = 0;
            try { act = getGameAction(keyCode); } catch (Exception e) {}

            if (act == UP) {
                if (selectedIndex > 0) { selectedIndex--; repaint(); }
                return;
            }
            if (act == DOWN) {
                if (selectedIndex < itemCount() - 1) { selectedIndex++; repaint(); }
                return;
            }
            if (act == LEFT) {
                if (activeTab > 0) switchTab(activeTab - 1);
                return;
            }
            if (act == RIGHT) {
                if (activeTab < 2) switchTab(activeTab + 1);
                return;
            }
            if (act == FIRE || keyCode == 10 || keyCode == 13) {
                openSelectedItem();
                return;
            }
            // Shortcut keyboard QWERTY fisik BlackBerry 9900
            char ch = (char) keyCode;
            if (ch == 'r' || ch == 'R') {
                if (activeTab == 2) fetchContacts();
                else refreshStatusAndChats(false);
            } else if (ch == 'n' || ch == 'N') {
                openNewChatForm();
            } else if (ch == 's' || ch == 'S') {
                openSettingsForm();
            } else if (ch == 'p' || ch == 'P') {
                openPairForm();
            } else if (ch == 'b' || ch == 'B') {
                minimizeToBackground();
            } else if (ch == '[' && activeTab != 2 && currentPage > 1) {
                currentPage--;
                refreshStatusAndChats(true);
            } else if (ch == ']' && activeTab != 2 && currentPage < totalPages) {
                currentPage++;
                refreshStatusAndChats(true);
            }
        }

        protected void pointerPressed(int x, int y) {
            pressY = y;
            dragged = false;
        }

        protected void pointerDragged(int x, int y) {
            if (pressY >= 0 && Math.abs(y - pressY) > 18) {
                dragged = true;
                int dy = y - pressY;
                int rowH = rowHeight();
                if (Math.abs(dy) >= rowH / 2) {
                    if (dy < 0 && selectedIndex < itemCount() - 1) selectedIndex++;
                    else if (dy > 0 && selectedIndex > 0) selectedIndex--;
                    pressY = y;
                    repaint();
                }
            }
        }

        protected void pointerReleased(int x, int y) {
            if (dragged) {
                dragged = false;
                pressY = -1;
                return;
            }
            int w = getWidth();
            int h = getHeight();
            int hdrH = headerHeight();
            int tabH = tabHeight();
            int ftrH = footerHeight();

            // Tap Header buttons
            if (y < hdrH) {
                int btnW = w >= 500 ? 74 : 46;
                if (x >= w - btnW - 6) {
                    openSettingsForm();
                } else if (x >= w - btnW * 2 - 12) {
                    if (activeTab == 2) fetchContacts();
                    else refreshStatusAndChats(false);
                } else if (x >= w - btnW * 3 - 18) {
                    openNewChatForm();
                }
                return;
            }
            // Tap Tab bar
            if (y < hdrH + tabH) {
                int tabW = w / 3;
                int idx = x / tabW;
                if (idx >= 0 && idx <= 2) switchTab(idx);
                return;
            }
            // Tap Footer bar
            if (y >= h - ftrH) {
                if (activeTab != 2) {
                    if (x >= w - 50) {
                        minimizeToBackground();
                    } else if (x >= w - 98) {
                        if (currentPage < totalPages) { currentPage++; refreshStatusAndChats(true); }
                    } else if (x >= w - 146) {
                        if (currentPage > 1) { currentPage--; refreshStatusAndChats(true); }
                    }
                } else if (x >= w - 68) {
                    minimizeToBackground();
                }
                return;
            }
            // Tap Row
            int idx = scrollOffset + (y - (hdrH + tabH)) / rowHeight();
            if (idx >= 0 && idx < itemCount()) {
                selectedIndex = idx;
                repaint();
                openSelectedItem();
            }
        }
    }

    // ============================================================
    // Canvas 2: Ruang Obrolan (640x480 Bubble + Touch Drag + Direct QWERTY)
    // ============================================================
    private class ChatRoomCanvas extends Canvas {
        private int selectedMsg = -1;
        private int scrollY = 0;
        private int maxScrollY = 0;
        private String statusText = "";
        private int pressY = -1;
        private boolean dragged = false;

        private Font fTitle = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
        private Font fMsg = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_MEDIUM);
        private Font fSmall = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        private Font fBoldSmall = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_SMALL);

        private int[] bubbleTops = new int[0];
        private int[] bubbleBottoms = new int[0];

        ChatRoomCanvas() {
            setFullScreenMode(false);
        }

        void setStatusText(String s) {
            statusText = s != null ? s : "";
            repaint();
        }

        void onMessagesUpdated(boolean jumpBottom) {
            if (msgItems.size() > 0) {
                if (jumpBottom || selectedMsg < 0 || selectedMsg >= msgItems.size()) {
                    selectedMsg = msgItems.size() - 1;
                }
            } else {
                selectedMsg = -1;
            }
            if (jumpBottom) {
                scrollY = 999999; // Akan di-clamp ke maxScrollY saat paint()
            }
            repaint();
        }

        void onThumbnailLoaded() {
            boolean wasNearBottom = (maxScrollY - scrollY) <= 40;
            if (wasNearBottom) {
                scrollY = 999999; // Tetap menempel di pesan paling bawah saat gambar baru selesai dimuat
            }
            repaint();
        }

        String getSelectedMediaId() {
            if (selectedMsg >= 0 && selectedMsg < msgItems.size()) {
                MsgItem m = (MsgItem) msgItems.elementAt(selectedMsg);
                if (m.mediaId != null && m.mediaId.length() > 0) return m.mediaId;
            }
            return null;
        }

        private int headerH() { return getHeight() >= 400 ? 46 : 32; }
        private int inputBarH() { return getHeight() >= 400 ? 48 : 34; }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int hdrH = headerH();
            int inH = inputBarH();
            int viewTop = hdrH;
            int viewBottom = h - inH;
            int viewH = viewBottom - viewTop;

            // Background chat
            g.setColor(COL_BG_CHAT);
            g.fillRect(0, 0, w, h);

            // Header bar
            g.setColor(COL_HEADER);
            g.fillRect(0, 0, w, hdrH);

            // Back button kiri
            g.setColor(COL_HEADER_DARK);
            g.fillRoundRect(6, 6, 36, hdrH - 12, 8, 8);
            g.setColor(0xFFFFFF);
            g.setFont(fTitle);
            g.drawString("<", 24, (hdrH - fTitle.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);

            // Tombol kanan header: [Lama] [Foto]
            int rBtnW = w >= 500 ? 64 : 44;
            g.setColor(COL_HEADER_DARK);
            g.fillRoundRect(w - rBtnW * 2 - 12, 6, rBtnW, hdrH - 12, 8, 8);
            g.fillRoundRect(w - rBtnW - 6, 6, rBtnW, hdrH - 12, 8, 8);
            g.setColor(0xFFFFFF);
            g.setFont(fSmall);
            g.drawString("Lama", w - rBtnW * 2 - 12 + rBtnW / 2, (hdrH - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
            g.drawString("Foto", w - rBtnW - 6 + rBtnW / 2, (hdrH - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);

            // Nama kontak di header
            g.setFont(fTitle);
            g.setColor(0xFFFFFF);
            g.drawString(truncate(currentTitle, fTitle, w - 54 - rBtnW * 2 - 20), 50, (hdrH - fTitle.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);

            // Hitung layout semua bubble
            int n = msgItems.size();
            int maxBubW = (w * 74) / 100;
            int padX = 12;
            int padY = 8;
            int lineH = fMsg.getHeight() + 2;
            int smallH = fSmall.getHeight();
            boolean isGroup = currentJid.endsWith("@g.us");

            bubbleTops = new int[n];
            bubbleBottoms = new int[n];
            Vector wrappedList = new Vector();
            int curY = 10;

            for (int i = 0; i < n; i++) {
                MsgItem m = (MsgItem) msgItems.elementAt(i);
                boolean hasImg = (m.mediaId != null && m.mediaId.length() > 0);
                Image thumb = hasImg ? getCachedThumb(m.mediaId) : null;
                String displayText = m.text;
                if (hasImg && thumb != null) {
                    if ("[Foto]".equals(displayText) || "[Stiker]".equals(displayText)) {
                        displayText = "";
                    } else if (displayText.startsWith("[Foto] ")) {
                        displayText = displayText.substring(7);
                    }
                }
                Vector lines = displayText.length() > 0
                    ? wrapText(displayText, fMsg, maxBubW - padX * 2)
                    : new Vector();
                wrappedList.addElement(lines);

                int bh = padY * 2 + lines.size() * lineH + smallH + 4;
                if (isGroup && !m.fromMe) bh += smallH + 2;
                if (hasImg) {
                    if (thumb != null) {
                        bh += thumb.getHeight() + 6;
                    } else if (!isThumbFailed(m.mediaId)) {
                        bh += 76 + 6; // Kotak placeholder "Memuat gambar..."
                    } else {
                        bh += smallH + 6;
                    }
                }

                bubbleTops[i] = curY;
                bubbleBottoms[i] = curY + bh;
                curY += bh + 10;
            }

            int contentH = curY + 6;
            maxScrollY = Math.max(0, contentH - viewH);
            if (scrollY > maxScrollY) scrollY = maxScrollY;
            if (scrollY < 0) scrollY = 0;

            // Gambar bubbles dalam clip area
            g.setClip(0, viewTop, w, viewH);
            if (n == 0) {
                g.setColor(COL_TEXT_SUB);
                g.setFont(fMsg);
                g.drawString("Belum ada pesan. Mulai mengetik di QWERTY untuk mengirim!", w / 2, viewTop + viewH / 2, Graphics.TOP | Graphics.HCENTER);
            } else {
                for (int i = 0; i < n; i++) {
                    int by = viewTop + bubbleTops[i] - scrollY;
                    int bh = bubbleBottoms[i] - bubbleTops[i];
                    if (by + bh < viewTop || by > viewBottom) continue;

                    MsgItem m = (MsgItem) msgItems.elementAt(i);
                    Vector lines = (Vector) wrappedList.elementAt(i);
                    boolean hasImg = (m.mediaId != null && m.mediaId.length() > 0);
                    Image thumb = hasImg ? getCachedThumb(m.mediaId) : null;
                    boolean failedImg = hasImg && thumb == null && isThumbFailed(m.mediaId);

                    // Hitung lebar bubble pas dengan isi (sisakan ruang ikon centang jika pesan keluar)
                    int tickSpace = m.fromMe ? 22 : 0;
                    int textMaxW = fSmall.stringWidth(m.time) + tickSpace + 18;
                    if (isGroup && !m.fromMe) {
                        int sw = fBoldSmall.stringWidth(m.sender);
                        if (sw > textMaxW) textMaxW = sw;
                    }
                    for (int li = 0; li < lines.size(); li++) {
                        int lw = fMsg.stringWidth((String) lines.elementAt(li));
                        if (lw > textMaxW) textMaxW = lw;
                    }
                    if (hasImg) {
                        if (thumb != null) {
                            if (thumb.getWidth() > textMaxW) textMaxW = thumb.getWidth();
                        } else if (!failedImg) {
                            if (160 > textMaxW) textMaxW = 160;
                        } else {
                            int mw = fBoldSmall.stringWidth("[Ketuk: Muat Foto]");
                            if (mw > textMaxW) textMaxW = mw;
                        }
                    }
                    int bw = Math.min(maxBubW, textMaxW + padX * 2);
                    int bx = m.fromMe ? (w - bw - 12) : 12;

                    g.setColor(m.fromMe ? COL_BUBBLE_ME : COL_BUBBLE_OTHER);
                    g.fillRoundRect(bx, by, bw, bh, 14, 14);
                    g.setColor(i == selectedMsg ? COL_HEADER : COL_BUBBLE_BORDER);
                    g.drawRoundRect(bx, by, bw, bh, 14, 14);

                    int ty = by + padY;
                    if (isGroup && !m.fromMe) {
                        g.setColor(COL_HEADER);
                        g.setFont(fBoldSmall);
                        g.drawString(truncate(m.sender, fBoldSmall, bw - padX * 2), bx + padX, ty, Graphics.TOP | Graphics.LEFT);
                        ty += smallH + 2;
                    }
                    if (hasImg) {
                        if (thumb != null) {
                            g.drawImage(thumb, bx + padX, ty, Graphics.TOP | Graphics.LEFT);
                            g.setColor(COL_BUBBLE_BORDER);
                            g.drawRect(bx + padX, ty, thumb.getWidth(), thumb.getHeight());
                            ty += thumb.getHeight() + 6;
                        } else if (!failedImg) {
                            int phW = Math.min(160, bw - padX * 2);
                            int phH = 76;
                            g.setColor(0xE2E8F0);
                            g.fillRoundRect(bx + padX, ty, phW, phH, 8, 8);
                            g.setColor(COL_TEXT_SUB);
                            g.setFont(fSmall);
                            g.drawString("Memuat gambar...", bx + padX + phW / 2, ty + (phH - smallH) / 2, Graphics.TOP | Graphics.HCENTER);
                            ty += phH + 6;
                        } else {
                            g.setColor(0x0284C7);
                            g.setFont(fBoldSmall);
                            g.drawString("[Ketuk: Muat Foto]", bx + padX, ty, Graphics.TOP | Graphics.LEFT);
                            ty += smallH + 6;
                        }
                    }
                    g.setColor(COL_TEXT_DARK);
                    g.setFont(fMsg);
                    for (int li = 0; li < lines.size(); li++) {
                        g.drawString((String) lines.elementAt(li), bx + padX, ty, Graphics.TOP | Graphics.LEFT);
                        ty += lineH;
                    }
                    int timeRightX = bx + bw - padX - (m.fromMe ? 20 : 0);
                    int timeY = by + bh - smallH - 4;
                    g.setColor(COL_TEXT_SUB);
                    g.setFont(fSmall);
                    g.drawString(m.time, timeRightX, timeY, Graphics.TOP | Graphics.RIGHT);
                    if (m.fromMe) {
                        drawAckTicks(g, bx + bw - padX - 17, timeY + (smallH / 2) - 4, m.ack);
                    }
                }
            }
            g.setClip(0, 0, w, h);

            // Bar input bawah (Tappable untuk balas)
            g.setColor(COL_FOOTER);
            g.fillRect(0, viewBottom, w, inH);
            g.setColor(COL_DIVIDER);
            g.drawLine(0, viewBottom, w, viewBottom);

            int sendBtnW = w >= 500 ? 86 : 60;
            int boxX = 10;
            int boxY = viewBottom + 7;
            int boxW = w - sendBtnW - 26;
            int boxH = inH - 14;
            g.setColor(0xFFFFFF);
            g.fillRoundRect(boxX, boxY, boxW, boxH, 16, 16);
            g.setColor(COL_BUBBLE_BORDER);
            g.drawRoundRect(boxX, boxY, boxW, boxH, 16, 16);
            g.setColor(COL_TEXT_SUB);
            g.setFont(fSmall);
            String hint = statusText.length() > 0 ? statusText : "Ketik di QWERTY atau ketuk di sini untuk membalas...";
            g.drawString(truncate(hint, fSmall, boxW - 20), boxX + 12, boxY + (boxH - fSmall.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);

            int sbX = w - sendBtnW - 10;
            g.setColor(COL_HEADER);
            g.fillRoundRect(sbX, boxY, sendBtnW, boxH, 16, 16);
            g.setColor(0xFFFFFF);
            g.setFont(fBoldSmall);
            g.drawString("Balas", sbX + sendBtnW / 2, boxY + (boxH - fBoldSmall.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        }

        private void ensureSelectedVisible() {
            if (selectedMsg < 0 || selectedMsg >= bubbleTops.length) return;
            int viewH = getHeight() - headerH() - inputBarH();
            int top = bubbleTops[selectedMsg];
            int bot = bubbleBottoms[selectedMsg];
            if (top - 10 < scrollY) scrollY = Math.max(0, top - 10);
            if (bot + 10 > scrollY + viewH) scrollY = Math.min(maxScrollY, bot + 10 - viewH);
        }

        protected void keyPressed(int keyCode) {
            // Tombol Escape / Back fisik BlackBerry
            if (keyCode == 27) {
                closeChatRoom();
                return;
            }
            int act = 0;
            try { act = getGameAction(keyCode); } catch (Exception e) {}

            if (act == UP) {
                if (selectedMsg > 0) {
                    selectedMsg--;
                    ensureSelectedVisible();
                } else {
                    scrollY = Math.max(0, scrollY - 40);
                }
                repaint();
                return;
            }
            if (act == DOWN) {
                if (selectedMsg < msgItems.size() - 1) {
                    selectedMsg++;
                    ensureSelectedVisible();
                } else {
                    scrollY = Math.min(maxScrollY, scrollY + 40);
                }
                repaint();
                return;
            }
            if (act == FIRE || keyCode == 10 || keyCode == 13) {
                String mediaId = getSelectedMediaId();
                if (mediaId != null) downloadAndShowPhoto(mediaId);
                else openComposeBox("");
                return;
            }
            // Mulai mengetik langsung di keyboard QWERTY BB 9900 -> langsung buka ComposeBox dengan huruf pertama!
            if (keyCode >= 32 && keyCode <= 126) {
                openComposeBox(String.valueOf((char) keyCode));
            }
        }

        protected void pointerPressed(int x, int y) {
            pressY = y;
            dragged = false;
        }

        protected void pointerDragged(int x, int y) {
            if (pressY >= 0) {
                int dy = y - pressY;
                if (Math.abs(dy) > 6) {
                    dragged = true;
                    scrollY -= dy;
                    if (scrollY < 0) scrollY = 0;
                    if (scrollY > maxScrollY) scrollY = maxScrollY;
                    pressY = y;
                    repaint();
                }
            }
        }

        protected void pointerReleased(int x, int y) {
            if (dragged) {
                dragged = false;
                pressY = -1;
                return;
            }
            int w = getWidth();
            int h = getHeight();
            int hdrH = headerH();
            int inH = inputBarH();

            // Header taps
            if (y < hdrH) {
                int rBtnW = w >= 500 ? 64 : 44;
                if (x <= 46) {
                    closeChatRoom();
                } else if (x >= w - rBtnW - 6) {
                    openCameraScreen();
                } else if (x >= w - rBtnW * 2 - 12) {
                    loadOlderMessages();
                }
                return;
            }
            // Input bar bottom tap
            if (y >= h - inH) {
                openComposeBox("");
                return;
            }
            // Tap bubble -> pilih & jika ada foto langsung buka
            int contentY = y - hdrH + scrollY;
            for (int i = 0; i < bubbleTops.length; i++) {
                if (contentY >= bubbleTops[i] && contentY <= bubbleBottoms[i]) {
                    selectedMsg = i;
                    repaint();
                    MsgItem m = (MsgItem) msgItems.elementAt(i);
                    if (m.mediaId != null && m.mediaId.length() > 0) {
                        downloadAndShowPhoto(m.mediaId);
                    }
                    return;
                }
            }
        }
    }

    // ============================================================
    // Canvas 3 & 4: Penampil Foto & Kamera BB 9900
    // ============================================================
    private class PhotoViewCanvas extends Canvas {
        private Image img;
        private Font fSmall = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        PhotoViewCanvas(Image img) {
            this.img = img;
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0x000000);
            g.fillRect(0, 0, w, h);
            if (img != null) {
                g.drawImage(img, w / 2, h / 2, Graphics.HCENTER | Graphics.VCENTER);
            }
            g.setColor(0xCBD5E1);
            g.setFont(fSmall);
            g.drawString("Ketuk layar / tekan Back untuk kembali", w / 2, h - fSmall.getHeight() - 6, Graphics.TOP | Graphics.HCENTER);
        }

        protected void keyPressed(int keyCode) {
            photoCanvas = null;
            display.setCurrent(chatRoomCanvas != null ? (Displayable) chatRoomCanvas : chatListCanvas);
        }

        protected void pointerReleased(int x, int y) {
            photoCanvas = null;
            display.setCurrent(chatRoomCanvas != null ? (Displayable) chatRoomCanvas : chatListCanvas);
        }
    }

    private class CameraCanvas extends Canvas {
        private String info = "Membuka kamera...";
        private Font fSmall = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_SMALL);

        void setInfo(String s) {
            info = s;
            repaint();
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0x000000);
            g.fillRect(0, 0, w, h);
            g.setColor(COL_HEADER);
            g.fillRect(0, 0, w, 28);
            g.setColor(0xFFFFFF);
            g.setFont(fSmall);
            g.drawString("Kamera WokaBBWA", w / 2, 6, Graphics.TOP | Graphics.HCENTER);
            g.drawString(info, w / 2, h - 24, Graphics.TOP | Graphics.HCENTER);
        }

        protected void keyPressed(int keyCode) {
            if (keyCode == 27) {
                releaseCamera();
                mediaBusy = false;
                display.setCurrent(chatRoomCanvas);
                return;
            }
            int act = 0;
            try { act = getGameAction(keyCode); } catch (Exception e) {}
            if (act == FIRE || keyCode == 10 || keyCode == 13 || keyCode == ' ') {
                snapAndSendCamera();
            }
        }

        protected void pointerReleased(int x, int y) {
            snapAndSendCamera();
        }
    }

    // ============================================================
    // Helper UI & Utilitas CLDC 1.1
    // ============================================================
    private void drawAckTicks(Graphics g, int x, int y, int ack) {
        if (ack < 0) {
            // Gagal kirim (!)
            g.setColor(0xDC2626);
            g.fillRect(x + 7, y, 2, 6);
            g.fillRect(x + 7, y + 8, 2, 2);
            return;
        }
        if (ack == 1) {
            // Pending / jam kecil abu-abu
            g.setColor(0x8696A0);
            g.drawArc(x + 3, y, 9, 9, 0, 360);
            g.drawLine(x + 7, y + 2, x + 7, y + 5);
            g.drawLine(x + 7, y + 5, x + 10, y + 5);
            return;
        }
        int col = (ack >= 4) ? 0x34B7F1 : 0x667781; // Biru WA jika dibaca (4), abu-abu jika terkirim/sampai (2/3)
        g.setColor(col);
        if (ack == 2) {
            // Centang 1 (stroke 2px agar tajam di layar 640x480 BB 9900)
            drawSingleCheck(g, x + 4, y + 1);
        } else if (ack >= 3) {
            // Centang 2 (abu-abu untuk 3, biru untuk 4+)
            drawSingleCheck(g, x, y + 1);
            drawSingleCheck(g, x + 5, y + 1);
        }
    }

    private void drawSingleCheck(Graphics g, int x, int y) {
        g.drawLine(x, y + 4, x + 3, y + 7);
        g.drawLine(x + 3, y + 7, x + 9, y);
        g.drawLine(x, y + 5, x + 3, y + 8);
        g.drawLine(x + 3, y + 8, x + 9, y + 1);
    }

    private void drawAvatar(Graphics g, int x, int y, int size, String name) {
        int hash = 0;
        if (name != null) {
            for (int i = 0; i < name.length(); i++) hash = hash * 31 + name.charAt(i);
        }
        int col = AVATAR_COLORS[Math.abs(hash) % AVATAR_COLORS.length];
        g.setColor(col);
        g.fillArc(x, y, size, size, 0, 360);
        String initial = (name != null && name.length() > 0) ? name.substring(0, 1).toUpperCase() : "?";
        Font f = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
        g.setFont(f);
        g.setColor(0xFFFFFF);
        g.drawString(initial, x + size / 2, y + (size - f.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    private void showAlert(String title, String body, AlertType type, Displayable next) {
        Alert a = new Alert(title, body, null, type);
        a.setTimeout(3500);
        display.setCurrent(a, next);
    }

    private static String cat(String a, String b) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).toString();
    }

    private static String cat3(String a, String b, String c) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).append(c == null ? "" : c).toString();
    }

    private static String truncate(String s, Font f, int maxW) {
        if (s == null) return "";
        if (maxW <= 16 || f.stringWidth(s) <= maxW) return s;
        int end = s.length();
        while (end > 1 && f.stringWidth(cat(s.substring(0, end), "...")) > maxW) {
            end--;
        }
        return cat(s.substring(0, end), "...");
    }

    private static Vector wrapText(String text, Font f, int maxW) {
        Vector out = new Vector();
        if (text == null || text.length() == 0) {
            out.addElement("");
            return out;
        }
        int len = text.length();
        int start = 0;
        while (start < len) {
            int end = start;
            int lastSpace = -1;
            while (end < len) {
                char c = text.charAt(end);
                if (c == '\n') break;
                if (c == ' ') lastSpace = end;
                if (f.stringWidth(text.substring(start, end + 1)) > maxW) {
                    if (lastSpace > start) end = lastSpace;
                    else if (end == start) end = start + 1;
                    break;
                }
                end++;
            }
            out.addElement(text.substring(start, end).trim());
            start = end;
            while (start < len && (text.charAt(start) == ' ' || text.charAt(start) == '\n')) {
                start++;
            }
        }
        if (out.size() == 0) out.addElement("");
        return out;
    }

    private static Vector splitString(String str, char delim) {
        Vector res = new Vector();
        if (str == null) return res;
        int start = 0;
        int len = str.length();
        for (int i = 0; i < len; i++) {
            if (str.charAt(i) == delim) {
                res.addElement(str.substring(start, i));
                start = i + 1;
            }
        }
        res.addElement(str.substring(start));
        return res;
    }

    private static int parseIntSafe(String s, int defVal) {
        if (s == null) return defVal;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return defVal;
        }
    }

    private static String trimTrailingSlashes(String s) {
        if (s == null) return "";
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '/') end--;
        return s.substring(0, end);
    }

    // Model data ringan CLDC 1.1
    private static class ChatItem {
        String jid;
        String name;
        String time;
        String preview;
        int unread;
    }

    private static class ContactItem {
        String jid;
        String name;
        String bare;
    }

    private static class MsgItem {
        boolean fromMe;
        String sender;
        String time;
        String text;
        String mediaId;
        String mediaType;
        int ack;
    }
}
