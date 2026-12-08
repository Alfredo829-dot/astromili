package com.alfredo.astromili.core;

/**
 * Apilado de cuadros reales. Sin IA: solo promedios, recorte sigma y máximo.
 * RGB intercalado float 0..255, tamaño w*h*3.
 */
public final class Stacker {
    public enum Mode { MEAN, SIGMA, MAX }

    public final int w, h, n;
    public final Mode mode;
    private final float[] acc;      // suma (MEAN/SIGMA) o máximo (MAX)
    private final short[] cnt;      // muestras aceptadas por pixel
    private final float[] mean, m2; // Welford de luminancia (SIGMA)
    private final float kappa;
    private int frames;
    public long rejectedSamples;

    public Stacker(int w, int h, Mode mode) { this(w, h, mode, 3.0f); }

    public Stacker(int w, int h, Mode mode, float kappa) {
        this.w = w; this.h = h; this.n = w * h; this.mode = mode; this.kappa = kappa;
        acc = new float[n * 3];
        cnt = new short[n];
        if (mode == Mode.SIGMA) { mean = new float[n]; m2 = new float[n]; } else { mean = null; m2 = null; }
    }

    public int frames() { return frames; }

    /** Agrega un cuadro. t = transformación cuadro→referencia (null o identidad = sin mover). */
    public void add(float[] rgb, Transform t) {
        frames++;
        boolean ident = t == null || t.isIdentity();
        float[] px = new float[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (ident) {
                    int j = i * 3; px[0] = rgb[j]; px[1] = rgb[j + 1]; px[2] = rgb[j + 2];
                } else {
                    double sx = t.ix(x, y), sy = t.iy(x, y);
                    if (!sample(rgb, sx, sy, px)) continue; // fuera del cuadro
                }
                accumulate(i, px);
            }
        }
    }

    private void accumulate(int i, float[] p) {
        int j = i * 3;
        switch (mode) {
            case MAX:
                if (p[0] > acc[j]) acc[j] = p[0];
                if (p[1] > acc[j + 1]) acc[j + 1] = p[1];
                if (p[2] > acc[j + 2]) acc[j + 2] = p[2];
                if (cnt[i] < Short.MAX_VALUE) cnt[i]++;
                break;
            case MEAN:
                acc[j] += p[0]; acc[j + 1] += p[1]; acc[j + 2] += p[2];
                if (cnt[i] < Short.MAX_VALUE) cnt[i]++;
                break;
            case SIGMA: {
                float l = 0.299f * p[0] + 0.587f * p[1] + 0.114f * p[2];
                int c = cnt[i];
                if (c >= 4) {
                    float sd = (float) Math.sqrt(m2[i] / (c - 1));
                    if (Math.abs(l - mean[i]) > kappa * sd + 3f) { rejectedSamples++; return; }
                }
                c++;
                float d = l - mean[i];
                mean[i] += d / c;
                m2[i] += d * (l - mean[i]);
                acc[j] += p[0]; acc[j + 1] += p[1]; acc[j + 2] += p[2];
                cnt[i] = (short) Math.min(c, Short.MAX_VALUE);
                break;
            }
        }
    }

    /** Muestreo bilineal. */
    private boolean sample(float[] rgb, double sx, double sy, float[] out) {
        if (sx < 0 || sy < 0 || sx > w - 1 || sy > h - 1) return false;
        int x0 = (int) sx, y0 = (int) sy;
        int x1 = Math.min(x0 + 1, w - 1), y1 = Math.min(y0 + 1, h - 1);
        float fx = (float) (sx - x0), fy = (float) (sy - y0);
        int a = (y0 * w + x0) * 3, b = (y0 * w + x1) * 3, c = (y1 * w + x0) * 3, d = (y1 * w + x1) * 3;
        for (int k = 0; k < 3; k++) {
            float top = rgb[a + k] + (rgb[b + k] - rgb[a + k]) * fx;
            float bot = rgb[c + k] + (rgb[d + k] - rgb[c + k]) * fx;
            out[k] = top + (bot - top) * fy;
        }
        return true;
    }

    /** Resultado final (RGB float). Pixeles sin muestras quedan en 0. */
    public float[] result() {
        float[] out = new float[n * 3];
        for (int i = 0; i < n; i++) {
            int c = cnt[i], j = i * 3;
            if (c == 0) continue;
            if (mode == Mode.MAX) { out[j] = acc[j]; out[j + 1] = acc[j + 1]; out[j + 2] = acc[j + 2]; }
            else { float inv = 1f / c; out[j] = acc[j] * inv; out[j + 1] = acc[j + 1] * inv; out[j + 2] = acc[j + 2] * inv; }
        }
        return out;
    }

    public int count(int x, int y) { return cnt[y * w + x]; }
}
