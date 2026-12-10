import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import javax.microedition.io.Connector;
import javax.microedition.io.Datagram;
import javax.microedition.io.DatagramConnection;
import javax.microedition.io.HttpConnection;
import javax.microedition.io.HttpsConnection;
import javax.microedition.io.SecureConnection;
import javax.microedition.io.SocketConnection;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Form;
import javax.microedition.lcdui.Item;
import javax.microedition.lcdui.ItemCommandListener;
import javax.microedition.lcdui.StringItem;
import javax.microedition.lcdui.TextField;
import javax.microedition.midlet.MIDlet;

public class NetLabMidlet extends MIDlet implements CommandListener, ItemCommandListener {
    private Display display;
    private Form mainForm;
    private Form resultForm;
    private TextField tfHostPort;
    private TextField tfDomain;
    private StringItem stResult;

    private StringItem[] buttons;
    private static final String[] BTN_LABELS = new String[] {
        "0. Info Sistem & Jaringan HP",
        "1. HTTP Standar (IP:Port)",
        "2. HTTP timeouts=true",
        "3. HTTP Direct openInputStream",
        "4. HTTP Connection:close + UA",
        "5. HTTP Domain (Port 80)",
        "6. HTTP ;apn=internet",
        "7. HTTP ;nokia_netid=0",
        "8. HTTP ;deviceside=true",
        "9. Socket TCP (IP:Port)",
        "10. Socket TCP timeouts=true",
        "11. HTTPS (Domain:443)",
        "12. SSL Socket (Domain:443)",
        "13. UDP Datagram (8.8.8.8:53)",
        "14. platformRequest (Browser)"
    };

    private Command cmdPress = new Command("Tes", Command.ITEM, 1);
    private Command cmdRunAll = new Command("Tes Semua", Command.SCREEN, 2);
    private Command cmdBack = new Command("Kembali", Command.BACK, 1);
    private Command cmdExit = new Command("Keluar", Command.EXIT, 3);

    private boolean started = false;

    protected void startApp() {
        if (!started) {
            started = true;
            display = Display.getDisplay(this);
            buildMainForm();
            display.setCurrent(mainForm);
        }
    }

    protected void pauseApp() {
    }

    protected void destroyApp(boolean unconditional) {
    }

    private void buildMainForm() {
        mainForm = new Form("NetLab X2-02");
        tfHostPort = new TextField("IP:Port:", "example.com:80", 80, TextField.ANY);
        tfDomain = new TextField("Domain:", "example.com", 80, TextField.ANY);
        mainForm.append(tfHostPort);
        mainForm.append(tfDomain);

        buttons = new StringItem[BTN_LABELS.length];
        for (int i = 0; i < BTN_LABELS.length; i++) {
            StringItem btn = new StringItem(null, BTN_LABELS[i], Item.BUTTON);
            btn.setLayout(Item.LAYOUT_EXPAND | Item.LAYOUT_NEWLINE_AFTER);
            btn.setDefaultCommand(cmdPress);
            btn.setItemCommandListener(this);
            buttons[i] = btn;
            mainForm.append(btn);
        }

        mainForm.addCommand(cmdRunAll);
        mainForm.addCommand(cmdExit);
        mainForm.setCommandListener(this);
    }

    private void showResultScreen(String title, String body) {
        resultForm = new Form(title);
        stResult = new StringItem("", body);
        resultForm.append(stResult);
        resultForm.addCommand(cmdBack);
        resultForm.setCommandListener(this);
        display.setCurrent(resultForm);
    }

    private void runSingleTest(final int idx) {
        final String hp = tfHostPort.getString().trim();
        final String dom = tfDomain.getString().trim();
        showResultScreen(BTN_LABELS[idx], "Sedang menguji...");

        new Thread(new Runnable() {
            public void run() {
                long t0 = System.currentTimeMillis();
                String res = executeMethod(idx, hp, dom);
                long dt = System.currentTimeMillis() - t0;
                stResult.setText(new StringBuffer(res)
                    .append("\n\nWaktu: ").append(dt).append(" ms").toString());
            }
        }).start();
    }

    private void runAllTests() {
        final String hp = tfHostPort.getString().trim();
        final String dom = tfDomain.getString().trim();
        showResultScreen("Tes Semua (1-13)", "Menjalankan tes 1..13...");

        new Thread(new Runnable() {
            public void run() {
                StringBuffer sb = new StringBuffer();
                for (int i = 1; i <= 13; i++) {
                    stResult.setText(new StringBuffer(sb.toString())
                        .append("\nMenguji #").append(i).append("...").toString());
                    String r = executeMethod(i, hp, dom);
                    String shortLine = r;
                    int nl = r.indexOf('\n');
                    if (nl != -1) shortLine = r.substring(0, nl);
                    sb.append("#").append(i).append(": ").append(shortLine).append("\n");
                }
                stResult.setText(sb.toString());
            }
        }).start();
    }

    private String executeMethod(int idx, String hp, String dom) {
        if (idx == 0) return inspectSystem();
        if (idx == 1) return testHttp(cat("http://", hp, "/"), false, false, false);
        if (idx == 2) return testHttp(cat("http://", hp, "/"), true, false, false);
        if (idx == 3) return testHttp(cat("http://", hp, "/"), false, false, true);
        if (idx == 4) return testHttp(cat("http://", hp, "/"), false, true, false);
        if (idx == 5) return testHttp(cat("http://", dom, "/"), false, true, false);
        if (idx == 6) return testHttp(cat("http://", hp, "/;apn=internet"), true, true, false);
        if (idx == 7) return testHttp(cat("http://", hp, "/;nokia_netid=0"), true, true, false);
        if (idx == 8) return testHttp(cat("http://", hp, "/;deviceside=true"), true, true, false);
        if (idx == 9) return testSocket(hp, false);
        if (idx == 10) return testSocket(hp, true);
        if (idx == 11) return testHttps(cat("https://", dom, "/"));
        if (idx == 12) return testSslSocket(dom);
        if (idx == 13) return testUdp();
        return testPlatformRequest(cat("http://", hp, "/"));
    }

    private String inspectSystem() {
        String[] keys = new String[] {
            "microedition.platform",
            "microedition.profiles",
            "microedition.configuration",
            "com.nokia.mid.networkavailability",
            "com.nokia.mid.networkstatus",
            "com.nokia.mid.networkid",
            "com.nokia.mid.countrycode",
            "com.nokia.mid.mcc",
            "com.nokia.mid.mnc",
            "com.nokia.mid.cellid",
            "bluetooth.api.version",
            "microedition.commports"
        };
        StringBuffer sb = new StringBuffer();
        for (int i = 0; i < keys.length; i++) {
            String val;
            try {
                val = System.getProperty(keys[i]);
                if (val == null) val = "(null)";
            } catch (Exception e) {
                val = e.toString();
            }
            sb.append(keys[i]).append(" = ").append(val).append("\n");
        }
        return sb.toString();
    }

    private String testHttp(String url, boolean timeouts, boolean closeHdr, boolean directStream) {
        HttpConnection conn = null;
        InputStream is = null;
        String step = "open";
        try {
            if (timeouts) {
                conn = (HttpConnection) Connector.open(url, Connector.READ_WRITE, true);
            } else {
                conn = (HttpConnection) Connector.open(url);
            }
            step = "method";
            conn.setRequestMethod(HttpConnection.GET);
            if (closeHdr) {
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("User-Agent", "NokiaX2-02/2.0 Profile/MIDP-2.1 Configuration/CLDC-1.1");
                conn.setRequestProperty("Accept", "*/*");
            }
            int code = -1;
            if (!directStream) {
                step = "respCode";
                code = conn.getResponseCode();
            }
            step = "read";
            is = conn.openInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int len = is.read(buf);
            if (len > 0) baos.write(buf, 0, len);
            String preview = new String(baos.toByteArray(), "UTF-8");
            if (preview.length() > 100) preview = preview.substring(0, 100);
            return new StringBuffer("BERHASIL HTTP ").append(code)
                .append("\nURL: ").append(url)
                .append("\nBody: ").append(preview).toString();
        } catch (Exception e) {
            return new StringBuffer("GAGAL [").append(step).append("]\nURL: ")
                .append(url).append("\n").append(e.toString()).toString();
        } finally {
            if (is != null) try { is.close(); } catch (Exception e) {}
            if (conn != null) try { conn.close(); } catch (Exception e) {}
        }
    }

    private String testHttps(String url) {
        HttpsConnection conn = null;
        InputStream is = null;
        String step = "open";
        try {
            conn = (HttpsConnection) Connector.open(url, Connector.READ_WRITE, true);
            step = "method";
            conn.setRequestMethod(HttpConnection.GET);
            step = "respCode";
            int code = conn.getResponseCode();
            step = "read";
            is = conn.openInputStream();
            byte[] buf = new byte[128];
            int len = is.read(buf);
            return new StringBuffer("BERHASIL HTTPS ").append(code)
                .append(" (bytes=").append(len).append(")").toString();
        } catch (Exception e) {
            return new StringBuffer("GAGAL HTTPS [").append(step).append("]\n")
                .append(e.toString()).toString();
        } finally {
            if (is != null) try { is.close(); } catch (Exception e) {}
            if (conn != null) try { conn.close(); } catch (Exception e) {}
        }
    }

    private String testSocket(String hp, boolean timeouts) {
        SocketConnection sc = null;
        OutputStream os = null;
        InputStream is = null;
        String step = "open";
        String url = cat("socket://", hp);
        try {
            if (timeouts) {
                sc = (SocketConnection) Connector.open(url, Connector.READ_WRITE, true);
            } else {
                sc = (SocketConnection) Connector.open(url);
            }
            step = "write";
            os = sc.openOutputStream();
            String hostOnly = hp;
            int c = hp.indexOf(':');
            if (c != -1) hostOnly = hp.substring(0, c);
            String req = new StringBuffer("GET / HTTP/1.0\r\nHost: ").append(hostOnly)
                .append("\r\nConnection: close\r\n\r\n").toString();
            os.write(req.getBytes("UTF-8"));
            os.flush();
            step = "read";
            is = sc.openInputStream();
            byte[] buf = new byte[128];
            int len = is.read(buf);
            String preview = len > 0 ? new String(buf, 0, len, "UTF-8") : "(eof)";
            return new StringBuffer("BERHASIL SOCKET\n").append(preview).toString();
        } catch (Exception e) {
            return new StringBuffer("GAGAL SOCKET [").append(step).append("]\nURL: ")
                .append(url).append("\n").append(e.toString()).toString();
        } finally {
            if (os != null) try { os.close(); } catch (Exception e) {}
            if (is != null) try { is.close(); } catch (Exception e) {}
            if (sc != null) try { sc.close(); } catch (Exception e) {}
        }
    }

    private String testSslSocket(String dom) {
        SecureConnection sc = null;
        String step = "open";
        String url = cat("ssl://", dom, ":443");
        try {
            sc = (SecureConnection) Connector.open(url, Connector.READ_WRITE, true);
            step = "securityInfo";
            String proto = sc.getSecurityInfo().getProtocolName();
            String ver = sc.getSecurityInfo().getProtocolVersion();
            return new StringBuffer("BERHASIL SSL\n").append(proto).append(" ").append(ver).toString();
        } catch (Exception e) {
            return new StringBuffer("GAGAL SSL [").append(step).append("]\nURL: ")
                .append(url).append("\n").append(e.toString()).toString();
        } finally {
            if (sc != null) try { sc.close(); } catch (Exception e) {}
        }
    }

    private String testUdp() {
        DatagramConnection dc = null;
        String step = "open";
        try {
            dc = (DatagramConnection) Connector.open("datagram://8.8.8.8:53");
            step = "send";
            byte[] pkt = new byte[] {
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x07, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 0x03, 'c', 'o', 'm', 0x00,
                0x00, 0x01, 0x00, 0x01
            };
            Datagram d = dc.newDatagram(pkt, pkt.length);
            dc.send(d);
            step = "recv";
            Datagram resp = dc.newDatagram(128);
            dc.receive(resp);
            return new StringBuffer("BERHASIL UDP DNS\nDiterima: ")
                .append(resp.getLength()).append(" bytes").toString();
        } catch (Exception e) {
            return new StringBuffer("GAGAL UDP [").append(step).append("]\n")
                .append(e.toString()).toString();
        } finally {
            if (dc != null) try { dc.close(); } catch (Exception e) {}
        }
    }

    private String testPlatformRequest(String url) {
        try {
            boolean mustExit = platformRequest(url);
            return new StringBuffer("platformRequest OK\nURL: ").append(url)
                .append("\nmustExit=").append(mustExit).toString();
        } catch (Exception e) {
            return new StringBuffer("GAGAL platformRequest\n").append(e.toString()).toString();
        }
    }

    public void commandAction(Command c, Item item) {
        if (c == cmdPress) {
            for (int i = 0; i < buttons.length; i++) {
                if (buttons[i] == item) {
                    runSingleTest(i);
                    return;
                }
            }
        }
    }

    public void commandAction(Command c, Displayable d) {
        if (c == cmdExit) {
            destroyApp(true);
            notifyDestroyed();
        } else if (c == cmdBack) {
            display.setCurrent(mainForm);
        } else if (c == cmdRunAll) {
            runAllTests();
        }
    }

    private static String cat(String a, String b) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).toString();
    }

    private static String cat(String a, String b, String c) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).append(c == null ? "" : c).toString();
    }
}
