import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Vector;
import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
import javax.microedition.io.SocketConnection;
import javax.microedition.lcdui.Choice;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Form;
import javax.microedition.lcdui.List;
import javax.microedition.lcdui.StringItem;
import javax.microedition.lcdui.TextField;
import javax.microedition.midlet.MIDlet;

public class MiniBrowserMidlet extends MIDlet implements CommandListener {
    private static final int MAX_BYTES = 32768;

    private Display display;
    private Form urlForm;
    private TextField tfUrl;
    private StringItem stStatus;

    private Form pageForm;
    private List linkList;
    private List bookmarkList;

    private String currentUrl = "http://example.com";
    private Vector linkUrls = new Vector();
    private Vector linkLabels = new Vector();

    private Command cmdGo = new Command("Buka", Command.OK, 1);
    private Command cmdBookmarks = new Command("Bookmark", Command.SCREEN, 2);
    private Command cmdExit = new Command("Keluar", Command.EXIT, 3);

    private Command cmdEditUrl = new Command("Ketik URL", Command.SCREEN, 1);
    private Command cmdLinks = new Command("Link", Command.SCREEN, 2);
    private Command cmdRefresh = new Command("Refresh", Command.SCREEN, 3);
    private Command cmdBack = new Command("Kembali", Command.BACK, 4);
    private Command cmdOpenLink = new Command("Buka", Command.OK, 1);

    private boolean started = false;

    protected void startApp() {
        if (!started) {
            started = true;
            display = Display.getDisplay(this);
            showUrlScreen();
        }
    }

    protected void pauseApp() {
    }

    protected void destroyApp(boolean unconditional) {
    }

    private void showUrlScreen() {
        urlForm = new Form("MiniBrowser");
        tfUrl = new TextField("Alamat URL:", currentUrl, 256, TextField.URL);
        stStatus = new StringItem("Status:", "Ketik URL http:// lalu tekan Buka.");
        urlForm.append(tfUrl);
        urlForm.append(stStatus);
        urlForm.addCommand(cmdGo);
        urlForm.addCommand(cmdBookmarks);
        urlForm.addCommand(cmdExit);
        urlForm.setCommandListener(this);
        display.setCurrent(urlForm);
    }

    private void showBookmarks() {
        bookmarkList = new List("Bookmark Cepat", Choice.IMPLICIT);
        bookmarkList.append("http://example.com", null);
        bookmarkList.append("http://neverssl.com", null);
        bookmarkList.append("http://info.cern.ch", null);
        bookmarkList.setSelectCommand(cmdOpenLink);
        bookmarkList.addCommand(cmdBack);
        bookmarkList.setCommandListener(this);
        display.setCurrent(bookmarkList);
    }

    private void loadPage(final String rawUrl) {
        String u = rawUrl.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = cat("http://", u);
        }
        currentUrl = u;
        stStatus.setText(cat("Memuat ", u, "..."));

        new Thread(new Runnable() {
            public void run() {
                String step = "init";
                try {
                    String target = currentUrl;
                    int code = 0;
                    String body = "";
                    int redirects = 0;

                    while (redirects < 5) {
                        HttpConnection conn = null;
                        InputStream is = null;
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        try {
                            step = "open";
                            conn = (HttpConnection) Connector.open(target);
                            step = "method";
                            conn.setRequestMethod(HttpConnection.GET);
                            conn.setRequestProperty("User-Agent", "NokiaX2-02/MiniBrowser MIDP-2.0");
                            step = "respCode";
                            code = conn.getResponseCode();

                            if (code == 301 || code == 302 || code == 303 || code == 307) {
                                String loc = conn.getHeaderField("Location");
                                if (loc != null && loc.length() > 0) {
                                    target = resolveUrl(target, loc);
                                    redirects++;
                                    continue;
                                }
                            }

                            step = "read";
                            is = conn.openInputStream();
                            byte[] buf = new byte[512];
                            int len;
                            int total = 0;
                            while ((len = is.read(buf)) != -1) {
                                if (total + len > MAX_BYTES) {
                                    baos.write(buf, 0, MAX_BYTES - total);
                                    break;
                                }
                                baos.write(buf, 0, len);
                                total += len;
                            }
                            body = new String(baos.toByteArray(), "UTF-8");
                            break;
                        } finally {
                            if (is != null) try { is.close(); } catch (Exception e) {}
                            if (conn != null) try { conn.close(); } catch (Exception e) {}
                        }
                    }

                    currentUrl = target;
                    renderPage(code, body);
                } catch (Exception e) {
                    String sockRes = testRawSocket(currentUrl);
                    stStatus.setText(new StringBuffer("Gagal di [").append(step).append("]: ")
                        .append(e.toString()).append("\nSocket test: ").append(sockRes).toString());
                    display.setCurrent(urlForm);
                }
            }
        }).start();
    }

    private void renderPage(int code, String html) {
        linkUrls.removeAllElements();
        linkLabels.removeAllElements();

        String title = extractTag(html, "title");
        if (title.length() == 0) {
            title = currentUrl;
        }
        if (title.length() > 28) {
            title = title.substring(0, 28);
        }

        extractLinks(html, currentUrl);
        String text = htmlToText(html);
        if (text.length() > 4000) {
            text = cat(text.substring(0, 4000), "\n...(dipotong)");
        }

        pageForm = new Form(title);
        String meta = new StringBuffer("HTTP ").append(code)
            .append(" | Link: ").append(linkUrls.size()).toString();
        pageForm.append(new StringItem(meta, cat("\n", text)));
        pageForm.addCommand(cmdEditUrl);
        pageForm.addCommand(cmdLinks);
        pageForm.addCommand(cmdRefresh);
        pageForm.addCommand(cmdBack);
        pageForm.setCommandListener(this);
        display.setCurrent(pageForm);
    }

    private void showLinksScreen() {
        linkList = new List("Link di Halaman", Choice.IMPLICIT);
        if (linkUrls.size() == 0) {
            linkList.append("(Tidak ada link)", null);
        } else {
            for (int i = 0; i < linkUrls.size(); i++) {
                String lbl = (String) linkLabels.elementAt(i);
                String u = (String) linkUrls.elementAt(i);
                if (lbl.length() == 0) lbl = u;
                linkList.append(lbl, null);
            }
        }
        linkList.setSelectCommand(cmdOpenLink);
        linkList.addCommand(cmdBack);
        linkList.setCommandListener(this);
        display.setCurrent(linkList);
    }

    public void commandAction(Command c, Displayable d) {
        if (c == cmdExit) {
            destroyApp(true);
            notifyDestroyed();
        } else if (c == cmdGo) {
            loadPage(tfUrl.getString());
        } else if (c == cmdBookmarks) {
            showBookmarks();
        } else if (c == cmdEditUrl) {
            showUrlScreen();
        } else if (c == cmdRefresh) {
            loadPage(currentUrl);
        } else if (c == cmdLinks) {
            showLinksScreen();
        } else if (c == cmdBack) {
            if (d == pageForm || d == bookmarkList) {
                showUrlScreen();
            } else if (d == linkList) {
                display.setCurrent(pageForm);
            }
        } else if (c == cmdOpenLink || c == List.SELECT_COMMAND) {
            if (d == bookmarkList) {
                int idx = bookmarkList.getSelectedIndex();
                if (idx >= 0) {
                    currentUrl = bookmarkList.getString(idx);
                    showUrlScreen();
                    loadPage(currentUrl);
                }
            } else if (d == linkList) {
                int idx = linkList.getSelectedIndex();
                if (idx >= 0 && idx < linkUrls.size()) {
                    String nextUrl = (String) linkUrls.elementAt(idx);
                    showUrlScreen();
                    tfUrl.setString(nextUrl);
                    loadPage(nextUrl);
                }
            }
        }
    }

    private static String extractTag(String html, String tag) {
        String lower = html.toLowerCase();
        String open = cat("<", tag, ">");
        String close = cat("</", tag, ">");
        int s = lower.indexOf(open);
        if (s == -1) return "";
        s += open.length();
        int e = lower.indexOf(close, s);
        if (e == -1) return "";
        return html.substring(s, e).trim();
    }

    private void extractLinks(String html, String baseUrl) {
        String lower = html.toLowerCase();
        int pos = 0;
        while (linkUrls.size() < 40) {
            int aStart = lower.indexOf("<a ", pos);
            if (aStart == -1) break;
            int tagEnd = lower.indexOf('>', aStart);
            if (tagEnd == -1) break;
            int hrefIdx = lower.indexOf("href=", aStart);
            if (hrefIdx != -1 && hrefIdx < tagEnd) {
                int qStart = hrefIdx + 5;
                char quote = html.charAt(qStart);
                String href = "";
                if (quote == '"' || quote == '\'') {
                    int qEnd = html.indexOf(quote, qStart + 1);
                    if (qEnd != -1 && qEnd <= tagEnd) {
                        href = html.substring(qStart + 1, qEnd).trim();
                    }
                } else {
                    int sp = html.indexOf(' ', qStart);
                    int end = (sp != -1 && sp < tagEnd) ? sp : tagEnd;
                    href = html.substring(qStart, end).trim();
                }
                int aClose = lower.indexOf("</a>", tagEnd);
                String label = (aClose != -1) ? htmlToText(html.substring(tagEnd + 1, aClose)).trim() : href;
                if (href.length() > 0 && !href.startsWith("#") && !href.startsWith("javascript:")) {
                    linkUrls.addElement(resolveUrl(baseUrl, href));
                    linkLabels.addElement(label);
                }
            }
            pos = tagEnd + 1;
        }
    }

    private static String resolveUrl(String base, String rel) {
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel;
        int protoEnd = base.indexOf("://");
        if (protoEnd == -1) return rel;
        int hostStart = protoEnd + 3;
        int pathStart = base.indexOf('/', hostStart);
        String origin = (pathStart == -1) ? base : base.substring(0, pathStart);
        if (rel.startsWith("/")) {
            return cat(origin, rel);
        }
        int lastSlash = base.lastIndexOf('/');
        if (lastSlash > protoEnd + 2) {
            return cat(base.substring(0, lastSlash + 1), rel);
        }
        return cat(origin, "/", rel);
    }

    private static String htmlToText(String html) {
        StringBuffer out = new StringBuffer();
        boolean inTag = false;
        boolean skipBlock = false;
        String lower = html.toLowerCase();
        int len = html.length();

        for (int i = 0; i < len; i++) {
            char c = html.charAt(i);
            if (c == '<') {
                if (lower.startsWith("<script", i) || lower.startsWith("<style", i)) {
                    skipBlock = true;
                } else if (lower.startsWith("</script", i) || lower.startsWith("</style", i)) {
                    skipBlock = false;
                } else if (lower.startsWith("<br", i) || lower.startsWith("<p", i) || lower.startsWith("<li", i) || lower.startsWith("<tr", i)) {
                    out.append('\n');
                }
                inTag = true;
            } else if (c == '>') {
                inTag = false;
            } else if (!inTag && !skipBlock) {
                if (c == '&') {
                    int semi = html.indexOf(';', i);
                    if (semi != -1 && semi - i <= 8) {
                        String ent = html.substring(i + 1, semi);
                        if ("amp".equals(ent)) out.append('&');
                        else if ("lt".equals(ent)) out.append('<');
                        else if ("gt".equals(ent)) out.append('>');
                        else if ("quot".equals(ent)) out.append('"');
                        else if ("nbsp".equals(ent)) out.append(' ');
                        else out.append(' ');
                        i = semi;
                        continue;
                    }
                }
                if (c == '\r' || c == '\n' || c == '\t') {
                    out.append(' ');
                } else {
                    out.append(c);
                }
            }
        }
        return out.toString().trim();
    }

    private static String testRawSocket(String url) {
        SocketConnection sc = null;
        try {
            String hostPort = url;
            int idx = hostPort.indexOf("://");
            if (idx != -1) hostPort = hostPort.substring(idx + 3);
            int slash = hostPort.indexOf('/');
            if (slash != -1) hostPort = hostPort.substring(0, slash);
            if (hostPort.indexOf(':') == -1) {
                hostPort = cat(hostPort, ":80");
            }
            sc = (SocketConnection) Connector.open(cat("socket://", hostPort));
            return "OK";
        } catch (Exception e) {
            return e.toString();
        } finally {
            if (sc != null) try { sc.close(); } catch (Exception e) {}
        }
    }

    private static String cat(String a, String b) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).toString();
    }

    private static String cat(String a, String b, String c) {
        return new StringBuffer(a == null ? "" : a).append(b == null ? "" : b).append(c == null ? "" : c).toString();
    }
}
