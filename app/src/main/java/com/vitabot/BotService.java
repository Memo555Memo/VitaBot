package com.vitabot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import java.nio.ByteBuffer;
import java.util.ArrayList;

public class BotService extends AccessibilityService {
    public static volatile boolean running = false;
    public static volatile String status = "ожидание";
    public static int resCode = -1;
    public static Intent data;
    private static final StringBuilder LOG = new StringBuilder();
    private static final int CAP = 4;
    private static final double SAD = 22;
    private static final Object LOCK = new Object();
    private static volatile Bitmap lastFrame;
    private MediaProjection mp;
    private VirtualDisplay vd;
    private ImageReader reader;
    private boolean projReady = false;
    private boolean asked = false;
    private int dispW, dispH, dispDpi;
    private boolean sawTwoInTray = false;
    private long lastShuffle = 0;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    public BotService() {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            LOG.append("ПАДЕНИЕ ПОТОКА: ").append(Log.getStackTraceString(e)).append('\n');
            status = "ПАДЕНИЕ ПОТОКА: " + e;
        });
    }

    public static String logTail() {
        String s = LOG.toString();
        String[] p = s.split("\n");
        StringBuilder r = new StringBuilder();
        for (int i = Math.max(0, p.length - 24); i < p.length; i++) r.append(p[i]).append('\n');
        return r.toString();
    }
    private static void log(String s) {
        LOG.append(s).append('\n');
        if (LOG.length() > 20000) LOG.delete(0, LOG.length() - 20000);
        status = s;
    }
    public void onAccessibilityEvent(AccessibilityEvent e) { }
    public void onInterrupt() { }

    public void onServiceConnected() {
        log("onServiceConnected вызван");
        prefs = getSharedPreferences("vita", Context.MODE_PRIVATE);
        resCode = prefs.getInt("resCode", -1);
        log("resCode из памяти: " + resCode);
        try {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            dispW = dm.widthPixels; dispH = dm.heightPixels; dispDpi = dm.densityDpi;
            log("экран: " + dispW + "x" + dispH + " api=" + Build.VERSION.SDK_INT);
            new Thread(() -> {
                while (true) {
                    try {
                        if (!running) { Thread.sleep(300); continue; }
                        if (!projReady) {
                            if (resCode != -1) { 
                                final int c = resCode;
                                main.post(() -> buildProjection(c, null)); 
                            }
                            else if (!asked) { asked = true; log("жду разрешения: нажми Старт и «Начать сейчас»"); }
                            Thread.sleep(500); continue;
                        }
                        Bitmap im;
                        synchronized (LOCK) { im = lastFrame; }
                        if (im == null) { log("нет кадра"); Thread.sleep(300); continue; }
                        step(im.copy(Bitmap.Config.ARGB_8888, false));
                        Thread.sleep(450);
                    } catch (Throwable t) { log("ошибка потока: " + Log.getStackTraceString(t));
                        try { Thread.sleep(800); } catch (Exception ignored) { } }
                }
            }, "botloop").start();
            log("поток запущен");
        } catch (Throwable t) {
            log("ПАДЕНИЕ ПРИ СТАРТЕ: " + Log.getStackTraceString(t));
        }
    }

    private void buildProjection(int code, Intent d) {
        try {
            log("строю проекцию...");
            notif();
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(1, notifObj(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(1, notifObj());
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            mp = m.getMediaProjection(code, d);
            reader = ImageReader.newInstance(dispW, dispH, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage();
                if (img != null) {
                    try { Bitmap b = toBitmap(img); synchronized (LOCK) { lastFrame = b; } }
                    catch (Throwable t) { }
                    img.close();
                }
            }, main);
            vd = mp.createVirtualDisplay("cap", dispW, dispH, dispDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
            projReady = true;
            log("глаза включены: " + dispW + "x" + dispH);
        } catch (Throwable t) { log("ПАДЕНИЕ ПРОЕКЦИИ: " + Log.getStackTraceString(t)); }
    }

    private Notification notifObj() {
        return new Notification.Builder(this, "vitabot")
            .setContentTitle("VitaBot").setContentText("Бот играет")
            .setSmallIcon(android.R.drawable.ic_menu_camera).build();
    }
    private void notif() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("vitabot", "VitaBot", NotificationManager.IMPORTANCE_LOW));
    }

    private static Bitmap toBitmap(Image image) {
        int w = image.getWidth(), h = image.getHeight();
        Image.Plane pl = image.getPlanes()[0];
        ByteBuffer buf = pl.getBuffer();
        int ps = pl.getPixelStride(), rs = pl.getRowStride(), lim = buf.limit();
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            int base = y * rs;
            for (int x = 0; x < w; x++) {
                int i = base + x * ps;
                if (i + 3 >= lim) { row[x] = 0; continue; }
                int r = buf.get(i) & 255, g = buf.get(i + 1) & 255, b = buf.get(i + 2) & 255, a = buf.get(i + 3) & 255;
                row[x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
            bmp.setPixels(row, 0, w, 0, y, w, 1);
        }
        return bmp;
    }

    private void tap(double fx, double fy) {
        Path p = new Path();
        p.moveTo((float) (fx * dispW), (float) (fy * dispH));
        dispatchGesture(new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p, 0, 50)).build(), null, null);
    }
    private static boolean white(int c) {
        return ((c >> 16) & 255) > 195 && ((c >> 8) & 255) > 195 && (c & 255) > 195;
    }
    private static double[] sig(Bitmap im, double x0, double y0, double bw, double bh) {
        double[] v = new double[100];
        int W = im.getWidth(), H = im.getHeight();
        for (int j = 0; j < 10; j++) for (int i = 0; i < 10; i++) {
            int x = (int) Math.min(W - 1, x0 + bw * (0.25 + 0.5 * i / 9.0));
            int y = (int) Math.min(H - 1, y0 + bh * (0.25 + 0.5 * j / 9.0));
            int c = im.getPixel(x, y);
            v[j * 10 + i] = (((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255)) / 3.0;
        }
        return v;
    }
    private static double dist(double[] a, double[] b) {
        double d = 0; for (int i = 0; i < 100; i++) d += Math.abs(a[i] - b[i]); return d / 100;
    }
    private static class Tile { double cx, cy, x0, y0, bw, bh; double[] s; }

    private void step(Bitmap im) {
        int W = im.getWidth(), H = im.getHeight();
        double k = 0.25;
        Bitmap sm = Bitmap.createScaledBitmap(im, (int) (W * k), (int) (H * k), true);
        int w = sm.getWidth(), h = sm.getHeight();
        boolean[] mask = new boolean[w * h];
        for (int y = (int) (h * 0.22); y < h * 0.83; y++)
            for (int x = (int) (w * 0.03); x < w * 0.97; x++)
                mask[y * w + x] = white(sm.getPixel(x, y));
        boolean[] seen = new boolean[w * h];
        double tw = 0.146 * W * k, th = tw * 1.23;
        ArrayList<Tile> tiles = new ArrayList<>();
        int[] stack = new int[w * h];
        for (int i = 0; i < w * h; i++) {
            if (!mask[i] || seen[i]) continue;
            int sp = 0; stack[sp++] = i; seen[i] = 1;
            int minx = w, maxx = 0, miny = h, maxy = 0, area = 0;
            while (sp > 0) {
                int p = stack[--sp], px = p % w, py = p / w; area++;
                if (px < minx) minx = px; if (px > maxx) maxx = px;
                if (py < miny) miny = py; if (py > maxy) maxy = py;
                if (px > 0 && mask[p - 1] && !seen[p - 1]) { seen[p - 1] = 1; stack[sp++] = p - 1; }
                if (px < w - 1 && mask[p + 1] && !seen[p + 1]) { seen[p + 1] = 1; stack[sp++] = p + 1; }
                if (py > 0 && mask[p - w] && !seen[p - w]) { seen[p - w] = 1; stack[sp++] = p - w; }
                if (py < h - 1 && mask[p + w] && !seen[p + w]) { seen[p + w] = 1; stack[sp++] = p + w; }
            }
            double bw = maxx - minx + 1, bh = maxy - miny + 1;
            if (bw > tw * 0.7 && bw < tw * 1.25 && bh > th * 0.7 && bh < th * 1.25 && area > tw * th * 0.45) {
                Tile t = new Tile();
                t.x0 = minx / k; t.y0 = miny / k; t.bw = bw / k; t.bh = bh / k;
                t.cx = t.x0 + t.bw / 2; t.cy = t.y0 + t.bh / 2;
                t.s = sig(im, t.x0, t.y0, t.bw, t.bh);
                tiles.add(t);
            }
        }
        if (tiles.isEmpty()) { log("кадр есть, плиток не вижу"); return; }
        ArrayList<double[]> tray = new ArrayList<>();
        for (int i = 0; i < CAP; i++) {
            double sx = W * (0.27 + 0.115 * i), sw = W * 0.115, sy = H * 0.115, sh = H * 0.05;
            int wn = 0, n = 0;
            for (int y = (int) sy; y < sy + sh; y += 4)
                for (int x = (int) sx; x < sx + sw; x += 4) { n++; if (white(im.getPixel(x, y))) wn++; }
            if (wn > n * 0.25) tray.add(sig(im, sx, sy, sw, sh));
        }
        int occ = tray.size();
        int[] tc = new int[tiles.size()];
        for (int t = 0; t < tiles.size(); t++)
            for (double[] s : tray) if (dist(tiles.get(t).s, s) < SAD) tc[t]++;
        for (int i = 0; i < tray.size(); i++)
            for (int j = i + 1; j < tray.size(); j++)
                if (dist(tray.get(i), tray.get(j)) < SAD) sawTwoInTray = true;
        int best = -1, bs = -1;
        for (int t = 0; t < tiles.size(); t++) {
            int sc = -1;
            if (tc[t] >= 2) sc = 100;
            else if (tc[t] == 1) sc = (occ <= CAP - 2 || !sawTwoInTray) ? 80 : -1;
            else { int tw2 = 0;
                for (int u = 0; u < tiles.size(); u++) if (u != t && dist(tiles.get(t).s, tiles.get(u).s) < SAD) tw2++;
                if (occ <= CAP - 2) sc = tw2 >= 1 ? 50 : 10; }
            if (sc > bs) { bs = sc; best = t; }
        }
        if (best < 0 || bs < 0) {
            if (System.currentTimeMillis() - lastShuffle > 12000) {
                lastShuffle = System.currentTimeMillis(); log("тупик: перемешивание"); tap(0.25, 0.931);
            } else log("тупик: жду");
            return;
        }
        Tile t = tiles.get(best);
        log("ход @ " + (int) t.cx + "," + (int) t.cy + " полка=" + occ);
        tap(t.cx / W, t.cy / H);
        try { Thread.sleep(500); } catch (Exception ignored) { }
        Bitmap after; synchronized (LOCK) { after = lastFrame; }
        if (after != null) {
            int occ2 = 0;
            for (int i = 0; i < CAP; i++) {
                double sx = W * (0.27 + 0.115 * i), sw = W * 0.115, sy = H * 0.115, sh = H * 0.05;
                int wn = 0, n = 0;
                for (int y = (int) sy; y < sy + sh; y += 4)
                    for (int x = (int) sx; x < sx + sw; x += 4) { n++; if (white(after.getPixel(x, y))) wn++; }
                if (wn > n * 0.25) occ2++;
            }
            if (occ2 >= CAP && occ2 >= occ) { log("полка забита: отмена"); tap(0.755, 0.931); sawTwoInTray = true; }
        }
    }
}
