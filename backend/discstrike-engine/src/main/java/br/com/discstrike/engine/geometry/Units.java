package br.com.discstrike.engine.geometry;

/** Explicit conversions between public units (mm, degrees) and engine units (cm, radians). */
public final class Units {

    private static final double MM_PER_CM = 10.0;
    private static final double RADIANS_PER_DEGREE = Math.PI / 180.0;

    private Units() {
    }

    public static double mmToCm(double millimetres) {
        return millimetres / MM_PER_CM;
    }

    public static double cmToMm(double centimetres) {
        return centimetres * MM_PER_CM;
    }

    public static double degreesToRadians(double degrees) {
        return degrees * RADIANS_PER_DEGREE;
    }

    public static double radiansToDegrees(double radians) {
        return radians / RADIANS_PER_DEGREE;
    }
}
