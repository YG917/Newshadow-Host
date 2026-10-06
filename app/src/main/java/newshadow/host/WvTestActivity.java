/*
 * 文件职责：仅调试用的物理 Host WebView attached 离线对照(B 组)。
 * 运行于真实 Host 进程/UID,不经 guest bootstrap、不安装身份转换与 Layer J/S hook——
 * 用 /proc/self/status 的 Seccomp 字段从**实际初始化路径**确认(非进程名猜测)。
 * WebView 设置、离线 HTML、可见布局与独立测试 App newshadow.wvtest 完全一致,tag=NSWVTEST。
 * 仅显式 `am start -n newshadow.host/.WvTestActivity` 启动,非 launcher。
 */
package newshadow.host;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.BufferedReader;
import java.io.FileReader;

public final class WvTestActivity extends Activity {
    private static final String TAG = "NSWVTEST";
    private static final String VARIANT = "host_physical";
    private static final String HTML =
            "<html><head><meta charset=\"utf-8\"></head><body style=\"background:#0b0\">"
            + "<h1 id=\"m\">NS_WVTEST_MARKER_OK</h1></body></html>";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final long t0 = SystemClock.elapsedRealtime();
        Log.i(TAG, "variant=" + VARIANT + " onCreate pid=" + Process.myPid()
                + " uid=" + Process.myUid()
                + " procStartTicks=" + readProcStartTicks()
                + " seccomp=" + readSeccomp()
                + " uptimeMs(sinceBoot)=" + t0);
        try {
            PackageInfo pi = WebView.getCurrentWebViewPackage();
            Log.i(TAG, "variant=" + VARIANT + " webviewProvider="
                    + (pi == null ? "null" : pi.packageName + " " + pi.versionName));
        } catch (Throwable e) {
            Log.w(TAG, "variant=" + VARIANT + " provider query failed: " + e.getClass().getName());
        }

        // --- Bounded, diagnostic-only WebView tracing (default OFF via debug.newshadow.wvtrace).
        // Started BEFORE the WebView is created (order logged); does not front-run guest data-dir
        // config (that runs pre-onCreate for the clone; the physical Host uses no suffix). ---
        final android.webkit.TracingController[] tcHolder = {null};
        if (traceEnabled(this)) {
            try {
                android.webkit.TracingController tc = android.webkit.TracingController.getInstance();
                android.webkit.TracingConfig cfg = new android.webkit.TracingConfig.Builder()
                        .addCategories(android.webkit.TracingConfig.CATEGORIES_ALL)
                        .setTracingMode(android.webkit.TracingConfig.RECORD_CONTINUOUSLY)
                        .build();
                boolean was = tc.isTracing();
                tc.start(cfg);
                tcHolder[0] = tc;
                Log.i(TAG, "variant=" + VARIANT + " TRACE start order=before-webview isTracingBefore="
                        + was + " isTracingAfter=" + tc.isTracing());
            } catch (Throwable e) {
                Log.w(TAG, "variant=" + VARIANT + " TRACE start FAILED "
                        + e.getClass().getName() + ": " + e.getMessage());
            }
        }

        FrameLayout root = new FrameLayout(this);
        setContentView(root);
        final WebView web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String u, Bitmap f) {
                Log.i(TAG, "variant=" + VARIANT + " onPageStarted progress=" + v.getProgress());
            }
            @Override public void onPageCommitVisible(WebView v, String u) {
                Log.i(TAG, "variant=" + VARIANT + " onPageCommitVisible progress=" + v.getProgress());
            }
            @Override public void onPageFinished(WebView v, String u) {
                Log.i(TAG, "variant=" + VARIANT + " onPageFinished progress=" + v.getProgress());
                try {
                    v.evaluateJavascript(
                            "(document.getElementById('m')||{}).innerText||'NO_MARKER'",
                            new ValueCallback<String>() {
                                @Override public void onReceiveValue(String value) {
                                    Log.i(TAG, "variant=" + VARIANT + " bodyMarkerJs=" + value);
                                }
                            });
                } catch (Throwable e) {
                    Log.w(TAG, "variant=" + VARIANT + " evaluateJavascript failed: " + e.getClass().getName());
                }
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r != null && r.isForMainFrame()) {
                    int code = 0; try { code = e.getErrorCode(); } catch (Throwable ignored) { }
                    Log.i(TAG, "variant=" + VARIANT + " onReceivedError mainFrame code=" + code);
                }
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Log.i(TAG, "variant=" + VARIANT + " onRenderProcessGone crash=" + (d != null && d.didCrash()));
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                Log.i(TAG, "variant=" + VARIANT + " onProgressChanged progress=" + p);
            }
        });
        web.getSettings().setJavaScriptEnabled(true); // 仅为 JS 读回正文标记;HTML 自包含,无网络

        Log.i(TAG, "variant=" + VARIANT + " loadData START +" + (SystemClock.elapsedRealtime() - t0) + "ms");
        web.loadDataWithBaseURL(null, HTML, "text/html", "UTF-8", null);

        scheduleTraceStop(tcHolder[0], VARIANT);

        final Handler h = new Handler(getMainLooper());
        final int[] n = {0};
        h.postDelayed(new Runnable() {
            @Override public void run() {
                int p; boolean shown; int wv;
                try { p = web.getProgress(); shown = web.isShown(); wv = web.getWindowVisibility(); }
                catch (Throwable e) { return; }
                n[0]++;
                Log.i(TAG, "variant=" + VARIANT + " sample n=" + n[0] + " progress=" + p
                        + " shown=" + shown + " windowVis=" + wv
                        + " elapsedMs=" + (SystemClock.elapsedRealtime() - t0));
                if (p < 100 && n[0] < 25) h.postDelayed(this, 1000);
                else Log.i(TAG, "variant=" + VARIANT + " sampler stop n=" + n[0] + " finalProgress=" + p);
            }
        }, 1000);
    }

    /** Diagnostic tracing gate: real FLAG_DEBUGGABLE (own ApplicationInfo) short-circuit FIRST,
     *  then the default-OFF debug.newshadow.wvtrace property. A property name is not a build gate. */
    private static boolean traceEnabled(android.content.Context ctx) {
        try {
            if (ctx == null || (ctx.getApplicationInfo().flags
                    & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        } catch (Throwable e) {
            return false;
        }
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class)
                    .invoke(null, "debug.newshadow.wvtrace", "0");
            return "1".equals(v) || "true".equals(v);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Stop tracing after a bounded 10s window. Async export off the main thread: provider closes the
     *  wrapped stream on completion (AtomicBoolean, no data race); an 8s timeout marks INCONCLUSIVE
     *  (a self-close on ret=false/exception is NOT counted as provider completion). Never uploads. */
    private void scheduleTraceStop(final android.webkit.TracingController tc, final String variant) {
        if (tc == null) return;
        final Handler th = new Handler(getMainLooper());
        final java.io.File out = new java.io.File(getExternalFilesDir(null),
                "wvtrace-" + variant + "-" + Process.myPid() + ".json");
        final java.util.concurrent.atomic.AtomicBoolean providerClosed =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.ExecutorService exec =
                java.util.concurrent.Executors.newSingleThreadExecutor();
        th.postDelayed(new Runnable() { @Override public void run() {
            final java.io.FileOutputStream fos;
            try {
                fos = new java.io.FileOutputStream(out);
            } catch (Throwable e) {
                exec.shutdown();
                Log.w(TAG, "variant=" + variant + " TRACE open FAILED "
                        + e.getClass().getName() + ": " + e.getMessage());
                return;
            }
            try {
                java.io.OutputStream wrap = new java.io.OutputStream() {
                    @Override public void write(int x) throws java.io.IOException { fos.write(x); }
                    @Override public void write(byte[] b, int o, int l) throws java.io.IOException { fos.write(b, o, l); }
                    @Override public void flush() throws java.io.IOException { fos.flush(); }
                    @Override public void close() throws java.io.IOException {
                        fos.close();
                        providerClosed.set(true);
                        exec.shutdown();
                        Log.i(TAG, "variant=" + variant + " TRACE export CLOSE provider-complete len="
                                + out.length() + " path=" + out.getAbsolutePath());
                    }
                };
                boolean ret = tc.stop(wrap, exec);
                Log.i(TAG, "variant=" + variant + " TRACE stop called ret=" + ret + " isTracing=" + tc.isTracing());
                if (!ret) {
                    try { fos.close(); } catch (Throwable ignored) { }
                    exec.shutdown();
                    Log.w(TAG, "variant=" + variant + " TRACE stop ret=false INCONCLUSIVE (no provider export)");
                }
            } catch (Throwable e) {
                try { fos.close(); } catch (Throwable ignored) { }
                exec.shutdown();
                Log.w(TAG, "variant=" + variant + " TRACE stop FAILED "
                        + e.getClass().getName() + ": " + e.getMessage());
                return;
            }
            th.postDelayed(new Runnable() { @Override public void run() {
                if (!providerClosed.get()) {
                    exec.shutdownNow();
                    Log.w(TAG, "variant=" + variant
                            + " TRACE export TIMEOUT INCONCLUSIVE provider-stream-not-closed len=" + out.length());
                }
            }}, 8000);
        }}, 10000);
    }

    /** /proc/self/stat 字段22=starttime(进程启动的 jiffies,真实进程 startTicks)。 */
    private static String readProcStartTicks() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/stat"))) {
            String line = r.readLine();
            if (line == null) return "?";
            int rp = line.lastIndexOf(')');
            if (rp < 0) return "?";
            String[] post = line.substring(rp + 1).trim().split("\\s+");
            // post[0]=state(field3);starttime=field22 => post[19]
            return post.length > 19 ? post[19] : "?";
        } catch (Throwable e) {
            return "err:" + e.getClass().getSimpleName();
        }
    }

    /** /proc/self/status 的 Seccomp 字段:0=disabled 1=strict 2=filter。用于确认是否装了 Layer S。 */
    private static String readSeccomp() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("Seccomp:")) return line.substring(8).trim();
            }
            return "absent";
        } catch (Throwable e) {
            return "err:" + e.getClass().getSimpleName();
        }
    }
}
