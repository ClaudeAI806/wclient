package org.cloudburstmc.protocol.bedrock.util;

/**
 * Minimal replacement for java.awt.Color. Android has no java.awt, so any class that merely
 * referenced it (skins, player list, camera, primitive shapes ...) failed with
 * NoClassDefFoundError and the whole packet was lost.
 * Colors are stored as one ARGB int, exactly like java.awt.Color does.
 */
public final class Color {
    public static final Color WHITE = new Color(255, 255, 255);
    public static final Color BLACK = new Color(0, 0, 0);
    public static final Color RED = new Color(255, 0, 0);
    public static final Color GREEN = new Color(0, 255, 0);
    public static final Color BLUE = new Color(0, 0, 255);

    private final int value;

    public Color(int r, int g, int b) {
        this(r, g, b, 255);
    }

    public Color(int r, int g, int b, int a) {
        this.value = ((a & 0xFF) << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    public Color(int rgb) {
        this.value = 0xFF000000 | rgb;
    }

    public Color(int rgba, boolean hasAlpha) {
        this.value = hasAlpha ? rgba : (0xFF000000 | rgba);
    }

    public Color(float r, float g, float b) {
        this(r, g, b, 1.0f);
    }

    public Color(float r, float g, float b, float a) {
        this((int) (r * 255 + 0.5f), (int) (g * 255 + 0.5f), (int) (b * 255 + 0.5f), (int) (a * 255 + 0.5f));
    }

    public int getRed() {
        return (value >> 16) & 0xFF;
    }

    public int getGreen() {
        return (value >> 8) & 0xFF;
    }

    public int getBlue() {
        return value & 0xFF;
    }

    public int getAlpha() {
        return (value >>> 24) & 0xFF;
    }

    public int getRGB() {
        return value;
    }

    public float[] getRGBComponents(float[] out) {
        float[] result = out == null ? new float[4] : out;
        result[0] = getRed() / 255f;
        result[1] = getGreen() / 255f;
        result[2] = getBlue() / 255f;
        result[3] = getAlpha() / 255f;
        return result;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Color && ((Color) other).value == this.value;
    }

    @Override
    public int hashCode() {
        return value;
    }

    @Override
    public String toString() {
        return "Color[r=" + getRed() + ",g=" + getGreen() + ",b=" + getBlue() + ",a=" + getAlpha() + "]";
    }
}
