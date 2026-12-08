package com.alfredo.astromili.core;

/** Modo "Foto normal": pasos clásicos (1,2,4,5). El paso 3 (IA) está en Upscaler. */
public final class PhotoOps {
    private PhotoOps() {}

    // ---------- 1) Limpia: fusión de ráfaga + reducción de ruido ----------

    /** Traslación entera (dx,dy) que lleva 'cur' a 'ref' por búsqueda gruesa→fina (SAD sobre luminancia). */
    public static int[] estimateShift(float[] refL, float[] curL, int w, int h, int maxShift) {
        int s = 4; int sw = w / s, sh = h / s;
        float[] rs = down(refL, w, h, s), cs = down(curL, w, h, s);
        int r = Math.max(1, maxShift / s);
        int[] best = search(rs, cs, sw, sh, 0, 0, r, 2);
        return search(refL, curL, w, h, best[0] * s, best[1] * s, s + 1, 4);
    }

    private static float[] down(float[] l, int w, int h, int s) {
        int sw = w / s, sh = h / s; float[] o = new float[sw * sh];
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) {
            float a = 0; for (int j = 0; j < s; j++) for (int i = 0; i < s; i++) a += l[(y * s + j) * w + x * s + i];
            o[y * sw + x] = a / (s * s);
        }
        return o;
    }

    private static int[] search(float[] ref, float[] cur, int w, int h, int cx, int cy, int r, int step) {
        double bestE = Double.MAX_VALUE; int bx = cx, by = cy;
        int m = Math.abs(cx) + Math.abs(cy) + r + 2;
        for (int dy = cy - r; dy <= cy + r; dy++) for (int dx = cx - r; dx <= cx + r; dx++) {
            double e = 0; int c = 0;
            for (int y = m; y < h - m; y += step) for (int x = m; x < w - m; x += step) {
                int sx = x - dx, sy = y - dy; // cur(x-dx) ~ ref(x)
                e += Math.abs(ref[y * w + x] - cur[sy * w + sx]); c++;
            }
            if (c > 0) e /= c;
            if (e < bestE) { bestE = e; bx = dx; by = dy; }
        }
        return new int[]{bx, by};
    }

    /**
     * Fusión robusta: promedio de cuadros alineados, pero un pixel solo se suma si se parece
     * a la referencia (evita fantasmas de cosas que se movieron).
     */
    public static float[] mergeBurst(float[][] frames, int w, int h, float ghostThr) {
        int n = w * h; float[] ref = frames[0];
        float[] refL = StarAligner.luminance(ref, n);
        float[] acc = ref.clone(); float[] cnt = new float[n];
        java.util.Arrays.fill(cnt, 1f);
        for (int f = 1; f < frames.length; f++) {
            float[] cur = frames[f];
            int[] d = estimateShift(refL, StarAligner.luminance(cur, n), w, h, 48);
            for (int y = 0; y < h; y++) {
                int sy = y - d[1]; if (sy < 0 || sy >= h) continue;
                for (int x = 0; x < w; x++) {
                    int sx = x - d[0]; if (sx < 0 || sx >= w) continue;
                    int i = y * w + x, j = (sy * w + sx) * 3;
                    float l = 0.299f * cur[j] + 0.587f * cur[j + 1] + 0.114f * cur[j + 2];
                    float diff = Math.abs(l - refL[i]);
                    if (diff > ghostThr) continue;
                    float wgt = 1f - diff / ghostThr * 0.5f;
                    acc[i * 3] += cur[j] * wgt; acc[i * 3 + 1] += cur[j + 1] * wgt; acc[i * 3 + 2] += cur[j + 2] * wgt;
                    cnt[i] += wgt;
                }
            }
        }
        for (int i = 0; i < n; i++) { float inv = 1f / cnt[i]; acc[i * 3] *= inv; acc[i * 3 + 1] *= inv; acc[i * 3 + 2] *= inv; }
        return acc;
    }

    /** Suavizado que respeta bordes (bilateral 5x5 simplificado). */
    public static float[] edgeDenoise(float[] rgb, int w, int h, float sigmaR) {
        float[] out = rgb.clone(); float inv2 = 1f / (2 * sigmaR * sigmaR);
        float[] lum = StarAligner.luminance(rgb, w * h);
        for (int y = 2; y < h - 2; y++) for (int x = 2; x < w - 2; x++) {
            int i = y * w + x; float l0 = lum[i];
            float sr = 0, sg = 0, sb = 0, sw = 0;
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
                int k = i + dy * w + dx; float d = lum[k] - l0;
                float wgt = (float) Math.exp(-d * d * inv2) * ((dx == 0 && dy == 0) ? 1f : (Math.abs(dx) + Math.abs(dy) <= 2 ? 0.8f : 0.5f));
                sr += rgb[k * 3] * wgt; sg += rgb[k * 3 + 1] * wgt; sb += rgb[k * 3 + 2] * wgt; sw += wgt;
            }
            out[i * 3] = sr / sw; out[i * 3 + 1] = sg / sw; out[i * 3 + 2] = sb / sw;
        }
        return out;
    }

    // ---------- 2) Recupera luz: mapeo de tonos local ----------

    /** Caja de desenfoque rápida con imagen integral. */
    public static float[] boxBlur(float[] l, int w, int h, int r) {
        double[] ii = new double[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) { double row = 0; for (int x = 0; x < w; x++) { row += l[y * w + x]; ii[(y + 1) * (w + 1) + x + 1] = ii[y * (w + 1) + x + 1] + row; } }
        float[] o = new float[w * h];
        for (int y = 0; y < h; y++) { int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) { int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                double s = ii[y1 * (w + 1) + x1] - ii[y0 * (w + 1) + x1] - ii[y1 * (w + 1) + x0] + ii[y0 * (w + 1) + x0];
                o[y * w + x] = (float) (s / ((x1 - x0) * (y1 - y0))); } }
        return o;
    }

    /** Levanta sombras y baja altas luces usando la luz local (base) y conserva el detalle. */
    public static void recoverLight(float[] rgb, int w, int h, float strength) {
        int n = w * h; float[] lum = StarAligner.luminance(rgb, n);
        float[] lg = new float[n];
        for (int i = 0; i < n; i++) lg[i] = (float) Math.log(lum[i] + 1f);
        int r = Math.max(4, Math.max(w, h) / 40);
        // base = mezcla de dos escalas para menos halos
        float[] b1 = boxBlur(lg, w, h, r), b2 = boxBlur(lg, w, h, r * 3);
        float mid = (float) Math.log(118f);
        float comp = 1f - 0.45f * strength;
        for (int i = 0; i < n; i++) {
            float base = 0.6f * b1[i] + 0.4f * b2[i];
            float detail = lg[i] - base;
            float nb = mid + (base - mid) * comp;
            float nl = (float) Math.exp(nb + detail * (1f + 0.15f * strength)) - 1f;
            float ratio = (nl + 0.5f) / (lum[i] + 0.5f);
            if (ratio > 4f) ratio = 4f;
            for (int k = 0; k < 3; k++) { float v = rgb[i * 3 + k] * ratio; rgb[i * 3 + k] = v > 255 ? 255 : v; }
        }
    }

    // ---------- 4) Afila solo donde debe ----------

    /**
     * Enfoque con máscara de bordes: solo afila donde hay detalle (zonas planas como cielo o piel
     * casi no se tocan) y limita el resultado al mínimo/máximo local para no hacer halos.
     */
    public static int sharpenMasked(int[] argb, int w, int h, float amount) {
        int n = w * h; float[] l = new float[n];
        for (int i = 0; i < n; i++) { int c = argb[i]; l[i] = 0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255); }
        float[] bl = boxBlur(l, w, h, 1);
        int touched = 0;
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            float gx = bl[i + 1] - bl[i - 1], gy = bl[i + w] - bl[i - w];
            float g = (float) Math.sqrt(gx * gx + gy * gy);
            float mask = smooth(6f, 22f, g); // 0 en zonas planas
            if (mask <= 0f) continue;
            float lo = 255, hi = 0;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) { float v = l[i + dy * w + dx]; if (v < lo) lo = v; if (v > hi) hi = v; }
            float nl = l[i] + (l[i] - bl[i]) * amount * mask;
            if (nl < lo) nl = lo; if (nl > hi) nl = hi; // sin halos
            float d = nl - l[i];
            if (d == 0) continue;
            int c = argb[i];
            int r = cl((int) (((c >> 16) & 255) + d)), gg = cl((int) (((c >> 8) & 255) + d)), b = cl((int) ((c & 255) + d));
            argb[i] = 0xff000000 | (r << 16) | (gg << 8) | b; touched++;
        }
        return touched;
    }

    static float smooth(float a, float b, float x) { if (x <= a) return 0; if (x >= b) return 1; float t = (x - a) / (b - a); return t * t * (3 - 2 * t); }
    static int cl(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    // ---------- 5) Colorea ----------

    /** Vibrancia (sube más los colores apagados) + curva S suave de contraste. */
    public static void colorGrade(int[] argb, float vibrance, float contrast) {
        int[] lut = new int[256];
        for (int v = 0; v < 256; v++) {
            float t = v / 255f; float s = t * t * (3 - 2 * t);
            lut[v] = cl(Math.round((t + (s - t) * contrast) * 255f));
        }
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i]; float r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            float sat = mx <= 0 ? 0 : (mx - mn) / mx;
            float k = vibrance * (1f - sat);
            float avg = (r + g + b) / 3f;
            r = r + (r - avg) * k; g = g + (g - avg) * k; b = b + (b - avg) * k;
            argb[i] = 0xff000000 | (lut[cl((int) r)] << 16) | (lut[cl((int) g)] << 8) | lut[cl((int) b)];
        }
    }

    public static int[] toArgb(float[] rgb, int n) {
        int[] o = new int[n];
        for (int i = 0; i < n; i++) o[i] = 0xff000000 | (cl((int) (rgb[i * 3] + .5f)) << 16) | (cl((int) (rgb[i * 3 + 1] + .5f)) << 8) | cl((int) (rgb[i * 3 + 2] + .5f));
        return o;
    }

    public static float[] toRgb(int[] argb) {
        float[] o = new float[argb.length * 3];
        for (int i = 0; i < argb.length; i++) { int c = argb[i]; o[i * 3] = (c >> 16) & 255; o[i * 3 + 1] = (c >> 8) & 255; o[i * 3 + 2] = c & 255; }
        return o;
    }

    /** Reescalado por área/bilineal simple (para límites de tamaño). */
    public static float[] resize(float[] rgb, int w, int h, int nw, int nh) {
        float[] o = new float[nw * nh * 3];
        float sx = (float) w / nw, sy = (float) h / nh;
        for (int y = 0; y < nh; y++) for (int x = 0; x < nw; x++) {
            float fx = Math.min(w - 1.001f, (x + 0.5f) * sx - 0.5f), fy = Math.min(h - 1.001f, (y + 0.5f) * sy - 0.5f);
            if (fx < 0) fx = 0; if (fy < 0) fy = 0;
            int x0 = (int) fx, y0 = (int) fy; float ax = fx - x0, ay = fy - y0;
            for (int k = 0; k < 3; k++) {
                float a = rgb[(y0 * w + x0) * 3 + k], b = rgb[(y0 * w + x0 + 1) * 3 + k], c = rgb[((y0 + 1) * w + x0) * 3 + k], d = rgb[((y0 + 1) * w + x0 + 1) * 3 + k];
                o[(y * nw + x) * 3 + k] = (a + (b - a) * ax) * (1 - ay) + (c + (d - c) * ax) * ay;
            }
        }
        return o;
    }
}
