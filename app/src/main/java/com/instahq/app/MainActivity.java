package com.instahq.app;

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
                    String driver = "\n(function(){\n  if (window.__INSTARX_FLOW_DRIVER__) return;\n  window.__INSTARX_FLOW_DRIVER__ = true;\n  var PROMPT = __PROMPT_JSON__;\n  function emit(type, msg, data){\n    try {\n      if (window.FlowAutoBridge) window.FlowAutoBridge.onEvent(type, String(msg || ''), String(data || ''));\n    } catch(e){}\n  }\n  function isLoginPage(){\n    return location.href.indexOf('accounts.google.com') !== -1 || !!document.querySelector('input[type=\"email\"]');\n  }\n  if (isLoginPage()){\n    emit('LOGIN_REQUIRED', 'Google Account login session expired ya logged in nahi hai. Ek baar Login kar dijiye.', '');\n    return;\n  }\n  emit('STATUS', 'Google Flow open ho gaya. Video Creator AI project start kar raha hai...', '25');\n\n  function setNativeValue(el, val){\n    el.focus();\n    if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {\n      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;\n      var desc = Object.getOwnPropertyDescriptor(proto, 'value');\n      if (desc && desc.set) desc.set.call(el, val); else el.value = val;\n      el.dispatchEvent(new Event('input', {bubbles:true}));\n      el.dispatchEvent(new Event('change', {bubbles:true}));\n    } else if (el.isContentEditable) {\n      el.innerText = val;\n      el.dispatchEvent(new InputEvent('input', {bubbles:true, data: val, inputType: 'insertText'}));\n    }\n  }\n\n  function findPromptBox(){\n    var selectors = [\n      'textarea',\n      '[contenteditable=\"true\"][role=\"textbox\"]',\n      '[contenteditable=\"true\"]',\n      'input[type=\"text\"]'\n    ];\n    for (var i=0;i<selectors.length;i++){\n      var list = document.querySelectorAll(selectors[i]);\n      for (var j=0;j<list.length;j++){\n        var el = list[j];\n        var r = el.getBoundingClientRect();\n        if (r.width > 120 && r.height > 20) return el;\n      }\n    }\n    return null;\n  }\n\n  function clickNewProjectIfNeeded(){\n    var btns = document.querySelectorAll('button, a, [role=\"button\"]');\n    for (var i=0;i<btns.length;i++){\n      var t = (btns[i].innerText || btns[i].getAttribute('aria-label') || '').toLowerCase().trim();\n      if (t === 'new project' || t.indexOf('new project') !== -1 || t === '+ new project' || t === 'create with flow' || t === 'get started'){\n        btns[i].click();\n        return true;\n      }\n    }\n    return false;\n  }\n\n  function clickGenerateBtn(){\n    var btns = document.querySelectorAll('button, [role=\"button\"]');\n    for (var i=0;i<btns.length;i++){\n      var b = btns[i];\n      if (b.disabled) continue;\n      var t = (b.innerText || b.getAttribute('aria-label') || b.getAttribute('title') || '').toLowerCase().trim();\n      if (t.indexOf('generate') !== -1 || t.indexOf('create') !== -1 || t === 'send' || t.indexOf('arrow_forward') !== -1 || t.indexOf('submit') !== -1){\n        b.click();\n        return true;\n      }\n    }\n    return false;\n  }\n\n  var step = 0;\n  var existingVideos = new Set(Array.from(document.querySelectorAll('video')).map(function(v){ return v.currentSrc || v.src || ''; }));\n  var pollCount = 0;\n\n  var timer = setInterval(function(){\n    pollCount++;\n    if (isLoginPage()){\n      clearInterval(timer);\n      emit('LOGIN_REQUIRED', 'Google Account login chahiye.', '');\n      return;\n    }\n    if (step === 0){\n      var box = findPromptBox();\n      if (!box){\n        clickNewProjectIfNeeded();\n        if (pollCount > 25){\n          clearInterval(timer);\n          emit('NEED_PREVIEW', 'Google Flow dashboard khula hai. Watch AI Live dabakar 1 baar screen check karein ya New Project tap karein.', '');\n        }\n        return;\n      }\n      setNativeValue(box, PROMPT);\n      emit('STATUS', 'Prompt auto-type ho gaya. Video Creator AI Generate daba raha hai...', '45');\n      step = 1;\n      setTimeout(function(){\n        var clicked = clickGenerateBtn();\n        if (!clicked){\n          box.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true}));\n        }\n        emit('STATUS', 'Google Flow video render kar raha hai (auto-monitoring)...', '65');\n        step = 2;\n      }, 900);\n      return;\n    }\n\n    if (step === 2){\n      var vids = document.querySelectorAll('video');\n      for (var i=0;i<vids.length;i++){\n        var src = vids[i].currentSrc || vids[i].src || '';\n        if (src && !existingVideos.has(src) && (vids[i].readyState >= 2 || src.indexOf('http') === 0 || src.indexOf('blob:') === 0)){\n          clearInterval(timer);\n          emit('STATUS', 'Video ready! Boss preview prepare ho raha hai...', '92');\n          fetch(src).then(function(r){ return r.blob(); }).then(function(blob){\n            var reader = new FileReader();\n            reader.onloadend = function(){\n              emit('VIDEO_READY', 'Google Flow video ready!', reader.result);\n            };\n            reader.readAsDataURL(blob);\n          }).catch(function(){\n            emit('VIDEO_URL', 'Video ban gaya! Direct URL ready.', src);\n          });\n          return;\n        }\n      }\n      if (pollCount % 5 === 0){\n        var pct = Math.min(88, 65 + Math.floor(pollCount / 4));\n        emit('STATUS', 'Google Flow AI video generate kar raha hai... (' + pct + '%)', String(pct));\n      }\n      if (pollCount > 120){\n        clearInterval(timer);\n        emit('NEED_PREVIEW', 'Video render me zyada time lag raha hai. Watch AI Live se Flow check kar sakte hain.', '');\n      }\n    }\n  }, 1500);\n})();\n".replace("__PROMPT_JSON__", JSONObject.quote(pendingFlowPrompt));
                    view.evaluateJavascript(driver, null);
                }
            }
        });

        android.widget.Button closeBtn = new android.widget.Button(this);
        closeBtn.setText("Hide Flow (Run in Background)");
        closeBtn.setTextColor(0xFFFFFFFF);
        closeBtn.setBackgroundColor(0xFFC81E32);
        FrameLayout.LayoutParams btnLp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP | Gravity.END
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

}
