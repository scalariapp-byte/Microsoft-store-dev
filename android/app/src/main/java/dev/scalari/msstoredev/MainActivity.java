package dev.scalari.msstoredev;

import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.webkit.WebResourceResponse;
import android.webkit.ConsoleMessage;
import android.app.AlertDialog;
import android.widget.ScrollView;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

/**
 * Tableau de bord développeur Microsoft Store (Partner Center) dans une WebView.
 * Les cookies sont gardés par le CookieManager de la WebView (stockage de l'app)
 * et écrits sur disque à chaque mise en pause : le compte Microsoft reste connecté.
 */
public class MainActivity extends Activity {

    private static final String HOME_URL = "https://partner.microsoft.com/dashboard/home";
    private static final int FILE_CHOOSER_REQUEST = 1;

    private static final String[] INTERNAL_HOSTS = {
            "microsoft.com", "microsoftonline.com", "live.com", "msauth.net", "msftauth.net",
            "msauthimages.net", "office.com", "azure.com", "windows.net", "aka.ms",
    };

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/%s Safari/537.36";

    private WebView webView;
    private ProgressBar progress;
    private TextView addressView;
    private SharedPreferences prefs;
    private final ArrayDeque<String> journal = new ArrayDeque<>();

    private void log(String line) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
        if (journal.size() >= 300) journal.removeFirst();
        journal.addLast(t + " " + line);
    }

    private void showJournal() {
        StringBuilder sb = new StringBuilder();
        for (String l : journal) sb.append(l).append('\n');
        String text = sb.length() == 0 ? "(vide)" : sb.toString();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Journal")
                .setView(sv)
                .setPositiveButton("Copier", (d, w) -> {
                    ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newPlainText("Journal", text));
                    Toast.makeText(this, "Journal copié", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Fermer", null)
                .show();
    }

    /** Ouvre Partner Center dans un onglet personnalisé du navigateur (cookies du navigateur). */
    private void openInBrowserTab() {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(HOME_URL));
        Bundle extras = new Bundle();
        extras.putBinder("android.support.customtabs.extra.SESSION", null);
        i.putExtras(extras);
        i.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", Color.parseColor("#F3F3F3"));
        i.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Aucun navigateur installé", Toast.LENGTH_LONG).show();
        }
    }

    private boolean browserMode() {
        return prefs.getBoolean("browserTab", false);
    }

    private View buildBrowserModeScreen() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));
        box.setBackgroundColor(Color.WHITE);
        TextView t = new TextView(this);
        t.setText("Mode Chrome : Partner Center s'ouvre dans un onglet du navigateur, "
                + "avec la connexion Microsoft enregistrée par le navigateur.");
        t.setTextSize(15);
        t.setTextColor(Color.DKGRAY);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        Button open = new Button(this);
        open.setText("Ouvrir Partner Center");
        open.setOnClickListener(v -> openInBrowserTab());
        box.addView(open);
        Button back = new Button(this, null, android.R.attr.borderlessButtonStyle);
        back.setText("Revenir au mode intégré");
        back.setOnClickListener(v -> {
            prefs.edit().putBoolean("browserTab", false).apply();
            recreate();
        });
        box.addView(back);
        return box;
    }
    private ValueCallback<Uri[]> fileCallback;

    static boolean isInternal(Uri uri) {
        if (uri == null || !"https".equals(uri.getScheme()) || uri.getHost() == null) return false;
        String host = uri.getHost().toLowerCase();
        for (String d : INTERNAL_HOSTS) {
            if (host.equals(d) || host.endsWith("." + d)) return true;
        }
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        WebView.setWebContentsDebuggingEnabled(true);

        if (browserMode()) {
            View screen = buildBrowserModeScreen();
            applySystemBarInsets(screen);
            setContentView(screen);
            if (savedInstanceState == null) openInBrowserTab();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.addView(buildToolbar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        FrameLayout content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        webView = new WebView(this);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        content.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        content.addView(progress, pl);
        applySystemBarInsets(root);
        setContentView(root);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        configure(webView);
        webView.setWebViewClient(new Client());
        webView.setWebChromeClient(new Chrome());
        webView.setDownloadListener((url, ua, contentDisposition, mime, length) ->
                download(url, ua, contentDisposition, mime));

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(HOME_URL);
        }
    }

    private void configure(WebView wv) {
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        // Retire les marqueurs WebView ("; wv", "Version/4.0") : certains services
        // Microsoft refusent sinon le navigateur comme "non pris en charge".
        s.setUserAgentString(null); // repart de l'UA par défaut
        String ua = s.getUserAgentString();
        if (prefs.getBoolean("desktop", false)) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/([\\d.]+)").matcher(ua);
            s.setUserAgentString(String.format(DESKTOP_UA, m.find() ? m.group(1) : "130.0.0.0"));
        } else {
            s.setUserAgentString(ua.replace("; wv)", ")").replaceAll("Version/\\d+(\\.\\d+)* ", ""));
        }
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#F3F3F3"));
        bar.setPadding(dp(12), 0, 0, 0);

        addressView = new TextView(this);
        addressView.setSingleLine(true);
        addressView.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        addressView.setTextSize(13);
        addressView.setTextColor(Color.DKGRAY);
        addressView.setText("Chargement…");
        bar.addView(addressView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button reload = flatButton("\u27F3");
        reload.setOnClickListener(v -> webView.reload());
        bar.addView(reload, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT));

        Button more = flatButton("\u22EE");
        more.setOnClickListener(this::showMenu);
        bar.addView(more, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT));
        return bar;
    }

    private Button flatButton(String label) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setTextSize(20);
        b.setTextColor(Color.DKGRAY);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "Accueil Partner Center");
        menu.getMenu().add(0, 2, 1, "Ouvrir dans le navigateur");
        menu.getMenu().add(0, 3, 2, "Copier l'adresse");
        menu.getMenu().add(0, 4, 3, "Mode bureau").setCheckable(true)
                .setChecked(prefs.getBoolean("desktop", false));
        menu.getMenu().add(0, 5, 4, "Se déconnecter (effacer le compte)");
        menu.getMenu().add(0, 6, 5, "Journal (diagnostic)");
        menu.getMenu().add(0, 7, 6, "Passer en mode Chrome");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: webView.loadUrl(HOME_URL); return true;
                case 2: openExternal(Uri.parse(currentUrl())); return true;
                case 3:
                    ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newPlainText("URL", currentUrl()));
                    Toast.makeText(this, "Adresse copiée", Toast.LENGTH_SHORT).show();
                    return true;
                case 4:
                    prefs.edit().putBoolean("desktop", !prefs.getBoolean("desktop", false)).apply();
                    configure(webView);
                    webView.reload();
                    return true;
                case 5:
                    CookieManager.getInstance().removeAllCookies(ok -> {
                        CookieManager.getInstance().flush();
                        android.webkit.WebStorage.getInstance().deleteAllData();
                        webView.clearCache(true);
                        webView.loadUrl(HOME_URL);
                    });
                    return true;
                case 6: showJournal(); return true;
                case 7:
                    prefs.edit().putBoolean("browserTab", true).apply();
                    recreate();
                    return true;
            }
            return false;
        });
        menu.show();
    }

    private String currentUrl() {
        String u = webView.getUrl();
        return (u == null || u.startsWith("data:")) ? HOME_URL : u;
    }

    private void applySystemBarInsets(View root) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets b = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            root.setFitsSystemWindows(true);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void openExternal(Uri uri) {
        Toast.makeText(this, "Ouvert hors de l'app : " + uri.getHost(), Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Aucune application pour ouvrir ce lien", Toast.LENGTH_SHORT).show();
        }
    }

    private void download(String url, String ua, String contentDisposition, String mime) {
        try {
            String name = URLUtil.guessFileName(url, contentDisposition, mime);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setMimeType(mime);
            req.addRequestHeader("User-Agent", ua);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(req);
            Toast.makeText(this, "Téléchargement : " + name, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            openExternal(Uri.parse(url));
        }
    }

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            log((request.isRedirect() ? "REDIRECT " : "NAV ") + uri);
            if (isInternal(uri)) return false;
            log("-> externe");
            openExternal(uri);
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            progress.setVisibility(View.VISIBLE);
            log("START " + url);
            if (url != null && !url.startsWith("data:")) addressView.setText(url.replaceFirst("^https://", ""));
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            progress.setVisibility(View.GONE);
            log("FIN " + url + " | cookies: " + (CookieManager.getInstance().getCookie(url) == null ? "aucun" : "oui"));
            if (url != null && !url.startsWith("data:")) addressView.setText(url.replaceFirst("^https://", ""));
            CookieManager.getInstance().flush();
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
            log("HTTP " + response.getStatusCode() + (request.isForMainFrame() ? " [page] " : " ") + request.getUrl());
            if (!request.isForMainFrame()) return;
            Toast.makeText(MainActivity.this, "Erreur HTTP " + response.getStatusCode() + " : "
                    + request.getUrl().getHost(), Toast.LENGTH_LONG).show();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            log("ERREUR " + error.getErrorCode() + " " + error.getDescription() + " " + request.getUrl());
            if (!request.isForMainFrame()) return;
            String html = "<body style='font-family:sans-serif;padding:24px'>"
                    + "<h2>Impossible de charger la page</h2><p>" + error.getDescription()
                    + "</p><p><a href='" + HOME_URL + "'>Réessayer</a></p></body>";
            view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onConsoleMessage(ConsoleMessage m) {
            if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                    || m.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                log("JS " + m.messageLevel() + " " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
            }
            return true;
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            progress.setProgress(newProgress);
        }

        // Fenêtres pop-up (ex. connexion Microsoft) : WebView enfant plein écran,
        // même stockage de cookies que la fenêtre principale.
        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean userGesture, Message resultMsg) {
            log("POPUP demandé");
            WebView child = new WebView(MainActivity.this);
            configure(child);
            CookieManager.getInstance().setAcceptThirdPartyCookies(child, true);
            Dialog dialog = new Dialog(MainActivity.this, android.R.style.Theme_Material_Light_NoActionBar);
            dialog.setContentView(child);
            child.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    if (isInternal(r.getUrl())) return false;
                    openExternal(r.getUrl());
                    return true;
                }
            });
            child.setWebChromeClient(new WebChromeClient() {
                @Override
                public void onCloseWindow(WebView w) {
                    dialog.dismiss();
                }
            });
            dialog.setOnDismissListener(d -> child.destroy());
            dialog.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction() == android.view.KeyEvent.ACTION_UP && child.canGoBack()) {
                    child.goBack();
                    return true;
                }
                return false;
            });
            dialog.show();
            ((WebView.WebViewTransport) resultMsg.obj).setWebView(child);
            resultMsg.sendToTarget();
            return true;
        }

        // Envoi de fichiers (paquets d'app, captures d'écran pour la fiche Store).
        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                         FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            fileCallback = callback;
            try {
                startActivityForResult(params.createIntent(), FILE_CHOOSER_REQUEST);
            } catch (ActivityNotFoundException e) {
                fileCallback = null;
                return false;
            }
            return true;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_CHOOSER_REQUEST && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
