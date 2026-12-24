package com.vitabot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Path;
import android.hardware.HardwareBuffer;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class BotService extends AccessibilityService {
    public static volatile boolean running = false;
    public static volatile String status = "ожидание";
    private static final StringBuilder LOG = new StringBuilder();
    private static final int CAP = 4;          // ячеек на полке
    private static final double SAD = 20;      // порог похожести рисунков
    private boolean sawTwoInTray = false;      // видели 2 одинаковых на полке => матч=3
    private long lastShuffle = 0;

    public static String logTail() {
        String s = LOG.toString();
        String[] p = s.split("\n");
        StringBuilder r = new StringBuilder();
        for (int i = Math.max(0, p.length - 18); i < p.length; i++) r.append(p[i]).append('\n');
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
        Thread worker = new Thread(() -> {
            while (true) {
                try {
                    if (!running) { Thread.sleep(400); continue; }
                    step();
                    Thread.sleep(1200);
                } catch (Throwable t) {
                    log("ошибка: " + t);
                    try { Thread.sleep(1500); } catch (Exception ignored) { }
                }
            }
        });
        worker.start();
    }

    private Bitmap shot() throws Exception {
        final Bitmap[] out = new Bitmap[1];
        final CountDownLatch latch = new CountDownLatch(1);
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            public void onSuccess(ScreenshotResult r) {
                HardwareBuffer hb = r.getHardwareBuffer();
                Bitmap hard = Bitmap.wrapHardwareBuffer(hb, ColorSpace.get(ColorSpace.Named.SRGB));
                out[0] = hard.copy(Bitmap.Config.ARGB_8888, false);
                hb.close();
                latch.countDown();
            }
            public void onFailure(int code) { latch.countDown(); }
        });
        latch.await(4, TimeUnit.SECONDS);
        return out[0];
    }

    private void tap(double fx, double fy, int w, int h) {
        Path p = new Path();
        p.moveTo((float) (fx * w), (float) (fy * h));
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null);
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
        double d = 0;
        for (int i = 0; i < 100; i++) d += Math.abs(a[i] - b[i]);
        return d / 100;
    }

    private static class Tile { double cx, cy, x0, y0, bw, bh; double[] s; }

    private void step() throws Exception {
        Bitmap im = shot();
        if (im == null) { log("скриншот недоступен"); return; }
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
            int sp = 0; stack[sp++] = i; seen[i] = true;
            int minx = w, maxx = 0, miny = h, maxy = 0, area = 0;
            while (sp > 0) {
                int p = stack[--sp], px = p % w, py = p / w;
                area++;
                if (px < minx) minx = px; if (px > maxx) maxx = px;
                if (py < miny) miny = py; if (py > maxy) maxy = py;
                if (px > 0 && mask[p - 1] && !seen[p - 1]) { seen[p - 1] = true; stack[sp++] = p - 1; }
                if (px < w - 1 && mask[p + 1] && !seen[p + 1]) { seen[p + 1] = true; stack[sp++] = p + 1; }
                if (py > 0 && mask[p - w] && !seen[p - w]) { seen[p - w] = true; stack[sp++] = p - w; }
                if (py < h - 1 && mask[p + w] && !seen[p + w]) { seen[p + w] = true; stack[sp++] = p + w; }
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
        if (tiles.isEmpty()) { log("поле пусто или не вижу плиток"); running = false; return; }
        ArrayList<double[]> tray = new ArrayList<>();
        for (int i = 0; i < CAP; i++) {
            double sx = W * (0.27 + 0.115 * i), sw = W * 0.115;
            double sy = H * 0.115, sh = H * 0.05;
            int wn = 0, n = 0;
            for (int y = (int) sy; y < sy + sh; y += 4)
                for (int x = (int) sx; x < sx + sw; x += 4) { n++; if (white(im.getPixel(x, y))) wn++; }
            if (wn > n * 0.25) tray.add(sig(im, sx, sy, sw, sh));
        }
        int occ = tray.size();
        int[] trayCount = new int[tiles.size()];
        for (int t = 0; t < tiles.size(); t++)
            for (double[] s : tray) if (dist(tiles.get(t).s, s) < SAD) trayCount[t]++;
        for (int i = 0; i < tray.size(); i++)
            for (int j = i + 1; j < tray.size(); j++)
                if (dist(tray.get(i), tray.get(j)) < SAD) sawTwoInTray = true;
        int best = -1, bestScore = -1;
        for (int t = 0; t < tiles.size(); t++) {
            int score = -1;
            if (trayCount[t] >= 2) score = 100;
            else if (trayCount[t] == 1) score = (occ <= CAP - 2 || !sawTwoInTray) ? 80 : -1;
            else {
                int twins = 0;
                for (int u = 0; u < tiles.size(); u++)
                    if (u != t && dist(tiles.get(t).s, tiles.get(u).s) < SAD) twins++;
                if (occ <= CAP - 2) score = twins >= 1 ? 50 : 10;
            }
            if (score > bestScore) { bestScore = score; best = t; }
        }
        if (best < 0 || bestScore < 0) {
            if (System.currentTimeMillis() - lastShuffle > 15000) {
                lastShuffle = System.currentTimeMillis();
                log("тупик: жму перемешивание");
                tap(0.25, 0.931, W, H);
            } else log("тупик: жду");
            return;
        }
        Tile t = tiles.get(best);
        log("ход: плитка @ " + (int) t.cx + "," + (int) t.cy + " полка=" + occ);
        tap(t.cx / W, t.cy / H, W, H);
        Thread.sleep(700);
        Bitmap after = shot();
        if (after != null) {
            int occ2 = 0;
            for (int i = 0; i < CAP; i++) {
                double sx = W * (0.27 + 0.115 * i), sw = W * 0.115;
                double sy = H * 0.115, sh = H * 0.05;
                int wn = 0, n = 0;
                for (int y = (int) sy; y < sy + sh; y += 4)
                    for (int x = (int) sx; x < sx + sw; x += 4) { n++; if (white(after.getPixel(x, y))) wn++; }
                if (wn > n * 0.25) occ2++;
            }
            if (occ2 >= CAP && occ2 >= occ) {
                log("полка забита: отмена хода");
                tap(0.755, 0.931, W, H);
                sawTwoInTray = true;
            }
        }
    }
}
