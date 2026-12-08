package com.alfredo.astromili.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/** Detección de estrellas + alineación rígida (rotación + traslación). Matemática clásica, sin IA. */
public final class StarAligner {

    public static final class Star { public final double x, y, flux; Star(double x, double y, double f) { this.x = x; this.y = y; this.flux = f; } }

    /** Luminancia desde RGB intercalado (0..255). */
    public static float[] luminance(float[] rgb, int n) {
        float[] l = new float[n];
        for (int i = 0, j = 0; i < n; i++, j += 3) l[i] = 0.299f * rgb[j] + 0.587f * rgb[j + 1] + 0.114f * rgb[j + 2];
        return l;
    }

    /** Detecta hasta maxStars estrellas (máximos locales brillantes), ordenadas por brillo. */
    public static List<Star> detect(float[] lum, int w, int h, int maxStars) {
        // estadística robusta por muestreo
        int step = Math.max(1, (w * h) / 20000);
        int m = 0; float[] s = new float[(w * h) / step + 1];
        for (int i = 0; i < w * h; i += step) s[m++] = lum[i];
        s = Arrays.copyOf(s, m); Arrays.sort(s);
        float med = s[m / 2];
        float mad = 0; float[] d = new float[m];
        for (int i = 0; i < m; i++) d[i] = Math.abs(s[i] - med);
        Arrays.sort(d); mad = d[m / 2] * 1.4826f;
        float thr = med + Math.max(6f * mad, 12f);
        List<Star> out = new ArrayList<>();
        final int b = 4;
        for (int y = b; y < h - b; y++) {
            int row = y * w;
            for (int x = b; x < w - b; x++) {
                float v = lum[row + x];
                if (v < thr) continue;
                boolean max = true;
                for (int yy = -2; yy <= 2 && max; yy++)
                    for (int xx = -2; xx <= 2; xx++) {
                        if (xx == 0 && yy == 0) continue;
                        float o = lum[row + yy * w + x + xx];
                        if (o > v || (o == v && (yy < 0 || (yy == 0 && xx < 0)))) { max = false; break; }
                    }
                if (!max) continue;
                double sx = 0, sy = 0, sf = 0;
                for (int yy = -2; yy <= 2; yy++)
                    for (int xx = -2; xx <= 2; xx++) {
                        double f = lum[row + yy * w + x + xx] - med;
                        if (f > 0) { sx += f * (x + xx); sy += f * (y + yy); sf += f; }
                    }
                if (sf > 0) out.add(new Star(sx / sf, sy / sf, sf));
            }
        }
        out.sort((a, c) -> Double.compare(c.flux, a.flux));
        if (out.size() > maxStars) out = new ArrayList<>(out.subList(0, maxStars));
        return out;
    }

    /**
     * Estima la transformación que lleva las estrellas del cuadro actual a la referencia.
     * guess: transformación previa (consecutivos se parecen). Devuelve null si no hay suficientes coincidencias.
     */
    public static Transform estimate(List<Star> ref, List<Star> cur, Transform guess, double maxShift) {
        if (ref.size() < 3 || cur.size() < 3) return null;
        if (guess == null) guess = Transform.IDENTITY;
        int nr = Math.min(ref.size(), 30), nc = Math.min(cur.size(), 30);
        double[] cx = new double[nc], cy = new double[nc];
        for (int j = 0; j < nc; j++) { Star c = cur.get(j); cx[j] = guess.ax(c.x, c.y); cy[j] = guess.ay(c.x, c.y); }
        // votación de traslación residual
        final double bin = 3.0;
        HashMap<Long, Integer> votes = new HashMap<>();
        long best = 0; int bestN = 0;
        for (int i = 0; i < nr; i++) for (int j = 0; j < nc; j++) {
            double dx = ref.get(i).x - cx[j], dy = ref.get(i).y - cy[j];
            if (Math.abs(dx) > maxShift || Math.abs(dy) > maxShift) continue;
            long bx = Math.round(dx / bin), by = Math.round(dy / bin);
            for (long ox = -1; ox <= 1; ox++) for (long oy = -1; oy <= 1; oy++) {
                // voto suavizado: centro cuenta 2, vecinos 1
                long key = ((bx + ox) << 32) ^ ((by + oy) & 0xffffffffL);
                int add = (ox == 0 && oy == 0) ? 2 : 1;
                int v = votes.getOrDefault(key, 0) + add;
                votes.put(key, v);
                if (v > bestN) { bestN = v; best = key; }
            }
        }
        if (bestN < 6) return null; // < 3 coincidencias
        double tdx = (best >> 32) * bin, tdy = ((int) (best & 0xffffffffL)) * bin;
        Transform t = new Transform(guess.theta, guess.tx + tdx, guess.ty + tdy);
        double radius = bin * 2;
        for (int it = 0; it < 3; it++) {
            Transform nt = fit(ref, cur, t, radius);
            if (nt == null) return it == 0 ? null : t;
            t = nt; radius = Math.max(1.5, radius * 0.6);
        }
        return t;
    }

    private static Transform fit(List<Star> ref, List<Star> cur, Transform t, double radius) {
        List<double[]> pairs = new ArrayList<>();
        boolean[] used = new boolean[ref.size()];
        for (Star c : cur) {
            double px = t.ax(c.x, c.y), py = t.ay(c.x, c.y);
            int bi = -1; double bd = radius * radius;
            for (int i = 0; i < ref.size(); i++) {
                if (used[i]) continue;
                double dx = ref.get(i).x - px, dy = ref.get(i).y - py, dd = dx * dx + dy * dy;
                if (dd < bd) { bd = dd; bi = i; }
            }
            if (bi >= 0) { used[bi] = true; pairs.add(new double[]{c.x, c.y, ref.get(bi).x, ref.get(bi).y}); }
        }
        if (pairs.size() < 3) return null;
        return rigidFit(pairs);
    }

    /** Ajuste rígido por mínimos cuadrados (Kabsch 2D). pares: {ax, ay, bx, by}, b = R a + t */
    public static Transform rigidFit(List<double[]> pairs) {
        double cax = 0, cay = 0, cbx = 0, cby = 0; int n = pairs.size();
        for (double[] p : pairs) { cax += p[0]; cay += p[1]; cbx += p[2]; cby += p[3]; }
        cax /= n; cay /= n; cbx /= n; cby /= n;
        double sxx = 0, sxy = 0;
        for (double[] p : pairs) {
            double ax = p[0] - cax, ay = p[1] - cay, bx = p[2] - cbx, by = p[3] - cby;
            sxx += ax * bx + ay * by;
            sxy += ax * by - ay * bx;
        }
        double th = Math.atan2(sxy, sxx);
        double c = Math.cos(th), s = Math.sin(th);
        return new Transform(th, cbx - (c * cax - s * cay), cby - (s * cax + c * cay));
    }
}
