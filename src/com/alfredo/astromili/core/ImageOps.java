package com.alfredo.astromili.core;

/** Operaciones clásicas sobre RGB float intercalado (0..255). Sin IA. */
public final class ImageOps {
    private ImageOps() {}

    /** YUV_420_888 (rango completo JFIF) → RGB float. Permite reducir por factor entero 'sub'. */
    public static void yuvToRgb(byte[] y, int yRow, byte[] u, byte[] v, int uvRow, int uvPix,
                                int srcW, int srcH, int sub, float[] out) {
        int w = srcW / sub, h = srcH / sub;
        for (int oy = 0; oy < h; oy++) {
            int sy = oy * sub;
            for (int ox = 0; ox < w; ox++) {
                int sx = ox * sub;
                float Y;
                if (sub == 1) Y = y[sy * yRow + sx] & 0xff;
                else {
                    int s = 0;
                    for (int a = 0; a < sub; a++) for (int b = 0; b < sub; b++) s += y[(sy + a) * yRow + sx + b] & 0xff;
                    Y = s / (float) (sub * sub);
                }
                int ui = (sy >> 1) * uvRow + (sx >> 1) * uvPix;
                float U = (u[ui] & 0xff) - 128f, V = (v[ui] & 0xff) - 128f;
                int j = (oy * w + ox) * 3;
                out[j] = clamp(Y + 1.402f * V);
                out[j + 1] = clamp(Y - 0.344136f * U - 0.714136f * V);
                out[j + 2] = clamp(Y + 1.772f * U);
            }
        }
    }

    static float clamp(float v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    /** Resta cuadro oscuro (dark frame). */
    public static void subtractDark(float[] rgb, float[] dark) {
        for (int i = 0; i < rgb.length; i++) { float v = rgb[i] - dark[i]; rgb[i] = v < 0 ? 0 : v; }
    }

    /**
     * Quita pixeles calientes: si un pixel es mucho más brillante que TODOS sus 8 vecinos
     * (las estrellas reales ocupan varios pixeles), se reemplaza por el promedio de sus vecinos.
     * Devuelve cuántos se corrigieron.
     */
    public static int removeHotPixels(float[] rgb, int w, int h, float threshold) {
        int fixed = 0;
        float[] lum = StarAligner.luminance(rgb, w * h);
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float v = lum[i], mx = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    float o = lum[i + dy * w + dx]; if (o > mx) mx = o;
                }
                if (v - mx > threshold) {
                    for (int k = 0; k < 3; k++) {
                        float s = 0;
                        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                            if (dx == 0 && dy == 0) continue;
                            s += rgb[(i + dy * w + dx) * 3 + k];
                        }
                        rgb[i * 3 + k] = s / 8f;
                    }
                    lum[i] = mx; fixed++;
                }
            }
        }
        return fixed;
    }

    /** Percentil de luminancia (0..1) con histograma. */
    public static float percentile(float[] rgb, int ch, float p) {
        int[] hist = new int[4096]; int n = rgb.length / 3;
        for (int i = 0; i < n; i++) {
            float v = ch < 0 ? 0.299f * rgb[i * 3] + 0.587f * rgb[i * 3 + 1] + 0.114f * rgb[i * 3 + 2] : rgb[i * 3 + ch];
            int b = (int) (v * 16f); if (b < 0) b = 0; if (b > 4095) b = 4095; hist[b]++;
        }
        long target = (long) (p * n), s = 0;
        for (int b = 0; b < 4096; b++) { s += hist[b]; if (s >= target) return b / 16f; }
        return 255f;
    }

    /**
     * Revelado final, clásico: resta el fondo del cielo por canal (balance neutro),
     * niveles, estiramiento suave (curva tipo asinh) y, opcional, suavizado leve del ruido.
     * Devuelve ARGB.
     */
    public static int[] develop(float[] rgb, int w, int h, boolean sky, boolean denoise) {
        return develop(rgb, w, h, sky ? 0.20f : 0.01f, sky ? 6f : 2f, denoise);
    }

    public static int[] develop(float[] rgb, int w, int h, float blackP, float stretch, boolean denoise) {
        boolean sky = blackP > 0.05f;
        int n = w * h;
        float[] src = rgb;
        if (denoise) src = boxDenoise(rgb, w, h, 0.35f);
        float[] black = new float[3];
        for (int k = 0; k < 3; k++) black[k] = percentile(src, k, blackP) * (sky ? 0.92f : 1f);
        float top = percentile(src, -1, 0.9995f);
        for (int k = 0; k < 3; k++) if (black[k] > 0.6f * top) black[k] = 0.6f * top; // escena muy clara: no la vuelvas negra
        float white = top - (black[0] + black[1] + black[2]) / 3f;
        if (white < 8f) white = 8f;
        // estiramiento adaptativo: el fondo (mediana) queda ≈ 0.2; si la escena ya es clara casi no se estira
        if (stretch > 0) {
            float med = (percentile(src, -1, 0.5f) - (black[0] + black[1] + black[2]) / 3f) / white;
            stretch = adaptiveStretch(Math.max(0f, med), 0.2f, stretch);
        }
        float norm = stretch > 0 ? (float) asinh(stretch) : 1f;
        int[] out = new int[n]; int[] c = new int[3];
        for (int i = 0; i < n; i++) {
            int j = i * 3;
            for (int k = 0; k < 3; k++) {
                float v = (src[j + k] - black[k]) / white;
                if (v < 0) v = 0;
                if (stretch > 0) v = (float) (asinh(v * stretch) / norm);
                if (v > 1) v = 1;
                c[k] = (int) (v * 255f + 0.5f);
            }
            out[i] = 0xff000000 | (c[0] << 16) | (c[1] << 8) | c[2];
        }
        return out;
    }

    /** Busca s en (0, max] tal que asinh(s*m)/asinh(s) ≈ target. */
    public static float adaptiveStretch(float m, float target, float max) {
        if (m <= 0f) return max;
        if (m >= target) return 0.01f;
        double lo = 0.01, hi = max;
        if (asinh(hi * m) / asinh(hi) <= target) return max;
        for (int i = 0; i < 40; i++) { double mid = (lo + hi) / 2; if (asinh(mid * m) / asinh(mid) < target) lo = mid; else hi = mid; }
        return (float) ((lo + hi) / 2);
    }

    public static double asinhPub(double x) { return asinh(x); }
    static double asinh(double x) { return Math.log(x + Math.sqrt(x * x + 1)); }

    /** Suavizado 3x3 mezclado (reduce ruido de grano sin inventar nada). */
    public static float[] boxDenoise(float[] rgb, int w, int h, float amount) {
        float[] out = rgb.clone();
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = (y * w + x) * 3;
            for (int k = 0; k < 3; k++) {
                float s = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) s += rgb[((y + dy) * w + x + dx) * 3 + k];
                out[i + k] = rgb[i + k] * (1 - amount) + (s / 9f) * amount;
            }
        }
        return out;
    }

    /** Rota ARGB 0/90/180/270 grados en sentido horario. */
    public static int[] rotate(int[] px, int w, int h, int deg, int[] outWH) {
        deg = ((deg % 360) + 360) % 360;
        if (deg == 0) { outWH[0] = w; outWH[1] = h; return px; }
        int nw = (deg == 180) ? w : h, nh = (deg == 180) ? h : w;
        int[] o = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int nx, ny;
            if (deg == 90) { nx = h - 1 - y; ny = x; }
            else if (deg == 180) { nx = w - 1 - x; ny = h - 1 - y; }
            else { nx = y; ny = w - 1 - x; }
            o[ny * nw + nx] = px[y * w + x];
        }
        outWH[0] = nw; outWH[1] = nh; return o;
    }
}
