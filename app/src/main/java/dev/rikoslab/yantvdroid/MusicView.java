package dev.rikoslab.yantvdroid;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.http.SslError;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** The official service runs separately from the offline launcher, with no JS bridge. */
@SuppressLint("ViewConstructor") // Constructed with a live TvActivity, never inflated from XML.
final class MusicView extends FrameLayout {
    private final TvActivity host;
    private final WebView web;
    private final ProgressBar progress;
    private final TextView hint;
    private final TvPointer dot;
    private final String adapter;
    private String pending;
    private boolean pointer, musicPage, loaded, failed, closed, newRoot;
    private int historyStart;
    private final Runnable timeout =
            () -> fail("Сайт не ответил. Проверьте подключение к интернету и повторите попытку.");

    @SuppressLint("SetJavaScriptEnabled")
    MusicView(TvActivity activity) {
        super(activity);
        host = activity;
        setBackgroundColor(Color.rgb(13, 13, 17));
        adapter = asset("music.js");
        web = new WebView(activity);
        web.setBackgroundColor(Color.rgb(13, 13, 17));
        LayoutParams box = new LayoutParams(-1, -1);
        box.bottomMargin = dp(32);
        addView(web, box);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportZoom(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new PageClient());
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        addView(progress, new LayoutParams(-1, dp(4), Gravity.TOP));
        web.setWebChromeClient(
                new WebChromeClient() {
                    @Override
                    public void onProgressChanged(WebView v, int percent) {
                        progress.setProgress(percent);
                        progress.setVisibility(percent < 100 ? VISIBLE : GONE);
                    }
                });
        hint = new TextView(activity);
        hint.setGravity(Gravity.CENTER);
        hint.setTextColor(Color.rgb(222, 222, 233));
        hint.setTextSize(13);
        hint.setSingleLine();
        addView(hint, new LayoutParams(-1, dp(32), Gravity.BOTTOM));
        dot = new TvPointer(activity, web);
        addView(dot, new LayoutParams(dp(18), dp(18)));
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private String asset(String name) {
        try (InputStream input = host.getAssets().open(name);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            throw new IllegalStateException("Missing packaged TV controls", e);
        }
    }

    void open(String url, String action) {
        if (!MusicRoutes.allowed(url)) return;
        if (ready() && url.equals(web.getUrl())) {
            perform(action);
            return;
        }
        pending = action;
        newRoot = true;
        failed = loaded = false;
        web.stopLoading();
        web.loadUrl(url);
        beginLoad();
    }

    private void perform(String action) {
        if ("vibe".equals(action)) command("wave()");
        if ("likes".equals(action)) command("likes()");
    }

    void focusPage() {
        web.requestFocus();
    }

    boolean ready() {
        return loaded && !failed && !closed;
    }

    private void beginLoad() {
        loaded = false;
        hint.setText(R.string.loading);
        dot.enable(false);
        removeCallbacks(timeout);
        postDelayed(timeout, 45000);
    }

    private void fail(String message) {
        if (closed || failed) return;
        failed = true;
        loaded = false;
        removeCallbacks(timeout);
        web.stopLoading();
        host.showMenu(message);
    }

    private final class PageClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return r.isForMainFrame() && reject(r.getUrl().toString());
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView v, String url) {
            return reject(url);
        }

        private boolean reject(String url) {
            if (MusicRoutes.allowed(url)) return false;
            Toast.makeText(host, "Эта ссылка ведёт за пределы Яндекс Музыки", Toast.LENGTH_SHORT)
                    .show();
            return true;
        }

        @Override
        public void onPageStarted(WebView v, String url, Bitmap favicon) {
            if (closed) return;
            if (!MusicRoutes.allowed(url)) {
                fail("Для этой страницы требуется внешний браузер.");
                return;
            }
            beginLoad();
            musicPage = MusicRoutes.music(url);
            applyAppearance();
        }

        @Override
        public void onPageFinished(WebView v, String url) {
            if (closed || failed || !url.equals(v.getUrl()) || !MusicRoutes.allowed(url)) return;
            removeCallbacks(timeout);
            if (newRoot) {
                historyStart = v.copyBackForwardList().getCurrentIndex();
                newRoot = false;
            }
            musicPage = MusicRoutes.music(url);
            loaded = true;
            if (musicPage) {
                v.evaluateJavascript(adapter, null);
                applyAppearance();
            }
            usePointer(!musicPage);
            if (musicPage) perform(pending);
            pending = null;
            CookieManager.getInstance().flush();
        }

        @Override
        public boolean onRenderProcessGone(
                WebView v, android.webkit.RenderProcessGoneDetail detail) {
            if (!closed) {
                closed = true;
                removeCallbacks(timeout);
                removeView(v);
                v.destroy();
                host.lostRenderer(MusicView.this);
            }
            return true;
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
            if (req.isForMainFrame())
                fail(
                        "Не удалось открыть страницу Яндекса. Проверьте сеть, дату и время на"
                            + " телевизоре.");
        }

        @Override
        public void onReceivedSslError(WebView v, SslErrorHandler handler, SslError err) {
            handler.cancel();
            if (err.getUrl() != null && err.getUrl().equals(v.getUrl()))
                fail(
                        "Не удалось проверить защищённое соединение. Проверьте дату и время на"
                            + " телевизоре.");
        }
    }

    private String invoke(String js) {
        return "location.origin==='https://music.yandex.ru' && window.__yanTv && window.__yanTv."
                + js;
    }

    private void command(String js) {
        if (ready() && musicPage && MusicRoutes.music(web.getUrl()))
            web.evaluateJavascript(invoke(js), null);
    }

    void applyAppearance() {
        JSONObject settings = host.preferences();
        int scale = Math.min(135, Math.max(80, settings.optInt("scale", 100)));
        web.getSettings().setTextZoom(musicPage ? scale : 100);
        command("configure(" + settings + ")");
    }

    private void usePointer(boolean enabled) {
        pointer = enabled;
        dot.enable(pointer);
        if (musicPage) command(pointer ? "command('pointer')" : "command('arrows')");
        hint.setText(
                !musicPage
                        ? R.string.signin_hint
                        : pointer ? R.string.cursor_hint : R.string.nav_hint);
    }

    void togglePointer() {
        if (!ready()) return;
        if (musicPage) usePointer(!pointer);
        else usePointer(true);
    }

    void move(String key, int repeat) {
        if (!ready()) return;
        if (pointer)
            dot.move(
                    key.equals("left") ? -1 : key.equals("right") ? 1 : 0,
                    key.equals("up") ? -1 : key.equals("down") ? 1 : 0,
                    repeat);
        else command("command('" + key + "')");
    }

    void enter() {
        if (!ready()) return;
        if (pointer) {
            dot.click();
            return;
        }
        if (!musicPage || !MusicRoutes.music(web.getUrl())) return;
        web.evaluateJavascript(
                invoke("command('enter')"),
                result -> {
                    if (!ready()
                            || !MusicRoutes.music(web.getUrl())
                            || result == null
                            || !result.startsWith("[")) return;
                    try {
                        JSONArray point = new JSONArray(result);
                        int x = point.getInt(0), y = point.getInt(1);
                        if (x >= 0 && x <= 10000 && y >= 0 && y <= 10000)
                            dot.tap(x * web.getWidth() / 10000f, y * web.getHeight() / 10000f);
                    } catch (JSONException ignored) {
                    }
                });
    }

    void transport(String key) {
        command("command('" + key + "')");
    }

    boolean back() {
        if (pointer && musicPage && ready()) {
            usePointer(false);
            return true;
        }
        if (ready()
                && web.canGoBack()
                && web.copyBackForwardList().getCurrentIndex() > historyStart) {
            web.goBack();
            return true;
        }
        if (!ready()) {
            failed = true;
            removeCallbacks(timeout);
            web.stopLoading();
        }
        return false;
    }

    void pause() {
        transport("pause");
        web.onPause();
    }

    void resume() {
        web.onResume();
    }

    void release(boolean clear) {
        closed = true;
        removeCallbacks(timeout);
        removeAllViews();
        web.stopLoading();
        if (clear) {
            web.clearCache(true);
            web.clearHistory();
            web.clearFormData();
        }
        web.destroy();
    }
}
