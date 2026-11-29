package com.instahq.app;

import android.os.Looper;
import android.os.Handler;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import org.json.JSONArray;
import java.util.Collections;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.ServerSocket;
import org.json.JSONObject;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Button;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.WebViewAssetLoader;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {
    private SpeechRecognizer liveCallRecognizer;
    private volatile boolean liveCallActive = false;
    private volatile boolean liveCallPausedForTts = false;
    private final Handler liveCallHandler = new Handler(Looper.getMainLooper());

    private ServerSocket academyMcpServer;
    private volatile boolean academyMcpRunning = false;
    private String academyMcpToken = "instarx-coach-2026";

    private WebView flowAutoWebView;
    private FrameLayout flowAutoContainer;
    private String pendingFlowPrompt = "";
    private boolean flowAutoRunning = false;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQ = 1001;
    private static final int PERM_REQ = 1002;
    private static final int VOICE_REQ = 1003;
    private static final String CHANNEL_ID = "instahq_exports";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startAcademyMcpServer();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        enableFullScreen();
        requestRuntimePermissions();
        createNotificationChannel();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(this));

        webView = new WebView(this);
        setContentView(webView);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        webView.addJavascriptInterface(new AppBridge(), "AndroidBridge");

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                Intent intent = params.createIntent();
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(intent, FILE_CHOOSER_REQ);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    private void enableFullScreen() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        );
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enableFullScreen();
    }

    private void requestRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), PERM_REQ);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "INSTA RX Exports", NotificationManager.IMPORTANCE_DEFAULT);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void notifyExportDone(String filename) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationCompat.Builder nb = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("INSTA RX Export Complete")
                .setContentText("Saved to Downloads/InstaRX/" + filename)
                .setAutoCancel(true);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify((int) (System.currentTimeMillis() % 10000), nb.build());
    }

    public class AppBridge {

        
        
        
        @android.webkit.JavascriptInterface
        public void startLiveCall() {
            startContinuousLiveCall();
        }

        @android.webkit.JavascriptInterface
        public void stopLiveCall() {
            stopContinuousLiveCall();
        }

        @android.webkit.JavascriptInterface
        public void setLiveCallTtsSpeaking(boolean speaking) {
            setLiveCallPausedForTts(speaking);
        }

        @android.webkit.JavascriptInterface
        public String getAcademyMcpInfo() {
            try {
                JSONObject o = new JSONObject();
                o.put("running", academyMcpRunning);
                o.put("port", 8789);
                o.put("localUrl", "http://127.0.0.1:8789/mcp");
                o.put("lanUrl", "http://" + getDeviceLanIp() + ":8789/mcp");
                o.put("token", academyMcpToken);
                return o.toString();
            } catch (Exception e) {
                return "{\"running\":false}";
            }
        }

        @android.webkit.JavascriptInterface
        public void autoCreateFlowVideo(String prompt, String ratio) {
            startAutonomousFlowVideo(prompt);
        }

        @android.webkit.JavascriptInterface
        public void showFlowLivePreview(boolean show) {
            setFlowPreviewVisible(show);
        }

        @JavascriptInterface
        public void updateProgressNotification(String title, String detail, int progress, int max, boolean done) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            NotificationCompat.Builder nb = new NotificationCompat.Builder(MainActivity.this, CHANNEL_ID)
                    .setSmallIcon(done ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_notify_sync)
                    .setContentTitle(title)
                    .setContentText(detail)
                    .setOnlyAlertOnce(!done)
                    .setOngoing(!done)
                    .setAutoCancel(done);
            if (!done) {
                nb.setProgress(max, progress, false);
            } else {
                nb.setProgress(0, 0, false);
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(7701, nb.build());
        }




        @JavascriptInterface
        public String igEngineLogin(String user, String pass, String totp) {
            try {
                return Python.getInstance().getModule("insta_engine")
                        .callAttr("login_account", user, pass, totp == null ? "" : totp).toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}";
            }
        }

        @JavascriptInterface
        public String igEngineComments(String user) {
            try {
                return Python.getInstance().getModule("insta_engine")
                        .callAttr("fetch_comments", user).toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}";
            }
        }

        @JavascriptInterface
        public String igEngineReply(String user, String mediaId, String text) {
            try {
                return Python.getInstance().getModule("insta_engine")
                        .callAttr("reply_comment", user, mediaId, text).toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}";
            }
        }

        @JavascriptInterface
        public void openGoogleFlow() {
            runOnUiThread(() -> {
                final Dialog dlg = new Dialog(MainActivity.this, android.R.style.Theme_Light_NoTitleBar_Fullscreen);
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);

                Button closeBtn = new Button(MainActivity.this);
                closeBtn.setText("Back to Insta RX");
                closeBtn.setOnClickListener(v -> dlg.dismiss());
                box.addView(closeBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                WebView fwv = new WebView(MainActivity.this);
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(fwv, true);
                WebSettings s = fwv.getSettings();
                s.setJavaScriptEnabled(true);
                s.setDomStorageEnabled(true);
                s.setMediaPlaybackRequiresUserGesture(false);
                fwv.setWebViewClient(new WebViewClient());
                fwv.loadUrl("https://flow.google.com/");

                box.addView(fwv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                dlg.setContentView(box);
                dlg.show();
            });
        }

        @JavascriptInterface
        public boolean isIgLoggedIn() {
            String cookies = CookieManager.getInstance().getCookie("https://www.instagram.com");
            return cookies != null && cookies.contains("sessionid=");
        }

        @JavascriptInterface
        public void openIgLogin(final String handle) {
            runOnUiThread(() -> {
                final Dialog dlg = new Dialog(MainActivity.this, android.R.style.Theme_Light_NoTitleBar_Fullscreen);
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);

                Button closeBtn = new Button(MainActivity.this);
                closeBtn.setText("Back to Insta RX");
                closeBtn.setOnClickListener(v -> dlg.dismiss());
                box.addView(closeBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                WebView igWv = new WebView(MainActivity.this);
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(igWv, true);
                WebSettings s = igWv.getSettings();
                s.setJavaScriptEnabled(true);
                s.setDomStorageEnabled(true);

                igWv.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView view, String url) {
                        String ck = CookieManager.getInstance().getCookie("https://www.instagram.com");
                        if (ck != null && ck.contains("sessionid=") && url != null && !url.contains("/accounts/login")) {
                            CookieManager.getInstance().flush();
                            String safeH = (handle == null ? "" : handle).replace("'", "");
                            webView.evaluateJavascript("window.onIgSessionReady && window.onIgSessionReady('" + safeH + "');", null);
                            Toast.makeText(MainActivity.this, "Instagram Logged In: " + safeH, Toast.LENGTH_SHORT).show();
                            dlg.dismiss();
                        }
                    }
                });

                igWv.loadUrl("https://www.instagram.com/accounts/login/");
                box.addView(igWv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                dlg.setContentView(box);
                dlg.show();
            });
        }

        @JavascriptInterface
        public void startVoiceInput() {
            runOnUiThread(() -> {
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN");
                intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to INSTA RX AI");
                try {
                    startActivityForResult(intent, VOICE_REQ);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Voice input unavailable", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String webSearch(String query) {
            try {
                String q = URLEncoder.encode(query, "UTF-8");
                URL url = new URL("https://lite.duckduckgo.com/lite/?q=" + q);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null && sb.length() < 35000) {
                    sb.append(line).append("\n");
                }
                br.close();
                String clean = sb.toString()
                        .replaceAll("(?s)<script.*?</script>", " ")
                        .replaceAll("(?s)<style.*?</style>", " ")
                        .replaceAll("<[^>]+>", " ")
                        .replaceAll("\\s+", " ")
                        .trim();
                return clean.length() > 2600 ? clean.substring(0, 2600) : clean;
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void saveToDownloads(String filename, String mimeType, String content) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, mimeType != null ? mimeType : "application/octet-stream");
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/InstaRX");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            if (os != null) os.write(content.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "Saved to Downloads/InstaRX/" + filename, Toast.LENGTH_SHORT).show();
                    notifyExportDone(filename);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Export error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }
    }

    @Override
    protected void onActivityResult(int reqCode, int resCode, Intent data) {
        super.onActivityResult(reqCode, resCode, data);
        if (reqCode == VOICE_REQ && resCode == Activity.RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                String spoken = matches.get(0).replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
                webView.evaluateJavascript("window.onVoiceText && window.onVoiceText('" + spoken + "');", null);
            }
            return;
        }
        if (reqCode == FILE_CHOOSER_REQ && filePathCallback != null) {
            Uri[] results = null;
            if (resCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    private void ensureFlowAutoWebView() {
        if (flowAutoWebView != null) return;
        android.view.ViewGroup root = findViewById(android.R.id.content);
        flowAutoContainer = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        );
        flowAutoContainer.setLayoutParams(lp);
        flowAutoContainer.setVisibility(View.GONE);
        flowAutoContainer.setBackgroundColor(0xFFFDF5F6);

        flowAutoWebView = new WebView(this);
        android.webkit.WebSettings ws = flowAutoWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUserAgentString("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36");
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(flowAutoWebView, true);

        flowAutoWebView.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void onEvent(final String type, final String msg, final String data) {
                runOnUiThread(() -> {
                    if ("LOGIN_REQUIRED".equals(type) || "NEED_PREVIEW".equals(type)) {
                        if (flowAutoContainer != null) flowAutoContainer.setVisibility(View.VISIBLE);
                    }
                    if ("VIDEO_READY".equals(type) || "VIDEO_URL".equals(type)) {
                        flowAutoRunning = false;
                        if (flowAutoContainer != null) flowAutoContainer.setVisibility(View.GONE);
                    }
                    if (webView != null) {
                        String jsCall = "if(window.onFlowAutoEvent){window.onFlowAutoEvent("
                            + JSONObject.quote(type) + ","
                            + JSONObject.quote(msg) + ","
                            + JSONObject.quote(data) + ");}";
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            }
        }, "FlowAutoBridge");

        flowAutoWebView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (flowAutoRunning && pendingFlowPrompt != null && !pendingFlowPrompt.isEmpty()) {
                    String driver = "\n(function(){\n  var PROMPT = __PROMPT_JSON__;\n  if (window.__INSTARX_FLOW_V6_PROMPT__ === PROMPT) return;\n  window.__INSTARX_FLOW_V6_PROMPT__ = PROMPT;\n\n  function emit(type, msg, data){\n    try { if (window.FlowAutoBridge) window.FlowAutoBridge.onEvent(type, String(msg || ''), String(data || '')); } catch(e){}\n  }\n\n  function realClick(el, customX, customY){\n    if (!el) return;\n    try {\n      var r = el.getBoundingClientRect();\n      var cx = (typeof customX === 'number') ? customX : (r.left + r.width / 2);\n      var cy = (typeof customY === 'number') ? customY : (r.top + r.height / 2);\n      var opts = {bubbles:true, cancelable:true, composed:true, view:window, clientX:cx, clientY:cy};\n      el.dispatchEvent(new PointerEvent('pointerdown', opts));\n      el.dispatchEvent(new MouseEvent('mousedown', opts));\n      el.dispatchEvent(new PointerEvent('pointerup', opts));\n      el.dispatchEvent(new MouseEvent('mouseup', opts));\n      el.dispatchEvent(new MouseEvent('click', opts));\n      if (typeof customX !== 'number') el.click();\n    } catch(e){\n      try { el.click(); } catch(e2){}\n    }\n  }\n\n  function deepQueryAll(selector, root){\n    var out = [];\n    var r = root || document;\n    try {\n      var list = r.querySelectorAll(selector);\n      for (var i=0;i<list.length;i++) out.push(list[i]);\n      var all = r.querySelectorAll('*');\n      for (var j=0;j<all.length;j++){\n        if (all[j].shadowRoot) out = out.concat(deepQueryAll(selector, all[j].shadowRoot));\n      }\n    } catch(e){}\n    return out;\n  }\n\n  function isLoginPage(){\n    return location.href.indexOf('accounts.google.com') !== -1 || !!document.querySelector('input[type=\"email\"]');\n  }\n  if (isLoginPage()){\n    emit('LOGIN_REQUIRED', 'Google Account login chahiye.', '');\n    return;\n  }\n\n  function findBottomPromptBox(){\n    var els = deepQueryAll('textarea, [contenteditable=\"true\"], [role=\"textbox\"], input[type=\"text\"]');\n    var best = null, bestY = -1;\n    for (var i=0;i<els.length;i++){\n      var el = els[i];\n      var r = el.getBoundingClientRect();\n      if (r.width < 100 || r.height < 18 || r.top < window.innerHeight * 0.45) continue;\n      var ph = ((el.getAttribute('placeholder') || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('data-placeholder') || '')).toLowerCase();\n      if (ph.indexOf('what do you want') !== -1 || ph.indexOf('create') !== -1 || ph.indexOf('prompt') !== -1) return el;\n      if (r.top > bestY){ bestY = r.top; best = el; }\n    }\n    return best;\n  }\n\n  function findModelPillButton(){\n    var btns = deepQueryAll('button, [role=\"button\"]');\n    for (var i=0;i<btns.length;i++){\n      var b = btns[i];\n      var r = b.getBoundingClientRect();\n      if (r.top < window.innerHeight * 0.55 || r.width < 45) continue;\n      var t = (b.innerText || b.getAttribute('aria-label') || '').toLowerCase();\n      if (t.indexOf('nano banana') !== -1 || t.indexOf('video') !== -1 || t.indexOf('omni') !== -1 || t.indexOf('veo') !== -1 || /x[1234]/.test(t)){\n        return b;\n      }\n    }\n    return null;\n  }\n\n  function clickMenuOption(matchFn){\n    var nodes = deepQueryAll('button, [role=\"tab\"], [role=\"radio\"], [role=\"menuitem\"], [role=\"option\"], div[tabindex], span');\n    for (var i=0;i<nodes.length;i++){\n      var el = nodes[i];\n      var r = el.getBoundingClientRect();\n      if (r.width < 20 || r.height < 16 || r.top > window.innerHeight * 0.80) continue;\n      var t = ((el.innerText || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase().replace(/\\s+/g, ' ').trim();\n      if (matchFn(t, el, r)){\n        var target = el.closest ? (el.closest('button, [role=\"tab\"], [role=\"radio\"], [role=\"menuitem\"], [role=\"option\"]') || el) : el;\n        realClick(target);\n        return true;\n      }\n    }\n    return false;\n  }\n\n  function setLengthSliderToMax15s(){\n    // 1) Native range input\n    var ranges = deepQueryAll('input[type=\"range\"]');\n    for (var i=0;i<ranges.length;i++){\n      var rg = ranges[i];\n      var maxVal = rg.max || '15';\n      var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');\n      if (desc && desc.set) desc.set.call(rg, maxVal); else rg.value = maxVal;\n      rg.dispatchEvent(new Event('input', {bubbles:true, composed:true}));\n      rg.dispatchEvent(new Event('change', {bubbles:true, composed:true}));\n    }\n    // 2) Radix / ARIA custom slider ([role=\"slider\"])\n    var sliders = deepQueryAll('[role=\"slider\"]');\n    for (var j=0;j<sliders.length;j++){\n      var sl = sliders[j];\n      var track = sl.parentElement && sl.parentElement.parentElement ? sl.parentElement.parentElement : sl.parentElement;\n      if (track){\n        var tr = track.getBoundingClientRect();\n        if (tr.width > 60) {\n          realClick(track, tr.right - 3, tr.top + tr.height / 2);\n        }\n      }\n      sl.focus();\n      sl.dispatchEvent(new KeyboardEvent('keydown', {key:'End', code:'End', keyCode:35, which:35, bubbles:true, composed:true}));\n      for (var k=0;k<12;k++){\n        sl.dispatchEvent(new KeyboardEvent('keydown', {key:'ArrowRight', code:'ArrowRight', keyCode:39, which:39, bubbles:true, composed:true}));\n      }\n    }\n  }\n\n  function closePopover(){\n    try {\n      document.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', code:'Escape', keyCode:27, which:27, bubbles:true, composed:true}));\n      if (document.activeElement) {\n        document.activeElement.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', code:'Escape', keyCode:27, which:27, bubbles:true, composed:true}));\n      }\n    } catch(e){}\n  }\n\n  function typePromptReliably(el, val){\n    realClick(el);\n    el.focus();\n    if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {\n      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;\n      var desc = Object.getOwnPropertyDescriptor(proto, 'value');\n      if (desc && desc.set) desc.set.call(el, val); else el.value = val;\n      el.dispatchEvent(new InputEvent('input', {bubbles:true, composed:true, data:val, inputType:'insertText'}));\n      el.dispatchEvent(new Event('change', {bubbles:true, composed:true}));\n    } else {\n      try {\n        document.execCommand('selectAll', false, null);\n        document.execCommand('delete', false, null);\n        document.execCommand('insertText', false, val);\n      } catch(e){}\n      if ((el.innerText || '').trim().length < 5){\n        el.textContent = val;\n        el.dispatchEvent(new InputEvent('beforeinput', {bubbles:true, composed:true, data:val, inputType:'insertText'}));\n        el.dispatchEvent(new InputEvent('input', {bubbles:true, composed:true, data:val, inputType:'insertText'}));\n      }\n    }\n  }\n\n  function clickRightmostArrowSubmit(promptBox){\n    var pr = promptBox.getBoundingClientRect();\n    var btns = deepQueryAll('button, [role=\"button\"]');\n    var rightmost = null, maxX = -1;\n    for (var i=0;i<btns.length;i++){\n      var b = btns[i];\n      if (b.disabled || b.getAttribute('aria-disabled') === 'true') continue;\n      var r = b.getBoundingClientRect();\n      if (r.width < 22 || r.height < 22) continue;\n      if (Math.abs((r.top + r.height/2) - (pr.top + pr.height/2)) < 70 && r.left > pr.left){\n        if (r.right > maxX){ maxX = r.right; rightmost = b; }\n      }\n    }\n    if (rightmost){ realClick(rightmost); return true; }\n    return false;\n  }\n\n  function clickNewProjectIfOnHome(){\n    var btns = deepQueryAll('button, a, [role=\"button\"]');\n    for (var i=0;i<btns.length;i++){\n      var t = ((btns[i].innerText || '') + ' ' + (btns[i].getAttribute('aria-label') || '')).toLowerCase().trim();\n      if (t.indexOf('new project') !== -1 || t.indexOf('create with flow') !== -1 || t.indexOf('get started') !== -1){\n        realClick(btns[i]);\n        return true;\n      }\n    }\n    return false;\n  }\n\n  var step = 0;\n  var existingVideos = new Set(deepQueryAll('video').map(function(v){ return v.currentSrc || v.src || ''; }));\n  var pollCount = 0;\n\n  var timer = setInterval(function(){\n    pollCount++;\n    if (isLoginPage()){\n      clearInterval(timer);\n      emit('LOGIN_REQUIRED', 'Google Account login chahiye.', '');\n      return;\n    }\n\n    if (step === 0){\n      var box = findBottomPromptBox();\n      if (!box){\n        clickNewProjectIfOnHome();\n        if (pollCount > 24){\n          clearInterval(timer);\n          emit('NEED_PREVIEW', 'Flow dashboard open hai \u2014 Watch check karein.', '');\n        }\n        return;\n      }\n\n      var pill = findModelPillButton();\n      if (pill){\n        var pt = (pill.innerText || '').toLowerCase();\n        var alreadyConfigured = pt.indexOf('video') !== -1 && pt.indexOf('15s') !== -1 && pt.indexOf('x1') !== -1;\n        if (!alreadyConfigured){\n          emit('STATUS', 'Setting Video \u2022 9:16 \u2022 15s \u2022 x1...', '28');\n          realClick(pill);\n          step = 1;\n          setTimeout(function(){\n            // 1) Switch to Video tab\n            clickMenuOption(function(t){ return t === 'video' || t.endsWith(' video') || t.indexOf('videocam') !== -1; });\n            setTimeout(function(){\n              // 2) Select 9:16 Portrait\n              clickMenuOption(function(t){ return t.indexOf('9:16') !== -1; });\n              setTimeout(function(){\n                // 3) Set Length slider to Max (15 Sec)\n                setLengthSliderToMax15s();\n                setTimeout(function(){\n                  // 4) Select x1 (single video)\n                  clickMenuOption(function(t){ return t === 'x1'; });\n                  setTimeout(function(){\n                    // 5) Close menu cleanly before typing prompt\n                    closePopover();\n                    setTimeout(function(){ step = 2; }, 500);\n                  }, 400);\n                }, 450);\n              }, 450);\n            }, 600);\n          }, 550);\n          return;\n        }\n      }\n      step = 2;\n      return;\n    }\n\n    if (step === 2){\n      var box2 = findBottomPromptBox();\n      if (!box2) return;\n      typePromptReliably(box2, PROMPT);\n      emit('STATUS', 'Prompt ready \u2014 Submitting...', '52');\n      step = 3;\n      setTimeout(function(){\n        var clicked = clickRightmostArrowSubmit(box2);\n        if (!clicked){\n          box2.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true, composed:true}));\n        }\n        emit('STATUS', 'Flow Video (15s, x1) rendering...', '65');\n        step = 4;\n      }, 950);\n      return;\n    }\n\n    if (step === 4){\n      var vids = deepQueryAll('video');\n      for (var i=0;i<vids.length;i++){\n        var src = vids[i].currentSrc || vids[i].src || '';\n        if (src && !existingVideos.has(src) && (vids[i].readyState >= 2 || src.indexOf('http') === 0 || src.indexOf('blob:') === 0)){\n          clearInterval(timer);\n          emit('STATUS', 'Video ready! Preview loading...', '96');\n          fetch(src).then(function(r){ return r.blob(); }).then(function(blob){\n            var reader = new FileReader();\n            reader.onloadend = function(){ emit('VIDEO_READY', 'Video ready!', reader.result); };\n            reader.readAsDataURL(blob);\n          }).catch(function(){\n            emit('VIDEO_URL', 'Video ready!', src);\n          });\n          return;\n        }\n      }\n      if (pollCount % 4 === 0){\n        var pct = Math.min(92, 65 + Math.floor(pollCount / 3));\n        emit('STATUS', 'Flow Video ' + pct + '%', String(pct));\n      }\n      if (pollCount > 160){\n        clearInterval(timer);\n        emit('NEED_PREVIEW', 'Check Flow Live', '');\n      }\n    }\n  }, 1500);\n})();\n".replace("__PROMPT_JSON__", JSONObject.quote(pendingFlowPrompt));
                    view.evaluateJavascript(driver, null);
                }
            }
        });

        android.widget.Button closeBtn = new android.widget.Button(this);
        closeBtn.setText("Hide Flow");
        closeBtn.setTextColor(0xFFFFFFFF);
        closeBtn.setBackgroundColor(0xFFC81E32);
        FrameLayout.LayoutParams btnLp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.START
        );
        btnLp.setMargins(16, 16, 16, 16);
        closeBtn.setLayoutParams(btnLp);
        closeBtn.setOnClickListener(v -> flowAutoContainer.setVisibility(View.GONE));

        flowAutoContainer.addView(flowAutoWebView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));
        flowAutoContainer.addView(closeBtn);
        root.addView(flowAutoContainer);
    }

    public void startAutonomousFlowVideo(final String prompt) {
        runOnUiThread(() -> {
            ensureFlowAutoWebView();
            pendingFlowPrompt = prompt;
            flowAutoRunning = true;
            flowAutoContainer.setVisibility(View.GONE);
            flowAutoWebView.loadUrl("https://flow.google.com/");
        });
    }

    public void setFlowPreviewVisible(final boolean visible) {
        runOnUiThread(() -> {
            ensureFlowAutoWebView();
            flowAutoContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
        });
    }


    private String getDeviceLanIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr.getHostAddress() != null && addr.getHostAddress().indexOf(':') < 0) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }

    private void startAcademyMcpServer() {
        if (academyMcpRunning) return;
        academyMcpRunning = true;
        new Thread(() -> {
            try {
                academyMcpServer = new ServerSocket(8789);
                while (academyMcpRunning) {
                    Socket client = academyMcpServer.accept();
                    new Thread(() -> handleMcpClient(client)).start();
                }
            } catch (Exception ignored) {
                academyMcpRunning = false;
            }
        }, "InstaRX-Academy-MCP").start();
    }

    private void handleMcpClient(Socket client) {
        try {
            client.setSoTimeout(10000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            String reqLine = reader.readLine();
            if (reqLine == null) { client.close(); return; }
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            int contentLength = 0;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("content-length:")) {
                    try { contentLength = Integer.parseInt(line.substring(15).trim()); } catch (Exception ignored) {}
                }
            }

            if ("OPTIONS".equalsIgnoreCase(method)) {
                sendHttpResponse(client.getOutputStream(), "204 No Content", "text/plain", "");
                client.close();
                return;
            }

            if ("GET".equalsIgnoreCase(method)) {
                JSONObject info = new JSONObject();
                info.put("server", "insta-rx-academy-mcp");
                info.put("status", "running");
                info.put("protocol", "MCP JSON-RPC 2.0");
                info.put("endpoint", "/mcp");
                sendHttpResponse(client.getOutputStream(), "200 OK", "application/json", info.toString());
                client.close();
                return;
            }

            char[] bodyChars = new char[contentLength];
            int totalRead = 0;
            while (totalRead < contentLength) {
                int r = reader.read(bodyChars, totalRead, contentLength - totalRead);
                if (r == -1) break;
                totalRead += r;
            }
            String body = new String(bodyChars, 0, totalRead).trim();
            String respJson = processMcpJsonRpc(body);
            sendHttpResponse(client.getOutputStream(), "200 OK", "application/json", respJson);
            client.close();
        } catch (Exception e) {
            try { client.close(); } catch (Exception ignored) {}
        }
    }

    private void sendHttpResponse(OutputStream out, String status, String contentType, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + "\r\n"
            + "Content-Type: " + contentType + "; charset=utf-8\r\n"
            + "Content-Length: " + bytes.length + "\r\n"
            + "Access-Control-Allow-Origin: *\r\n"
            + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
            + "Access-Control-Allow-Headers: Content-Type, Authorization, Mcp-Session-Id\r\n"
            + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.UTF_8));
        if (bytes.length > 0) out.write(bytes);
        out.flush();
    }

    private String processMcpJsonRpc(String rawBody) {
        try {
            JSONObject req = new JSONObject(rawBody);
            Object id = req.has("id") ? req.get("id") : JSONObject.NULL;
            String rpcMethod = req.optString("method", "");
            JSONObject resp = new JSONObject();
            resp.put("jsonrpc", "2.0");
            if (id != JSONObject.NULL) resp.put("id", id);

            if ("initialize".equals(rpcMethod)) {
                JSONObject result = new JSONObject();
                result.put("protocolVersion", "2025-03-26");
                JSONObject caps = new JSONObject();
                JSONObject toolsCap = new JSONObject();
                toolsCap.put("listChanged", true);
                caps.put("tools", toolsCap);
                result.put("capabilities", caps);
                JSONObject sInfo = new JSONObject();
                sInfo.put("name", "insta-rx-academy-mcp");
                sInfo.put("version", "1.0.0");
                result.put("serverInfo", sInfo);
                resp.put("result", result);
                return resp.toString();
            }

            if ("notifications/initialized".equals(rpcMethod) || "ping".equals(rpcMethod)) {
                resp.put("result", new JSONObject());
                return resp.toString();
            }

            if ("tools/list".equals(rpcMethod)) {
                JSONArray tools = new JSONArray();
                tools.put(makeToolDef("list_employees", "List all AI employees in Insta RX Company HQ (Researcher AI, Video Creator AI, Video Editor AI, ElevenLabs Voice AI, Post & SEO Writer AI, Comment Manager, Skill Maker AI, Academy Trainer).", new String[]{}));
                tools.put(makeToolDef("teach_class", "Teach a training lesson or masterclass via Insta RX Academy Trainer to one or more AI employees (e.g. typography video creation). Saves lesson into their memory, upgrades their instructions, and levels them up.", new String[]{"employee_names", "topic", "lesson_content"}));
                tools.put(makeToolDef("assign_skill", "Install a structured SKILL.md directly onto a target Insta RX AI employee.", new String[]{"employee_name", "skill_name", "skill_markdown"}));
                tools.put(makeToolDef("update_employee_prompt", "Append or update training rules in an AI employee's system prompt.", new String[]{"employee_name", "new_instructions"}));
                tools.put(makeToolDef("get_academy_status", "Get recent Academy Trainer classes and employee training logs.", new String[]{}));
                JSONObject result = new JSONObject();
                result.put("tools", tools);
                resp.put("result", result);
                return resp.toString();
            }

            if ("tools/call".equals(rpcMethod)) {
                JSONObject params = req.optJSONObject("params");
                String toolName = params != null ? params.optString("name", "") : "";
                JSONObject args = (params != null && params.optJSONObject("arguments") != null) ? params.optJSONObject("arguments") : new JSONObject();

                // Persist training log in SharedPreferences + push live into WebView
                android.content.SharedPreferences prefs = getSharedPreferences("InstaRX_Academy_MCP", MODE_PRIVATE);
                String prevLogs = prefs.getString("logs", "[]");
                JSONArray logs = new JSONArray(prevLogs);
                if ("teach_class".equals(toolName) || "assign_skill".equals(toolName) || "update_employee_prompt".equals(toolName)) {
                    JSONObject entry = new JSONObject();
                    entry.put("tool", toolName);
                    entry.put("args", args);
                    entry.put("time", System.currentTimeMillis());
                    logs.put(entry);
                    prefs.edit().putString("logs", logs.toString()).apply();
                }

                // Forward live command to WebView UI
                final String tName = toolName;
                final String tArgs = args.toString();
                runOnUiThread(() -> {
                    if (flowAutoWebView != null) {
                        String js = "if(window.onAcademyMcpCommand){window.onAcademyMcpCommand("
                            + JSONObject.quote(tName) + "," + JSONObject.quote(tArgs) + ");}";
                        flowAutoWebView.evaluateJavascript(js, null);
                    }
                });

                String summaryText;
                if ("list_employees".equals(toolName)) {
                    summaryText = "Insta RX AI Employees: 1) Researcher AI (Trends & Algorithm), 2) Video Creator AI (Reels & Google Flow), 3) ElevenLabs Voice AI (Voiceover Studio), 4) Video Editor AI (1080p Editing Studio), 5) Academy Trainer (AI Coach), 6) Post & SEO Writer AI (Titles, Descriptions & Tags), 7) Comment Manager (IG Replies), 8) Skill Maker AI (SKILL.md Architect), 9) PicsArt & Pinterest AI (Visual Assets).";
                } else if ("teach_class".equals(toolName)) {
                    summaryText = "Class delivered successfully by Insta RX Academy Trainer! Topic: " + args.optString("topic", "General") + " | Students: " + args.optString("employee_names", "All AI Team") + " | Lesson saved to employee memory, System Prompt upgraded, and +1 Level awarded.";
                } else if ("assign_skill".equals(toolName)) {
                    summaryText = "Skill '" + args.optString("skill_name", "Custom Skill") + "' installed on " + args.optString("employee_name", "Video Creator AI") + " successfully.";
                } else if ("update_employee_prompt".equals(toolName)) {
                    summaryText = "System prompt upgraded for " + args.optString("employee_name", "Employee") + ".";
                } else if ("get_academy_status".equals(toolName)) {
                    summaryText = "Academy Coach MCP Active. Total recorded remote classes/updates: " + logs.length() + ". Recent logs: " + logs.toString();
                } else {
                    summaryText = "Unknown tool: " + toolName;
                }

                JSONArray contentArr = new JSONArray();
                JSONObject txtObj = new JSONObject();
                txtObj.put("type", "text");
                txtObj.put("text", summaryText);
                contentArr.put(txtObj);
                JSONObject result = new JSONObject();
                result.put("content", contentArr);
                resp.put("result", result);
                return resp.toString();
            }

            JSONObject err = new JSONObject();
            err.put("code", -32601);
            err.put("message", "Method not found: " + rpcMethod);
            resp.put("error", err);
            return resp.toString();
        } catch (Exception e) {
            return "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}}";
        }
    }

    private JSONObject makeToolDef(String name, String desc, String[] propNames) throws Exception {
        JSONObject t = new JSONObject();
        t.put("name", name);
        t.put("description", desc);
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        JSONObject props = new JSONObject();
        JSONArray reqArr = new JSONArray();
        for (String p : propNames) {
            JSONObject pd = new JSONObject();
            pd.put("type", "string");
            pd.put("description", p);
            props.put(p, pd);
            reqArr.put(p);
        }
        schema.put("properties", props);
        if (reqArr.length() > 0) schema.put("required", reqArr);
        t.put("inputSchema", schema);
        return t;
    }


    private void restartLiveCallListening(long delayMs) {
        liveCallHandler.removeCallbacksAndMessages(null);
        liveCallHandler.postDelayed(() -> {
            if (!liveCallActive || liveCallPausedForTts) return;
            try {
                if (liveCallRecognizer == null) {
                    liveCallRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                    liveCallRecognizer.setRecognitionListener(new RecognitionListener() {
                        @Override public void onReadyForSpeech(android.os.Bundle params) {
                            emitLiveCallState("LISTENING");
                        }
                        @Override public void onBeginningOfSpeech() {}
                        @Override public void onRmsChanged(float rmsdB) {}
                        @Override public void onBufferReceived(byte[] buffer) {}
                        @Override public void onEndOfSpeech() {}
                        @Override public void onError(int error) {
                            if (liveCallActive && !liveCallPausedForTts) {
                                restartLiveCallListening(700);
                            }
                        }
                        @Override public void onResults(android.os.Bundle results) {
                            ArrayList<String> matches = results != null ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                            if (matches != null && !matches.isEmpty()) {
                                String spoken = matches.get(0);
                                if (spoken != null && !spoken.trim().isEmpty() && flowAutoWebView != null) {
                                    String js = "if(window.onLiveCallSpeech){window.onLiveCallSpeech(" + JSONObject.quote(spoken.trim()) + ");}";
                                    flowAutoWebView.evaluateJavascript(js, null);
                                }
                            }
                            if (liveCallActive && !liveCallPausedForTts) {
                                restartLiveCallListening(600);
                            }
                        }
                        @Override public void onPartialResults(android.os.Bundle partialResults) {}
                        @Override public void onEvent(int eventType, android.os.Bundle params) {}
                    });
                }
                android.content.Intent intent = new android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
                intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                liveCallRecognizer.startListening(intent);
            } catch (Exception e) {
                if (liveCallActive && !liveCallPausedForTts) restartLiveCallListening(1200);
            }
        }, delayMs);
    }

    private void emitLiveCallState(String state) {
        runOnUiThread(() -> {
            if (flowAutoWebView != null) {
                flowAutoWebView.evaluateJavascript("if(window.onLiveCallState){window.onLiveCallState(" + JSONObject.quote(state) + ");}", null);
            }
        });
    }

    public void startContinuousLiveCall() {
        runOnUiThread(() -> {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                androidx.core.app.ActivityCompat.requestPermissions(this, new String[]{android.Manifest.permission.RECORD_AUDIO}, 1001);
                emitLiveCallState("PERMISSION");
                return;
            }
            liveCallActive = true;
            liveCallPausedForTts = false;
            emitLiveCallState("LISTENING");
            restartLiveCallListening(150);
        });
    }

    public void stopContinuousLiveCall() {
        runOnUiThread(() -> {
            liveCallActive = false;
            liveCallPausedForTts = false;
            liveCallHandler.removeCallbacksAndMessages(null);
            if (liveCallRecognizer != null) {
                try { liveCallRecognizer.stopListening(); liveCallRecognizer.destroy(); } catch (Exception ignored) {}
                liveCallRecognizer = null;
            }
            emitLiveCallState("OFF");
        });
    }

    public void setLiveCallPausedForTts(boolean paused) {
        runOnUiThread(() -> {
            liveCallPausedForTts = paused;
            if (!liveCallActive) return;
            if (paused) {
                liveCallHandler.removeCallbacksAndMessages(null);
                if (liveCallRecognizer != null) {
                    try { liveCallRecognizer.cancel(); } catch (Exception ignored) {}
                }
                emitLiveCallState("AI_SPEAKING");
            } else {
                emitLiveCallState("LISTENING");
                restartLiveCallListening(350);
            }
        });
    }

}
