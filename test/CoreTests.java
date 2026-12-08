import com.alfredo.astromili.core.*;
import java.util.*;

/** Pruebas unitarias de la matemática (sin Android). Ejecutar: ./test.sh */
public class CoreTests {
    static int fails = 0, passes = 0;
    static void check(boolean c, String msg) { if (c) { passes++; System.out.println("  OK  " + msg); } else { fails++; System.out.println("  FALLA " + msg); } }

    static float[] starField(int w, int h, long seed, Transform t, float noise, boolean hot) {
        Random r = new Random(seed); Random sr = new Random(42);
        float[] img = new float[w * h * 3];
        for (int i = 0; i < img.length; i++) img[i] = 20f + (float) r.nextGaussian() * noise;
        for (int s = 0; s < 60; s++) {
            double x = 20 + sr.nextDouble() * (w - 40), y = 20 + sr.nextDouble() * (h - 40), amp = 60 + sr.nextDouble() * 170;
            // la estrella está en coords de referencia; en este cuadro está en t^-1(p)
            double fx = t.ix(x, y), fy = t.iy(x, y);
            for (int yy = (int) fy - 4; yy <= (int) fy + 4; yy++) for (int xx = (int) fx - 4; xx <= (int) fx + 4; xx++) {
                if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                double d2 = (xx - fx) * (xx - fx) + (yy - fy) * (yy - fy);
                float v = (float) (amp * Math.exp(-d2 / (2 * 1.3 * 1.3)));
                int j = (yy * w + xx) * 3; img[j] += v; img[j + 1] += v; img[j + 2] += v;
            }
        }
        if (hot) { int j = (37 * w + 91) * 3; img[j] = img[j + 1] = img[j + 2] = 255; }
        for (int i = 0; i < img.length; i++) img[i] = Math.max(0, Math.min(255, img[i]));
        return img;
    }

    public static void main(String[] a) throws Exception {
        int w = 400, h = 300;
        System.out.println("[Transform]");
        Transform t = new Transform(Math.toRadians(1.2), 7.5, -4.25);
        double x = 123, y = 77;
        check(Math.abs(t.ix(t.ax(x, y), t.ay(x, y)) - x) < 1e-9 && Math.abs(t.iy(t.ax(x, y), t.ay(x, y)) - y) < 1e-9, "inversa exacta");

        System.out.println("[Detección y alineación de estrellas]");
        float[] ref = starField(w, h, 1, Transform.IDENTITY, 2f, false);
        List<StarAligner.Star> rs = StarAligner.detect(StarAligner.luminance(ref, w * h), w, h, 40);
        check(rs.size() >= 30, "detecta estrellas: " + rs.size());
        float[] cur = starField(w, h, 2, t, 2f, false);
        List<StarAligner.Star> cs = StarAligner.detect(StarAligner.luminance(cur, w * h), w, h, 40);
        Transform est = StarAligner.estimate(rs, cs, Transform.IDENTITY, 60);
        check(est != null, "estima transformación " + est);
        if (est != null) {
            check(Math.abs(Math.toDegrees(est.theta) - 1.2) < 0.08, "rotación ≈ 1.2° (" + Math.toDegrees(est.theta) + ")");
            check(Math.abs(est.tx - 7.5) < 0.6 && Math.abs(est.ty + 4.25) < 0.6, "traslación ≈ (7.5,-4.25)");
        }
        // deriva grande con estimación previa
        Transform big = new Transform(Math.toRadians(2.0), 35, 20);
        float[] cur2 = starField(w, h, 3, big, 2f, false);
        Transform est2 = StarAligner.estimate(rs, StarAligner.detect(StarAligner.luminance(cur2, w * h), w, h, 40), new Transform(Math.toRadians(1.8), 32, 18), 60);
        check(est2 != null && Math.abs(est2.tx - 35) < 1 && Math.abs(est2.ty - 20) < 1, "deriva grande con guess: " + est2);
        check(StarAligner.estimate(rs, new ArrayList<>(), null, 60) == null, "sin estrellas → null");

        System.out.println("[Apilado]");
        Stacker mean = new Stacker(w, h, Stacker.Mode.MEAN);
        Stacker sig = new Stacker(w, h, Stacker.Mode.SIGMA);
        int N = 16;
        for (int f = 0; f < N; f++) {
            float[] fr = starField(w, h, 100 + f, Transform.IDENTITY, 10f, false);
            if (f == 7) { for (int xx = 0; xx < w; xx++) { int j = (150 * w + xx) * 3; fr[j] = fr[j + 1] = fr[j + 2] = 255; } } // avión/satélite
            mean.add(fr, null); sig.add(fr, null);
        }
        float[] mr = mean.result(), sr = sig.result();
        double s1 = 0, s2 = 0; int c = 0;
        for (int yy = 5; yy < 40; yy++) for (int xx = 5; xx < 60; xx++) { int j = (yy * w + xx) * 3; s1 += mr[j]; s2 += mr[j] * mr[j]; c++; }
        double sd = Math.sqrt(s2 / c - (s1 / c) * (s1 / c));
        check(sd < 10f / Math.sqrt(N) * 1.6, "ruido baja ~1/sqrt(N): sd=" + String.format("%.2f", sd));
        float trailMean = mr[(150 * w + 30) * 3], trailSig = sr[(150 * w + 30) * 3];
        check(trailMean > 30 && Math.abs(trailSig - 20) < 6, "sigma-clip quita satélite (mean=" + trailMean + ", sigma=" + trailSig + ")");
        check(sig.rejectedSamples > 0, "rechazos sigma: " + sig.rejectedSamples);

        Stacker mx = new Stacker(w, h, Stacker.Mode.MAX);
        float[] f1 = new float[w * h * 3], f2 = new float[w * h * 3];
        f1[0] = 10; f2[0] = 200; f1[3] = 90; f2[3] = 5;
        mx.add(f1, null); mx.add(f2, null);
        float[] mres = mx.result();
        check(mres[0] == 200 && mres[3] == 90, "MAX (estelas) conserva lo más brillante");

        // apilado alineado: estrella en cuadro rotado regresa a su lugar
        Stacker al = new Stacker(w, h, Stacker.Mode.MEAN);
        al.add(ref, null);
        al.add(cur, est);
        float[] ar = al.result();
        StarAligner.Star s0 = rs.get(0);
        int px = (int) Math.round(s0.x), py = (int) Math.round(s0.y);
        check(ar[(py * w + px) * 3] > 0.7 * ref[(py * w + px) * 3], "alineado conserva brillo de la estrella");

        System.out.println("[Pixeles calientes y dark]");
        float[] hp = starField(w, h, 5, Transform.IDENTITY, 1f, true);
        int fixed = ImageOps.removeHotPixels(hp, w, h, 40f);
        check(fixed >= 1 && hp[(37 * w + 91) * 3] < 60, "quita pixel caliente (" + fixed + ")");
        float[] img = {50, 60, 70}, dark = {10, 70, 5};
        ImageOps.subtractDark(img, dark);
        check(img[0] == 40 && img[1] == 0 && img[2] == 65, "resta dark sin negativos");

        System.out.println("[YUV→RGB]");
        byte[] Y = new byte[16]; Arrays.fill(Y, (byte) 128); byte[] U = new byte[4], V = new byte[4];
        Arrays.fill(U, (byte) 128); Arrays.fill(V, (byte) 128);
        float[] o = new float[16 * 3];
        ImageOps.yuvToRgb(Y, 4, U, V, 2, 1, 4, 4, 1, o);
        check(Math.abs(o[0] - 128) < 0.01 && Math.abs(o[1] - 128) < 0.01, "gris neutro");

        System.out.println("[Revelado]");
        int[] dev = ImageOps.develop(sr, w, h, true, true);
        check(dev.length == w * h, "revelado ARGB");
        int[] wh = new int[2]; int[] rot = ImageOps.rotate(new int[]{1, 2, 3, 4, 5, 6}, 3, 2, 90, wh);
        check(wh[0] == 2 && wh[1] == 3 && rot[0] == 4 && rot[1] == 1, "rotación 90°");

        float st = ImageOps.adaptiveStretch(0.02f, 0.2f, 6f);
        check(st > 1f && Math.abs(ImageOps.asinhPub(st * 0.02f) / ImageOps.asinhPub(st) - 0.2) < 0.01 || st == 6f, "estiramiento adaptativo cielo oscuro (" + st + ")");
        check(ImageOps.adaptiveStretch(0.6f, 0.2f, 6f) < 0.05f, "escena clara casi no se estira");
        float[] bright = new float[w * h * 3];
        for (int i = 0; i < w * h; i++) { float v = 60 + 170f * (i % w) / w; bright[i * 3] = bright[i * 3 + 1] = bright[i * 3 + 2] = v; }
        int[] bd = ImageOps.develop(bright, w, h, true, false);
        check(((bd[w * h / 2] >> 8) & 255) < 250, "escena clara no se quema");
        float[] sat = new float[w * h * 3]; Arrays.fill(sat, 255f);
        int[] sd1 = ImageOps.develop(sat, w, h, false, false), sd2 = ImageOps.develop(sat, w, h, true, false);
        check((sd1[100] & 255) > 200 && (sd2[100] & 255) > 200, "escena saturada no sale negra");
        System.out.println("[Foto normal]");
        float[] base = starField(w, h, 9, Transform.IDENTITY, 0f, false);
        float[] moved = new float[base.length];
        for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
            int sx = xx - 6, sy = yy + 3; // contenido desplazado; convención: cur(x-dx) = ref(x) → (-6, 3)
            if (sx < 0 || sy >= h) continue;
            System.arraycopy(base, (sy * w + sx) * 3, moved, (yy * w + xx) * 3, 3);
        }
        int[] sh = PhotoOps.estimateShift(StarAligner.luminance(base, w * h), StarAligner.luminance(moved, w * h), w, h, 32);
        check(sh[0] == -6 && sh[1] == 3, "detecta movimiento de mano (" + sh[0] + "," + sh[1] + ")");
        float[][] burst = new float[4][];
        for (int f = 0; f < 4; f++) burst[f] = starField(w, h, 200 + f, Transform.IDENTITY, 8f, false);
        float[] merged = PhotoOps.mergeBurst(burst, w, h, 40f);
        double m1 = 0, m2 = 0; c = 0;
        for (int yy = 5; yy < 40; yy++) for (int xx = 5; xx < 60; xx++) { int j = (yy * w + xx) * 3; m1 += merged[j]; m2 += merged[j] * merged[j]; c++; }
        check(Math.sqrt(m2 / c - (m1 / c) * (m1 / c)) < 6, "ráfaga reduce ruido");
        float[] dark2 = new float[w * h * 3]; Arrays.fill(dark2, 20f);
        PhotoOps.recoverLight(dark2, w, h, 1f);
        check(dark2[0] > 25, "recupera sombras (" + dark2[0] + ")");
        int[] flat = new int[w * h]; Arrays.fill(flat, 0xff808080);
        check(PhotoOps.sharpenMasked(flat, w, h, 1.5f) == 0, "no afila zonas planas");
        int[] edge = new int[w * h];
        for (int i = 0; i < w * h; i++) edge[i] = (i % w) < w / 2 ? 0xff303030 : 0xffd0d0d0;
        int touched = PhotoOps.sharpenMasked(edge, w, h, 1.5f);
        boolean noHalo = true; for (int v : edge) { int g = v & 255; if (g < 0x30 || g > 0xd0) noHalo = false; }
        check(touched >= 0 && noHalo, "afila bordes sin halos (" + touched + " px)");
        int[] col = {0xff806060}; PhotoOps.colorGrade(col, 0.5f, 0f);
        check(((col[0] >> 16) & 255) > 0x80, "vibrancia sube color");

        System.out.println("[IA por mosaicos (modelo falso)]");
        Upscaler.TileModel fake = new Upscaler.TileModel() {
            public int tileIn() { return 50; } public int scale() { return 4; }
            public void run(float[] in, float[] out) { for (int y = 0; y < 200; y++) for (int x = 0; x < 200; x++) for (int k = 0; k < 3; k++) out[(y * 200 + x) * 3 + k] = in[((y / 4) * 50 + x / 4) * 3 + k]; }
        };
        int W = 123, H = 77; float[] grad = new float[W * H * 3];
        for (int yy = 0; yy < H; yy++) for (int xx = 0; xx < W; xx++) { grad[(yy * W + xx) * 3] = xx * 2; grad[(yy * W + xx) * 3 + 1] = yy * 3; }
        int[] up4 = Upscaler.upscale(grad, W, H, fake, 1, 6, null);
        boolean okUp = up4.length == W * 4 * H * 4;
        for (int yy = 0; yy < H * 4 && okUp; yy += 7) for (int xx = 0; xx < W * 4; xx += 5) {
            int v = up4[yy * W * 4 + xx]; if (((v >> 16) & 255) != (xx / 4) * 2 || ((v >> 8) & 255) != (yy / 4) * 3) { okUp = false; break; }
        }
        check(okUp, "4x por mosaicos sin costuras");
        int[] up2 = Upscaler.upscale(grad, W, H, fake, 2, 6, null);
        check(up2.length == (W * 2) * (H * 2) && ((up2[(10 * W * 2) + 20] >> 16) & 255) == 20, "2x por mosaicos");

        System.out.println("\nRESULTADO: " + passes + " OK, " + fails + " fallas");
        if (fails > 0) System.exit(1);
    }
}
