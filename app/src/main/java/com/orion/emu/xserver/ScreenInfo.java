package com.orion.emu.xserver;

public class ScreenInfo {
    public final short width;
    public final short height;
    /** The size told to the game in the display setup and engine size arguments; the actual size unless a fake one is set. */
    public int reportedWidth;
    public int reportedHeight;

    public ScreenInfo(String value) {
        String[] parts = value.split("x");
        width = Short.parseShort(parts[0]);
        height = Short.parseShort(parts[1]);
        reportedWidth = width;
        reportedHeight = height;
    }

    public ScreenInfo(int width, int height) {
        this.width = (short)width;
        this.height = (short)height;
        reportedWidth = width;
        reportedHeight = height;
    }

    /** Tells the game a different size than the screen actually is; rendering and input keep the actual size. */
    public void setReportedSize(int width, int height) {
        if (width > 0 && height > 0) {
            reportedWidth = width;
            reportedHeight = height;
        }
    }

    public short getReportedWidthInMillimeters() {
        return (short)(reportedWidth / 10);
    }

    public short getReportedHeightInMillimeters() {
        return (short)(reportedHeight / 10);
    }

    public short getWidthInMillimeters() {
        return (short)(width / 10);
    }

    public short getHeightInMillimeters() {
        return (short)(height / 10);
    }

    @Override
    public String toString() {
        return width+"x"+height;
    }
}
