package io.github.alexendredetonthash.estrade;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;

/** Estrade en application : le site dans une WebView plein écran, avec la dictée d'Android. */
public class MainActivity extends Activity {
    private static final String HOME = "https://alexendredetont-hash.github.io/estrade/";
    private static final String HOST = "alexendredetont-hash.github.io";
    private static final int REQ_MIC = 1;

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SpeechRecognizer sr;
    private boolean listening = false;
    private String lang = "fr-FR";
    private PermissionRequest pendingWebPerm;
    private Runnable afterMic;
    private int savedNotif = -1, savedSystem = -1, savedMusic = -1;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#191919"));
        w.setNavigationBarColor(Color.parseColor("#191919"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#191919"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        s.setUserAgentString(s.getUserAgentString() + " EstradeAndroid/1");

        web.addJavascriptInterface(new Bridge(), "EstradeAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith("/estrade")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { /* rien */ }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest req) {
                ui.post(() -> withMic(() -> req.grant(req.getResources()), req));
            }
        });

        if (b != null) web.restoreState(b); else web.loadUrl(HOME);
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        stopListening(false);
        if (sr != null) { sr.destroy(); sr = null; }
        web.destroy();
        super.onDestroy();
    }

    /* ---------- Micro ---------- */
    private boolean hasMic() {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void withMic(Runnable ok, PermissionRequest webReq) {
        if (hasMic()) { ok.run(); return; }
        afterMic = ok; pendingWebPerm = webReq;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        if (code != REQ_MIC) return;
        Runnable ok = afterMic; PermissionRequest wr = pendingWebPerm;
        afterMic = null; pendingWebPerm = null;
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) { if (ok != null) ok.run(); }
        else {
            if (wr != null) wr.deny();
            emit("error", "not-allowed", false);
            emit("end", "", false);
        }
    }

    /* ---------- Reconnaissance vocale d'Android, relancée en continu ---------- */
    private void startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            emit("error", "service-not-allowed", false); emit("end", "", false); return;
        }
        listening = true;
        muteBeeps(true);
        if (sr == null) {
            sr = SpeechRecognizer.createSpeechRecognizer(this);
            sr.setRecognitionListener(new Listener());
        }
        listenOnce();
        emit("audiostart", "", false);
    }

    private void listenOnce() {
        if (!listening || sr == null) return;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        i.putExtra("android.speech.extra.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", 4000);
        i.putExtra("android.speech.extra.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS", 3000);
        i.putExtra("android.speech.extra.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS", 15000);
        try { sr.startListening(i); } catch (Exception e) { ui.postDelayed(this::listenOnce, 500); }
    }

    private void stopListening(boolean notify) {
        boolean was = listening;
        listening = false;
        if (sr != null) { try { sr.stopListening(); sr.cancel(); } catch (Exception e) { /* rien */ } }
        ui.postDelayed(() -> muteBeeps(false), 600);
        if (notify && was) emit("end", "", false);
    }

    private void restartSoon(long ms) {
        if (listening) ui.postDelayed(this::listenOnce, ms);
    }

    /** Coupe les bips de démarrage que certains téléphones jouent à chaque relance. */
    private void muteBeeps(boolean mute) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        try {
            if (mute) {
                if (savedNotif < 0) {
                    savedNotif = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION);
                    savedSystem = am.getStreamVolume(AudioManager.STREAM_SYSTEM);
                    savedMusic = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                }
                am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0);
                am.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            } else if (savedNotif >= 0 && !listening) {
                am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, savedNotif, 0);
                am.setStreamVolume(AudioManager.STREAM_SYSTEM, savedSystem, 0);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusic, 0);
                savedNotif = savedSystem = savedMusic = -1;
            }
        } catch (SecurityException e) { /* mode Ne pas déranger : on laisse tel quel */ }
    }

    private class Listener implements RecognitionListener {
        @Override public void onReadyForSpeech(Bundle p) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float db) { emitNum("rms", db); }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int t, Bundle p) { }

        @Override public void onPartialResults(Bundle r) {
            String t = first(r);
            if (t != null && !t.isEmpty()) emit("result", t, false);
        }

        @Override public void onResults(Bundle r) {
            String t = first(r);
            if (t != null && !t.trim().isEmpty()) emit("result", t, true);
            else emit("result", "", false);
            restartSoon(50);
        }

        @Override public void onError(int e) {
            if (!listening) return;
            switch (e) {
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    listening = false; emit("error", "not-allowed", false); emit("end", "", false); muteBeeps(false); break;
                case SpeechRecognizer.ERROR_AUDIO:
                    emit("error", "audio-capture", false); restartSoon(800); break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                case SpeechRecognizer.ERROR_SERVER:
                    emit("error", "network", false); restartSoon(3000); break;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    try { sr.cancel(); } catch (Exception x) { /* rien */ }
                    restartSoon(400); break;
                default: // pas de parole, rien compris : on relance sans rien dire
                    emit("result", "", false); restartSoon(80);
            }
        }
    }

    private static String first(Bundle r) {
        ArrayList<String> l = r == null ? null : r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return l == null || l.isEmpty() ? null : l.get(0);
    }

    private void emit(String type, String a, boolean fin) {
        final String js = "window.__estradeSR&&window.__estradeSR(" + JSONObject.quote(type) + "," + JSONObject.quote(a) + "," + fin + ")";
        ui.post(() -> web.evaluateJavascript(js, null));
    }

    private void emitNum(String type, float v) {
        final String js = "window.__estradeSR&&window.__estradeSR(" + JSONObject.quote(type) + "," + v + ")";
        ui.post(() -> web.evaluateJavascript(js, null));
    }

    /* ---------- Pont appelé par la page ---------- */
    private class Bridge {
        @JavascriptInterface public void start(final String l) {
            ui.post(() -> { lang = l == null || l.isEmpty() ? "fr-FR" : l; withMic(MainActivity.this::startListening, null); });
        }

        @JavascriptInterface public void stop() { ui.post(() -> stopListening(true)); }

        @JavascriptInterface public void save(final String name, final String b64, final String mime) {
            ui.post(() -> saveFile(name, b64, mime));
        }

        @JavascriptInterface public void print(final String title) {
            ui.post(() -> {
                PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
                if (pm != null) pm.print(title == null ? "Estrade" : title, web.createPrintDocumentAdapter(title == null ? "Estrade" : title), new PrintAttributes.Builder().build());
            });
        }
    }

    private void saveFile(String name, String b64, String mime) {
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) throw new Exception("stockage indisponible");
                try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(data); }
            } else {
                File d = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                try (FileOutputStream o = new FileOutputStream(new File(d, name))) { o.write(data); }
            }
            Toast.makeText(this, "« " + name + " » enregistré dans Téléchargements", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Impossible d’enregistrer le fichier : " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
