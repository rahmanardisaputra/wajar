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

    private Form settingsForm;
    private TextField tfUrl;
    private TextField tfPin;
    private StringItem stInfo;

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

    private ChatCanvas chatCanvas;
    private Vector rawMessages = new Vector();
    private int msgOffset = 0;
    private boolean hasMoreMsgs = false;

    private List photoList;
    private Vector photoIds = new Vector();
    private Form photoForm;
    private String currentJid = "";
    private String currentName = "";

    private TextBox replyBox;
    private Form newChatForm;
    private TextField tfNewNumber;

    private Command cmdConnect = new Command("Hubungkan", Command.OK, 1);
    private Command cmdExit = new Command("Keluar", Command.EXIT, 7);

    private Command cmdOpen = new Command("Buka", Command.OK, 1);
    private Command cmdRefresh = new Command("Refresh (#)", Command.SCREEN, 2);
    private Command cmdNewChat = new Command("Chat Baru", Command.SCREEN, 3);
    private Command cmdSwitchTab = new Command("Tab Chat/Grup", Command.SCREEN, 4);
    private Command cmdSettings = new Command("Pengaturan", Command.SCREEN, 5);
    private Command cmdLogout = new Command("Logout WA", Command.SCREEN, 6);

    private Command cmdCheckLogin = new Command("Cek Status (5)", Command.OK, 1);
    private Command cmdRefreshQr = new Command("Refresh QR (#)", Command.SCREEN, 2);
    private Command cmdPairMode = new Command("Kode 8 Digit", Command.SCREEN, 3);
    private Command cmdReqPair = new Command("Minta Kode", Command.OK, 1);

    private Command cmdReply = new Command("Balas (5)", Command.OK, 1);
    private Command cmdLoadMore = new Command("Pesan Lama (*)", Command.SCREEN, 2);
    private Command cmdViewPhoto = new Command("Lihat Foto", Command.SCREEN, 3);
    private Command cmdBack = new Command("Kembali", Command.BACK, 4);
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
    }

    private void loadConfig() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RMS_NAME, true);
            if (rs.getNumRecords() >= 2) {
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
            while (rs.getNumRecords() < 2) {
                rs.addRecord(new byte[0], 0, 0);
            }
            rs.setRecord(1, b1, 0, b1.length);
            rs.setRecord(2, b2, 0, b2.length);
            hasSavedConfig = true;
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
    }

    private void showSettingsScreen() {
        settingsForm = new Form("Nokia WA Setup");
        tfUrl = new TextField("URL Server:", serverUrl, 120, TextField.URL);
        tfPin = new TextField("Kunci/PIN Server:", pin, 40, TextField.PASSWORD);
        stInfo = new StringItem("Info:", "Koneksi memakai enkripsi ChaCha20 + HMAC.");
        settingsForm.append(tfUrl);
        settingsForm.append(tfPin);
        settingsForm.append(stInfo);
        settingsForm.addCommand(cmdConnect);
        settingsForm.addCommand(cmdLogout);
        settingsForm.addCommand(cmdExit);
        settingsForm.setCommandListener(this);
        display.setCurrent(settingsForm);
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
                        String state = parts[1];
                        if ("connected".equals(state)) {
                            currentTab = 0;
                            currentPage = 1;
                            fetchChats(currentTab, currentPage);
                        } else if ("qr".equals(state)) {
                            showQrLoginScreen();
                        } else {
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
            chatListCanvas.addCommand(cmdSwitchTab);
            chatListCanvas.addCommand(cmdSettings);
            chatListCanvas.addCommand(cmdLogout);
            chatListCanvas.addCommand(cmdExit);
            chatListCanvas.setCommandListener(this);
        }
        chatListCanvas.setLoading(true);
        display.setCurrent(chatListCanvas);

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
        photoIds.removeAllElements();
        msgOffset = 0;
        hasMoreMsgs = false;

        chatCanvas = new ChatCanvas(name);
        chatCanvas.setStatus("memuat...");
        chatCanvas.addCommand(cmdReply);
        chatCanvas.addCommand(cmdRefresh);
        chatCanvas.addCommand(cmdBack);
        chatCanvas.setCommandListener(this);
        display.setCurrent(chatCanvas);
        fetchMessages(false);
    }

    private void fetchMessages(final boolean loadOlder) {
        if (busyLoading) return;
        busyLoading = true;
        final int reqOffset = loadOlder ? msgOffset : 0;
        if (chatCanvas != null) {
            chatCanvas.setStatus(loadOlder ? "muat lama..." : "memuat...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("MSGS|").append(currentJid)
                        .append("|").append(MSGS_PER_PAGE)
                        .append("|").append(reqOffset).toString();
                    String res = rpcText(cmd);
                    Vector lines = splitLines(res);
                    if (lines.size() == 0) return;
                    String header = (String) lines.elementAt(0);
                    if (!header.startsWith("OK|")) {
                        showAlert("Error", header, AlertType.ERROR, chatCanvas);
                        return;
                    }
                    String[] hParts = splitByPipe(header);
                    hasMoreMsgs = (hParts.length >= 3 && "1".equals(hParts[2].trim()));

                    Vector chunk = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String[] cols = splitByPipe((String) lines.elementAt(i));
                        if (cols.length >= 4) {
                            String[] clean = new String[5];
                            clean[0] = cols[0];
                            clean[1] = cols[1];
                            clean[2] = cols[2];
                            clean[3] = cols[3];
                            clean[4] = (cols.length >= 5) ? cols[4] : "";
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
                } catch (Exception e) {
                    if (chatCanvas != null) {
                        chatCanvas.setStatus("offline | #Refr");
                    }
                    showAlert("Error Pesan", e.toString(), AlertType.ERROR, chatCanvas);
                } finally {
                    busyLoading = false;
                }
            }
        }).start();
    }

    private void rebuildChatDisplay(boolean keepTop) {
        Vector displayMsgs = new Vector();
        Vector newPhotoIds = new Vector();
        Vector newPhotoLabels = new Vector();

        for (int i = 0; i < rawMessages.size(); i++) {
            String[] orig = (String[]) rawMessages.elementAt(i);
            String[] copy = new String[5];
            copy[0] = orig[0];
            copy[1] = orig[1];
            copy[2] = orig[2];
            copy[3] = orig[3];
            copy[4] = orig[4];
            if (copy[4].length() > 0) {
                newPhotoIds.addElement(copy[4]);
                int num = newPhotoIds.size();
                String lbl = new StringBuffer("#").append(num)
                    .append(" [").append(copy[2]).append("] ").append(copy[3]).toString();
                newPhotoLabels.addElement(lbl);
                copy[3] = new StringBuffer("[#").append(num).append("] ").append(copy[3]).toString();
            }
            displayMsgs.addElement(copy);
        }

        photoIds = newPhotoIds;
        photoList = new List("Pilih Foto", Choice.IMPLICIT);
        for (int i = 0; i < newPhotoLabels.size(); i++) {
            photoList.append((String) newPhotoLabels.elementAt(i), null);
        }
        photoList.setSelectCommand(cmdOpen);
        photoList.addCommand(cmdBack);
        photoList.setCommandListener(NokiaWAMidlet.this);

        chatCanvas.removeCommand(cmdLoadMore);
        if (hasMoreMsgs) chatCanvas.addCommand(cmdLoadMore);
        chatCanvas.removeCommand(cmdViewPhoto);
        if (photoIds.size() > 0) chatCanvas.addCommand(cmdViewPhoto);
        chatCanvas.setMessages(displayMsgs, hasMoreMsgs, keepTop);
        chatCanvas.setStatus("#Refr | 5:Balas");
    }

    private void openPhotoMenu() {
        if (photoIds.size() == 0) {
            showAlert("Info", "Tidak ada foto di chat ini.", AlertType.INFO, chatCanvas);
        } else if (photoIds.size() == 1) {
            viewPhotoById((String) photoIds.elementAt(0), "#1");
        } else {
            display.setCurrent(photoList);
        }
    }

    private void viewPhotoById(final String mediaId, final String label) {
        if (chatCanvas != null) {
            chatCanvas.setStatus("mengunduh foto...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] imgBytes = rpcBytes(cat("IMG|", mediaId));
                    if (imgBytes.length == 0) {
                        showAlert("Foto", "Foto sudah terhapus/kadaluarsa di server.", AlertType.WARNING, chatCanvas);
                        chatCanvas.setStatus("#Refr | 5:Balas");
                        return;
                    }
                    Image img = Image.createImage(imgBytes, 0, imgBytes.length);
                    photoForm = new Form(cat("Foto ", label));
                    photoForm.append(new ImageItem("", img, ImageItem.LAYOUT_CENTER, "Foto"));
                    photoForm.addCommand(cmdBack);
                    photoForm.setCommandListener(NokiaWAMidlet.this);
                    chatCanvas.setStatus("#Refr | 5:Balas");
                    display.setCurrent(photoForm);
                } catch (Exception e) {
                    if (chatCanvas != null) chatCanvas.setStatus("#Refr | 5:Balas");
                    showAlert("Gagal Foto", e.toString(), AlertType.ERROR, chatCanvas);
                }
            }
        }).start();
    }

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
        if (chatCanvas != null) {
            chatCanvas.setStatus("mengirim...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("SEND|").append(currentJid).append("|").append(text).toString();
                    String res = rpcText(cmd);
                    if (res.startsWith("OK|")) {
                        fetchMessages(false);
                    } else {
                        if (chatCanvas != null) chatCanvas.setStatus("#Refr | 5:Balas");
                        showAlert("Gagal Kirim", res, AlertType.ERROR, chatCanvas);
                    }
                } catch (Exception e) {
                    if (chatCanvas != null) chatCanvas.setStatus("#Refr | 5:Balas");
                    showAlert("Error Kirim", e.toString(), AlertType.ERROR, chatCanvas);
                }
            }
        }).start();
    }

    private void showContactsPicker() {
        chatListCanvas.setLoading(true);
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

    public void commandAction(Command c, Displayable d) {
        if (c == cmdExit) {
            destroyApp(true);
            notifyDestroyed();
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
        } else if (c == cmdLoadMore && d == chatCanvas) {
            if (hasMoreMsgs) fetchMessages(true);
        } else if (c == cmdOpen && d == chatListCanvas) {
            ChatItem sel = chatListCanvas.getSelected();
            if (sel != null) {
                sel.unread = 0;
                openChatRoom(sel.jid, sel.name);
            }
        } else if ((c == cmdOpen || c == List.SELECT_COMMAND) && d == photoList) {
            int idx = photoList.getSelectedIndex();
            if (idx >= 0 && idx < photoIds.size()) {
                viewPhotoById((String) photoIds.elementAt(idx), cat("#", String.valueOf(idx + 1)));
            }
        } else if (c == cmdNewChat) {
            showContactsPicker();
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
        } else if (c == cmdViewPhoto) {
            openPhotoMenu();
        } else if (c == cmdSend) {
            sendCurrentReply();
        } else if (c == cmdBack) {
            if (d == pairForm || d == pairCodeCanvas) {
                showQrLoginScreen();
            } else if (d == chatCanvas) {
                display.setCurrent(chatListCanvas);
                fetchChats(currentTab, 1);
            } else if (d == newChatForm || d == contactList) {
                display.setCurrent(chatListCanvas);
            } else if (d == replyBox || d == photoForm || d == photoList) {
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
        HttpConnection conn = null;
        OutputStream os = null;
        InputStream is = null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            byte[] reqPlain = cmd.getBytes("UTF-8");
            byte[] reqEnc = CryptoUtil.encryptPacket(pin, reqPlain);

            conn = (HttpConnection) Connector.open(cat(serverUrl, "/j2me/rpc"), Connector.READ_WRITE, true);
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

            is = conn.openInputStream();
            byte[] buf = new byte[512];
            int len;
            while ((len = is.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            byte[] respEnc = baos.toByteArray();
            byte[] respPlain = CryptoUtil.decryptPacket(pin, respEnc);
            if (respPlain == null) {
                throw new IOException("Dekripsi/MAC gagal");
            }
            return respPlain;
        } finally {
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
            if (keyCode == KEY_POUND) {
                fetchChats(currentTab, 1);
                return;
            }
            if (keyCode == KEY_NUM0) {
                if (currentPage < totalPages) fetchChats(currentTab, currentPage + 1);
                return;
            }
            if (keyCode == KEY_STAR) {
                if (currentPage > 1) fetchChats(currentTab, currentPage - 1);
                return;
            }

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
                    if (selected >= topIndex + visibleRows) {
                        topIndex = selected - visibleRows + 1;
                    }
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
            g.setColor(0xFFFFFF);
            g.setFont(fHeader);
            g.drawString("WhatsApp", 8, 3, Graphics.TOP | Graphics.LEFT);
            g.setColor(0xA5D6A7);
            g.setFont(fSub);
            String rightLabel = loading
                ? "memuat..."
                : new StringBuffer("Hal ").append(currentPage).append("/").append(totalPages).toString();
            g.drawString(rightLabel, w - 8, 6, Graphics.TOP | Graphics.RIGHT);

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
        private Vector bubbles = new Vector();
        private boolean showLoadMoreBanner = false;
        private int scrollY = 0;
        private int totalHeight = 0;

        private final Font fBold = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fText = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        private final Font fTime = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        ChatCanvas(String title) { this.title = title; }

        void setStatus(String s) { this.status = s; repaint(); }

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
                        g.setColor(b.fromMe ? 0xDCF8C6 : 0xFFFFFF);
                        g.fillRect(bx, y, b.contentW, b.bh);
                        g.setColor(0xCCCCCC);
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

                        g.setColor(0x667781);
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
            g.drawString(title, 6, 2, Graphics.TOP | Graphics.LEFT);
            g.setColor(0xA5D6A7);
            g.setFont(fTime);
            g.drawString(status, 6, 16, Graphics.TOP | Graphics.LEFT);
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
            if (keyCode == KEY_POUND) {
                fetchQrImage();
                return;
            }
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

            // Latar putih bersih agar kamera Android mudah scan QR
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
            g.drawString(status, w / 2, cy + 38, Graphics.TOP | Graphics.HCENTER);
        }
    }
}
