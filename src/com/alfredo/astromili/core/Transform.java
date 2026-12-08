package com.alfredo.astromili.core;

/** Transformación rígida 2D: p_ref = R(theta) * p + t */
public final class Transform {
    public final double theta, tx, ty;
    public final double cos, sin;
    public static final Transform IDENTITY = new Transform(0, 0, 0);

    public Transform(double theta, double tx, double ty) {
        this.theta = theta; this.tx = tx; this.ty = ty;
        this.cos = Math.cos(theta); this.sin = Math.sin(theta);
    }
    public double ax(double x, double y) { return cos * x - sin * y + tx; }
    public double ay(double x, double y) { return sin * x + cos * y + ty; }
    /** inversa: p = R^-1 (p_ref - t) */
    public double ix(double x, double y) { double dx = x - tx, dy = y - ty; return cos * dx + sin * dy; }
    public double iy(double x, double y) { double dx = x - tx, dy = y - ty; return -sin * dx + cos * dy; }
    public boolean isIdentity() { return Math.abs(theta) < 1e-9 && Math.abs(tx) < 1e-6 && Math.abs(ty) < 1e-6; }
    @Override public String toString() { return String.format("T(%.4f°, %.2f, %.2f)", Math.toDegrees(theta), tx, ty); }
}
