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
import javax.microedition.lcdui.Image;
import javax.microedition.lcdui.ImageItem;
import javax.microedition.lcdui.List;
import javax.microedition.lcdui.StringItem;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.midlet.MIDlet;
import javax.microedition.rms.RecordStore;

public class NokiaWABTMidlet extends MIDlet implements CommandListener, DiscoveryListener {
    private static final String RMS_NAME = "wabt_bt_cfg";

    private Display display;

    private String btAddr = "";
    private String btChannel = "4";
    private String btServiceUrl = "";
    private String pin = "1234";

    private StreamConnection btConn;
    private InputStream btIn;
    private OutputStream btOut;

    private Form settingsForm;
    private TextField tfAddr;
    private TextField tfChan;
    private TextField tfPin;
    private StringItem stInfo;

    private List btDeviceList;
    private Vector btDevices = new Vector();
    private final Object scanLock = new Object();
    private boolean scanning = false;
    private final Object sdpLock = new Object();
    private boolean searchingSdp = false;
    private String foundSdpUrl = "";

    private ChatListCanvas chatListCanvas;
    private SplashCanvas splashCanvas;
    private List contactList;
    private Vector contactJids = new Vector();
    private Vector contactNames = new Vector();
    private ChatCanvas chatCanvas;
    private List photoList;
    private Vector photoIds = new Vector();
    private Form photoForm;
    private String currentJid = "";
    private String currentName = "";

    private TextBox replyBox;
    private Form newChatForm;
    private TextField tfNewNumber;

    private Command cmdScan = new Command("Scan BT", Command.OK, 1);
    private Command cmdConnect = new Command("Hubungkan", Command.SCREEN, 2);
    private Command cmdExit = new Command("Keluar", Command.EXIT, 3);

    private Command cmdPickDev = new Command("Pilih", Command.OK, 1);
    private Command cmdOpen = new Command("Buka", Command.OK, 1);
    private Command cmdRefresh = new Command("Refresh", Command.SCREEN, 2);
    private Command cmdNewChat = new Command("Chat Baru", Command.SCREEN, 3);
    private Command cmdSettings = new Command("Ganti BT", Command.SCREEN, 4);

    private Command cmdReply = new Command("Balas", Command.OK, 1);
    private Command cmdViewPhoto = new Command("Lihat Foto", Command.SCREEN, 2);
    private Command cmdBack = new Command("Kembali", Command.BACK, 3);
    private Command cmdSend = new Command("Kirim", Command.OK, 1);
    private Command cmdStartChat = new Command("Mulai", Command.OK, 1);

    private boolean started = false;

    protected void startApp() {
        if (!started) {
            started = true;
            display = Display.getDisplay(this);
            loadConfig();
            if (cleanMac(btAddr).length() == 12) {
                showSplash("Menghubungkan Bluetooth...");
                connectInBackground();
            } else {
                showSettingsScreen();
            }
        }
    }

    protected void pauseApp() {
    }

    protected void destroyApp(boolean unconditional) {
        closeBt();
    }

    private void closeBt() {
        if (btIn != null) { try { btIn.close(); } catch (Exception e) {} btIn = null; }
        if (btOut != null) { try { btOut.close(); } catch (Exception e) {} btOut = null; }
        if (btConn != null) { try { btConn.close(); } catch (Exception e) {} btConn = null; }
    }

    private void loadConfig() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RMS_NAME, true);
            if (rs.getNumRecords() >= 3) {
                btAddr = new String(rs.getRecord(1), "UTF-8");
                btChannel = new String(rs.getRecord(2), "UTF-8");
                pin = new String(rs.getRecord(3), "UTF-8");
            }
            if (rs.getNumRecords() >= 4) {
                btServiceUrl = new String(rs.getRecord(4), "UTF-8");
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
            byte[] b2 = btChannel.getBytes("UTF-8");
            byte[] b3 = pin.getBytes("UTF-8");
            byte[] b4 = btServiceUrl.getBytes("UTF-8");
            while (rs.getNumRecords() < 4) {
                rs.addRecord(new byte[0], 0, 0);
            }
            rs.setRecord(1, b1, 0, b1.length);
            rs.setRecord(2, b2, 0, b2.length);
            rs.setRecord(3, b3, 0, b3.length);
            rs.setRecord(4, b4, 0, b4.length);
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
        settingsForm = new Form("Nokia WA Bluetooth");
        tfAddr = new TextField("MAC BT Laptop (opsional):", btAddr, 20, TextField.ANY);
        tfChan = new TextField("Channel RFCOMM:", btChannel, 4, TextField.NUMERIC);
        tfPin = new TextField("PIN Server:", pin, 20, TextField.NUMERIC);
        stInfo = new StringItem("Info:", "Tekan 'Scan BT' untuk pilih Android/Laptop lalu 'Hubungkan'.");
        settingsForm.append(tfAddr);
        settingsForm.append(tfChan);
        settingsForm.append(tfPin);
        settingsForm.append(stInfo);
        settingsForm.addCommand(cmdScan);
        settingsForm.addCommand(cmdConnect);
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

    private void startBluetoothScan() {
        stInfo.setText("Mencari perangkat Bluetooth...");
        btDevices.removeAllElements();
        new Thread(new Runnable() {
            public void run() {
                try {
                    LocalDevice local = LocalDevice.getLocalDevice();
                    DiscoveryAgent agent = local.getDiscoveryAgent();

                    RemoteDevice[] preknown = agent.retrieveDevices(DiscoveryAgent.PREKNOWN);
                    if (preknown != null) {
                        for (int i = 0; i < preknown.length; i++) {
                            addUniqueDevice(preknown[i]);
                        }
                    }

                    scanning = true;
                    agent.startInquiry(DiscoveryAgent.GIAC, NokiaWABTMidlet.this);
                    synchronized (scanLock) {
                        while (scanning) {
                            scanLock.wait();
                        }
                    }

                    btDeviceList = new List("Pilih Laptop BT", Choice.IMPLICIT);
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
                    stInfo.setText("Pilih laptop dari daftar.");
                } catch (Exception e) {
                    stInfo.setText(cat("Scan gagal: ", e.toString()));
                }
            }
        }).start();
    }

    private void addUniqueDevice(RemoteDevice rd) {
        String addr = rd.getBluetoothAddress();
        for (int i = 0; i < btDevices.size(); i++) {
            RemoteDevice existing = (RemoteDevice) btDevices.elementAt(i);
            if (existing.getBluetoothAddress().equals(addr)) {
                return;
            }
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
            if (u != null && u.length() > 0) {
                foundSdpUrl = u;
            }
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
            LocalDevice local = LocalDevice.getLocalDevice();
            DiscoveryAgent agent = local.getDiscoveryAgent();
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
        String s = raw.trim().toUpperCase();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private void ensureConnected() throws IOException {
        if (btConn != null && btIn != null && btOut != null) {
            return;
        }
        closeBt();
        String mac = cleanMac(btAddr);
        if (mac.length() != 12) {
            throw new IOException("MAC BT belum diisi / salah");
        }

        // 1. Fast-connect memakai savedServiceUrl
        if (btServiceUrl != null && btServiceUrl.length() > 0) {
            try {
                btConn = (StreamConnection) Connector.open(btServiceUrl);
                btOut = btConn.openOutputStream();
                btIn = btConn.openInputStream();
                return;
            } catch (IOException e) {
                closeBt();
            }
        }

        // 2. Fallback: direct SDP search UUID 0x1101 ke savedMacAddress (tanpa inquiry)
        String sdpUrl = findSdpByMac(mac);
        if (sdpUrl != null && sdpUrl.length() > 0) {
            btServiceUrl = sdpUrl;
            saveConfig();
            btConn = (StreamConnection) Connector.open(btServiceUrl);
            btOut = btConn.openOutputStream();
            btIn = btConn.openInputStream();
            return;
        }

        // 3. Fallback terakhir: channel manual
        String fallbackUrl = new StringBuffer("btspp://").append(mac)
            .append(":").append(btChannel)
            .append(";authenticate=false;encrypt=false;master=false").toString();
        btConn = (StreamConnection) Connector.open(fallbackUrl);
        btOut = btConn.openOutputStream();
        btIn = btConn.openInputStream();
    }

    private synchronized Vector btRequest(String cmdLine) throws IOException {
        try {
            ensureConnected();
            return sendAndRead(cmdLine);
        } catch (IOException e) {
            closeBt();
            ensureConnected();
            return sendAndRead(cmdLine);
        }
    }

    private synchronized byte[] btRequestBytes(String cmdLine) throws IOException {
        try {
            ensureConnected();
            return sendAndReadBytes(cmdLine);
        } catch (IOException e) {
            closeBt();
            ensureConnected();
            return sendAndReadBytes(cmdLine);
        }
    }

    private Vector sendAndRead(String cmdLine) throws IOException {
        byte[] outBytes = cat(cmdLine, "\n").getBytes("UTF-8");
        btOut.write(outBytes);
        btOut.flush();

        String header = readLineUtf8(btIn);
        if (header == null) {
            throw new IOException("Koneksi BT terputus");
        }
        Vector res = new Vector();
        if (header.startsWith("LEN|")) {
            int count = 0;
            try {
                count = Integer.parseInt(header.substring(4).trim());
            } catch (Exception e) {}
            for (int i = 0; i < count; i++) {
                String l = readLineUtf8(btIn);
                if (l == null) break;
                res.addElement(l);
            }
        } else {
            res.addElement(header);
        }
        return res;
    }

    private byte[] sendAndReadBytes(String cmdLine) throws IOException {
        byte[] outBytes = cat(cmdLine, "\n").getBytes("UTF-8");
        btOut.write(outBytes);
        btOut.flush();

        String header = readLineUtf8(btIn);
        if (header == null || !header.startsWith("BYTES|")) {
            throw new IOException("Respon gambar tidak valid");
        }
        int len = 0;
        try {
            len = Integer.parseInt(header.substring(6).trim());
        } catch (Exception e) {}
        if (len <= 0) {
            return new byte[0];
        }
        byte[] data = new byte[len];
        int off = 0;
        while (off < len) {
            int r = btIn.read(data, off, len - off);
            if (r == -1) throw new IOException("Gambar terputus");
            off += r;
        }
        return data;
    }

    private static String readLineUtf8(InputStream is) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = is.read()) != -1) {
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                baos.write(b);
            }
        }
        if (b == -1 && baos.size() == 0) {
            return null;
        }
        return new String(baos.toByteArray(), "UTF-8");
    }

    private void doConnect() {
        btAddr = cleanMac(tfAddr.getString());
        btChannel = tfChan.getString().trim();
        if (btChannel.length() == 0) btChannel = "4";
        pin = tfPin.getString().trim();
        saveConfig();

        showSplash("Menghubungkan Bluetooth...");
        connectInBackground();
    }

    private void connectInBackground() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Vector lines = btRequest(cat("STATUS|", pin));
                    String res = lines.size() > 0 ? (String) lines.elementAt(0) : "ERR|Kosong";
                    String[] parts = splitByPipe(res);
                    if (parts.length >= 2 && "OK".equals(parts[0])) {
                        String state = parts[1];
                        if ("connected".equals(state)) {
                            fetchChats();
                        } else if ("qr".equals(state)) {
                            showSettingsScreen();
                            stInfo.setText("Menunggu scan QR di server...");
                            showAlert("Scan QR", "Silakan scan QR WhatsApp di server Anda.", AlertType.INFO, settingsForm);
                        } else {
                            showSettingsScreen();
                            stInfo.setText(cat("Status: ", state));
                            showAlert("Status WA", cat("Status: ", state), AlertType.INFO, settingsForm);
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

    private void fetchChats() {
        if (chatListCanvas == null) {
            chatListCanvas = new ChatListCanvas();
            chatListCanvas.addCommand(cmdOpen);
            chatListCanvas.addCommand(cmdRefresh);
            chatListCanvas.addCommand(cmdNewChat);
            chatListCanvas.addCommand(cmdSettings);
            chatListCanvas.addCommand(cmdExit);
            chatListCanvas.setCommandListener(this);
        }
        chatListCanvas.setLoading(true);
        display.setCurrent(chatListCanvas);

        new Thread(new Runnable() {
            public void run() {
                try {
                    Vector lines = btRequest(cat("CHATS|", pin));
                    if (lines.size() == 0) {
                        showAlert("Error", "Respon kosong", AlertType.ERROR, settingsForm);
                        return;
                    }
                    String header = (String) lines.elementAt(0);
                    if (!header.startsWith("OK|")) {
                        showAlert("Error", header, AlertType.ERROR, settingsForm);
                        return;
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
                            items.addElement(ci);
                        }
                    }
                    chatListCanvas.setItems(items);
                } catch (Exception e) {
                    chatListCanvas.setLoading(false);
                    showAlert("Error Chat", e.toString(), AlertType.ERROR, settingsForm);
                }
            }
        }).start();
    }

    private void openChatRoom(final String jid, final String name) {
        currentJid = jid;
        currentName = name;
        photoIds.removeAllElements();
        chatCanvas = new ChatCanvas(name);
        chatCanvas.setStatus("memuat...");
        chatCanvas.addCommand(cmdReply);
        chatCanvas.addCommand(cmdRefresh);
        chatCanvas.addCommand(cmdBack);
        chatCanvas.setCommandListener(this);
        display.setCurrent(chatCanvas);
        fetchMessages();
    }

    private void fetchMessages() {
        if (chatCanvas != null) {
            chatCanvas.setStatus("memuat...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("MSGS|").append(pin).append("|").append(currentJid).toString();
                    Vector lines = btRequest(cmd);
                    if (lines.size() == 0) return;
                    String header = (String) lines.elementAt(0);
                    if (!header.startsWith("OK|")) {
                        showAlert("Error", header, AlertType.ERROR, chatCanvas);
                        return;
                    }
                    Vector msgs = new Vector();
                    Vector newPhotoIds = new Vector();
                    Vector newPhotoLabels = new Vector();
                    for (int i = 1; i < lines.size(); i++) {
                        String[] cols = splitByPipe((String) lines.elementAt(i));
                        if (cols.length >= 4) {
                            if (cols.length >= 5 && cols[4].length() > 0) {
                                newPhotoIds.addElement(cols[4]);
                                int num = newPhotoIds.size();
                                String lbl = new StringBuffer("#").append(num)
                                    .append(" [").append(cols[2]).append("] ").append(cols[3]).toString();
                                newPhotoLabels.addElement(lbl);
                                cols[3] = new StringBuffer("[#").append(num).append("] ").append(cols[3]).toString();
                            }
                            msgs.addElement(cols);
                        }
                    }
                    photoIds = newPhotoIds;
                    photoList = new List("Pilih Foto", Choice.IMPLICIT);
                    for (int i = 0; i < newPhotoLabels.size(); i++) {
                        photoList.append((String) newPhotoLabels.elementAt(i), null);
                    }
                    photoList.setSelectCommand(cmdOpen);
                    photoList.addCommand(cmdBack);
                    photoList.setCommandListener(NokiaWABTMidlet.this);

                    chatCanvas.removeCommand(cmdViewPhoto);
                    if (photoIds.size() > 0) {
                        chatCanvas.addCommand(cmdViewPhoto);
                    }
                    chatCanvas.setMessages(msgs);
                    chatCanvas.setStatus("online");
                } catch (Exception e) {
                    if (chatCanvas != null) {
                        chatCanvas.setStatus("offline");
                    }
                    showAlert("Error Pesan", e.toString(), AlertType.ERROR, chatCanvas);
                }
            }
        }).start();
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
                    String cmd = new StringBuffer("IMG|").append(pin).append("|").append(mediaId).toString();
                    byte[] imgBytes = btRequestBytes(cmd);
                    if (imgBytes.length == 0) {
                        showAlert("Foto", "Foto tidak ditemukan di server.", AlertType.WARNING, chatCanvas);
                        chatCanvas.setStatus("online");
                        return;
                    }
                    Image img = Image.createImage(imgBytes, 0, imgBytes.length);
                    photoForm = new Form(cat("Foto ", label));
                    photoForm.append(new ImageItem("", img, ImageItem.LAYOUT_CENTER, "Foto"));
                    photoForm.addCommand(cmdBack);
                    photoForm.setCommandListener(NokiaWABTMidlet.this);
                    chatCanvas.setStatus("online");
                    display.setCurrent(photoForm);
                } catch (Exception e) {
                    if (chatCanvas != null) chatCanvas.setStatus("online");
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
        final String text = replyBox.getString().replace('\n', ' ').replace('\r', ' ').trim();
        if (text.length() == 0) {
            showAlert("Peringatan", "Pesan kosong", AlertType.WARNING, replyBox);
            return;
        }
        display.setCurrent(chatCanvas);
        if (chatCanvas != null) {
            chatCanvas.setStatus("mengirim...");
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    String cmd = new StringBuffer("SEND|").append(pin).append("|")
                        .append(currentJid).append("|").append(text).toString();
                    Vector lines = btRequest(cmd);
                    String res = lines.size() > 0 ? (String) lines.elementAt(0) : "ERR|Kosong";
                    if (res.startsWith("OK|")) {
                        fetchMessages();
                    } else {
                        showAlert("Gagal Kirim", res, AlertType.ERROR, chatCanvas);
                    }
                } catch (Exception e) {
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
                    Vector lines = btRequest(cat("CONTACTS|", pin));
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
                    contactList.setCommandListener(NokiaWABTMidlet.this);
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
        } else if (c == cmdScan) {
            startBluetoothScan();
        } else if (c == cmdConnect) {
            doConnect();
        } else if (c == cmdSettings) {
            showSettingsScreen();
        } else if (c == cmdPickDev || (c == List.SELECT_COMMAND && d == btDeviceList)) {
            int idx = btDeviceList.getSelectedIndex();
            if (idx >= 0 && idx < btDevices.size()) {
                final RemoteDevice rd = (RemoteDevice) btDevices.elementAt(idx);
                btAddr = rd.getBluetoothAddress();
                showSettingsScreen();
                tfAddr.setString(btAddr);
                stInfo.setText("Mencari layanan Bluetooth (SPP)...");
                new Thread(new Runnable() {
                    public void run() {
                        btServiceUrl = findSdpUrl(rd);
                        doConnect();
                    }
                }).start();
            }
        } else if (c == cmdRefresh) {
            if (d == chatListCanvas) fetchChats();
            else if (d == chatCanvas) fetchMessages();
        } else if (c == cmdOpen && d == chatListCanvas) {
            ChatItem sel = chatListCanvas.getSelected();
            if (sel != null) {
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
                if ("__MANUAL__".equals(jid)) {
                    showNewChatForm();
                } else {
                    openChatRoom(jid, name);
                }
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
            if (d == btDeviceList) showSettingsScreen();
            else if (d == chatCanvas || d == newChatForm || d == contactList) display.setCurrent(chatListCanvas);
            else if (d == replyBox || d == photoForm || d == photoList) display.setCurrent(chatCanvas);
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
        for (int i = 0; i < v.size(); i++) {
            arr[i] = (String) v.elementAt(i);
        }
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
    }

    private class ChatListCanvas extends Canvas {
        private Vector items = new Vector();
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

        void setItems(Vector newItems) {
            this.items = newItems;
            this.loading = false;
            if (selected >= items.size()) selected = 0;
            if (topIndex > selected) topIndex = selected;
            repaint();
        }

        ChatItem getSelected() {
            if (selected >= 0 && selected < items.size()) {
                return (ChatItem) items.elementAt(selected);
            }
            return null;
        }

        protected void keyPressed(int keyCode) {
            handleKey(keyCode);
        }

        protected void keyRepeated(int keyCode) {
            handleKey(keyCode);
        }

        private void handleKey(int keyCode) {
            int action = getGameAction(keyCode);
            int headerH = 30;
            int rowH = 42;
            int visibleRows = (getHeight() - headerH) / rowH;
            if (visibleRows < 1) visibleRows = 1;

            if (action == UP || keyCode == KEY_NUM2) {
                if (selected > 0) {
                    selected--;
                    if (selected < topIndex) topIndex = selected;
                    repaint();
                }
            } else if (action == DOWN || keyCode == KEY_NUM8) {
                if (selected < items.size() - 1) {
                    selected++;
                    if (selected >= topIndex + visibleRows) {
                        topIndex = selected - visibleRows + 1;
                    }
                    repaint();
                }
            } else if (action == FIRE || keyCode == KEY_NUM5) {
                ChatItem sel = getSelected();
                if (sel != null) {
                    openChatRoom(sel.jid, sel.name);
                }
            }
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int headerH = 30;
            int rowH = 42;

            // Background putih bersih khas WhatsApp
            g.setColor(0xFFFFFF);
            g.fillRect(0, headerH, w, h - headerH);

            // Header hijau WhatsApp
            g.setColor(0x075E54);
            g.fillRect(0, 0, w, headerH);
            g.setColor(0xFFFFFF);
            g.setFont(fHeader);
            g.drawString("WhatsApp", 8, 5, Graphics.TOP | Graphics.LEFT);
            g.setColor(0xA5D6A7);
            g.setFont(fSub);
            String rightLabel = loading ? "memuat..." : cat(String.valueOf(items.size()), " chat");
            g.drawString(rightLabel, w - 8, 8, Graphics.TOP | Graphics.RIGHT);

            if (items.size() == 0) {
                g.setColor(0x667781);
                g.setFont(fSub);
                g.drawString(loading ? "Mengambil daftar chat..." : "Belum ada chat.", w / 2, headerH + 30, Graphics.TOP | Graphics.HCENTER);
                return;
            }

            int y = headerH;
            for (int i = topIndex; i < items.size() && y < h; i++) {
                ChatItem ci = (ChatItem) items.elementAt(i);
                if (i == selected) {
                    g.setColor(0xE7F8EE);
                    g.fillRect(0, y, w, rowH);
                }

                // Avatar bulat inisial
                int avSize = 28;
                int avX = 6;
                int avY = y + (rowH - avSize) / 2;
                g.setColor((i % 2 == 0) ? 0x25D366 : 0x128C7E);
                g.fillArc(avX, avY, avSize, avSize, 0, 360);
                g.setColor(0xFFFFFF);
                g.setFont(fName);
                String initial = ci.name.length() > 0 ? ci.name.substring(0, 1).toUpperCase() : "?";
                g.drawString(initial, avX + avSize / 2, avY + 6, Graphics.TOP | Graphics.HCENTER);

                int textX = avX + avSize + 8;
                int timeW = fSub.stringWidth(ci.time) + 10;
                int nameMaxW = w - textX - timeW;

                g.setColor(0x111B21);
                g.setFont(fName);
                g.drawString(fitText(ci.name, fName, nameMaxW), textX, y + 5, Graphics.TOP | Graphics.LEFT);

                g.setColor(0x667781);
                g.setFont(fSub);
                g.drawString(ci.time, w - 6, y + 5, Graphics.TOP | Graphics.RIGHT);

                g.setColor(0x667781);
                g.setFont(fSub);
                g.drawString(fitText(ci.preview, fSub, w - textX - 8), textX, y + 22, Graphics.TOP | Graphics.LEFT);

                g.setColor(0xEEEEEE);
                g.drawLine(textX, y + rowH - 1, w, y + rowH - 1);

                y += rowH;
            }
        }
    }

    private class ChatCanvas extends Canvas {
        private String title;
        private String status = "online";
        private Vector bubbles = new Vector();
        private int scrollY = 0;
        private int totalHeight = 0;

        private final Font fBold = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);
        private final Font fText = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        private final Font fTime = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        ChatCanvas(String title) {
            this.title = title;
        }

        void setStatus(String s) {
            this.status = s;
            repaint();
        }

        void setMessages(Vector msgs) {
            int w = getWidth();
            if (w <= 0) w = 240;
            int h = getHeight();
            if (h <= 0) h = 320;
            int maxW = (w * 76) / 100;

            Vector built = new Vector();
            int y = 6;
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
                if (!fromMe && sender.length() > 0) {
                    bh += fBold.getHeight();
                }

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
            this.scrollY = totalHeight > viewH ? totalHeight - viewH : 0;
            repaint();
        }

        protected void keyPressed(int keyCode) {
            handleKey(keyCode);
        }

        protected void keyRepeated(int keyCode) {
            handleKey(keyCode);
        }

        private void handleKey(int keyCode) {
            int action = getGameAction(keyCode);
            int step = 24;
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

                for (int i = 0; i < bubbles.size(); i++) {
                    Bubble b = (Bubble) bubbles.elementAt(i);
                    boolean fromMe = b.fromMe;
                    String sender = b.sender;
                    String time = b.time;
                    Vector lines = b.lines;
                    int contentW = b.contentW;
                    int bh = b.bh;

                    if (y + bh >= headerH && y <= h) {
                        int bx = fromMe ? (w - contentW - 6) : 6;
                        g.setColor(fromMe ? 0xDCF8C6 : 0xFFFFFF);
                        g.fillRect(bx, y, contentW, bh);
                        g.setColor(0xCCCCCC);
                        g.drawRect(bx, y, contentW, bh);

                        int ty = y + 4;
                        if (!fromMe && sender.length() > 0) {
                            g.setColor(0x075E54);
                            g.setFont(fBold);
                            g.drawString(sender, bx + 6, ty, Graphics.TOP | Graphics.LEFT);
                            ty += fBold.getHeight();
                        }

                        g.setColor(0x111B21);
                        g.setFont(fText);
                        for (int j = 0; j < lines.size(); j++) {
                            g.drawString((String) lines.elementAt(j), bx + 6, ty, Graphics.TOP | Graphics.LEFT);
                            ty += fText.getHeight();
                        }

                        g.setColor(0x667781);
                        g.setFont(fTime);
                        g.drawString(time, bx + contentW - 5, ty, Graphics.TOP | Graphics.RIGHT);
                    }
                    y += bh + 6;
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
                    char ch = text.charAt(end);
                    if (ch == ' ') lastSpace = end;
                    if (f.stringWidth(text.substring(start, end + 1)) > maxW) {
                        break;
                    }
                    end++;
                }
                if (end == start) {
                    end = start + 1;
                } else if (end < len && lastSpace > start) {
                    end = lastSpace;
                }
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

    private class SplashCanvas extends Canvas {
        private String status = "Menghubungkan...";
        private final Font fLogo = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_LARGE);
        private final Font fSub = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);

        void setStatus(String s) {
            this.status = s;
            repaint();
        }

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            int cy = h / 2 - 16;

            g.setColor(0xFFFFFF);
            g.fillRect(0, 0, w, h);

            // Ikon lingkaran hijau WhatsApp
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
