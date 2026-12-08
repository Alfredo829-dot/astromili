package com.alfredo.astromili.core;

/**
 * Paso 3 "Agranda con IA": superresolución por mosaicos (tiles) para no reventar la memoria.
 * El modelo real (ESRGAN 4x TFLite) se conecta por la interfaz TileModel; aquí solo va el
 * mosaico, el traslape y el ensamblado (probado con un modelo falso en las pruebas).
 */
public final class Upscaler {
    public interface TileModel {
        int tileIn();   // p.ej. 50
        int scale();    // p.ej. 4
        /** in: tileIn*tileIn*3 float 0..255  → out: (tileIn*scale)^2*3 float 0..255 */
        void run(float[] in, float[] out) throws Exception;
    }
    public interface Progress { boolean onTile(int done, int total); } // false = cancelar

    /**
     * Escala rgb (w×h) por model.scale() y luego reduce por 'down' (1 = 4x, 2 = 2x con modelo 4x).
     * Devuelve ARGB de tamaño (w*scale/down)×(h*scale/down).
     */
    public static int[] upscale(float[] rgb, int w, int h, TileModel m, int down, int pad, Progress p) throws Exception {
        int T = m.tileIn(), S = m.scale(), core = T - 2 * pad;
        if (core <= 0) throw new IllegalArgumentException("pad");
        int ow = w * S / down, oh = h * S / down;
        int[] out = new int[ow * oh];
        float[] tin = new float[T * T * 3], tout = new float[T * S * T * S * 3];
        int tx = (w + core - 1) / core, ty = (h + core - 1) / core, total = tx * ty, done = 0;
        for (int j = 0; j < ty; j++) for (int i = 0; i < tx; i++) {
            int cx0 = i * core, cy0 = j * core;              // núcleo en la imagen de entrada
            int x0 = cx0 - pad, y0 = cy0 - pad;             // tile con traslape
            for (int y = 0; y < T; y++) for (int x = 0; x < T; x++) {
                int sx = Math.min(w - 1, Math.max(0, x0 + x)), sy = Math.min(h - 1, Math.max(0, y0 + y));
                int a = (sy * w + sx) * 3, b = (y * T + x) * 3;
                tin[b] = rgb[a]; tin[b + 1] = rgb[a + 1]; tin[b + 2] = rgb[a + 2];
            }
            m.run(tin, tout);
            int TS = T * S;
            int cw = Math.min(core, w - cx0), ch = Math.min(core, h - cy0);
            // copiar solo el núcleo escalado, reducido por 'down'
            int oxs = cx0 * S / down, oys = cy0 * S / down, ocw = cw * S / down, och = ch * S / down;
            for (int y = 0; y < och; y++) for (int x = 0; x < ocw; x++) {
                float r = 0, g = 0, bb = 0;
                for (int dy = 0; dy < down; dy++) for (int dx = 0; dx < down; dx++) {
                    int px = pad * S + x * down + dx, py = pad * S + y * down + dy;
                    int k = (py * TS + px) * 3; r += tout[k]; g += tout[k + 1]; bb += tout[k + 2];
                }
                float q = 1f / (down * down);
                int X = oxs + x, Y = oys + y; if (X >= ow || Y >= oh) continue;
                out[Y * ow + X] = 0xff000000 | (PhotoOps.cl(Math.round(r * q)) << 16) | (PhotoOps.cl(Math.round(g * q)) << 8) | PhotoOps.cl(Math.round(bb * q));
            }
            done++;
            if (p != null && !p.onTile(done, total)) return null;
        }
        return out;
    }
}
