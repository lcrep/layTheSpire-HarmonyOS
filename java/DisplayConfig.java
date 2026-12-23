package com.megacrit.cardcrawl.core;

import com.stsvita.backend.VitaNatives;

/** Window mode negotiation is owned by HarmonyOS. Match the actual EGL surface. */
public class DisplayConfig {
    public static DisplayConfig readConfig() { return new DisplayConfig(); }
    public static void writeDisplayConfigFile(int w, int h, int fps, boolean fs, boolean wfs, boolean vs) {}
    public int getWidth() { return VitaNatives.screenWidth(); }
    public int getHeight() { return VitaNatives.screenHeight(); }
    public int getMaxFPS() { return 60; }
    public boolean getIsFullscreen() { return false; }
    public boolean getWFS() { return false; }
    public boolean getIsVsync() { return true; }
    public String toString() { return getWidth() + "x" + getHeight() + " @60 (HarmonyOS)"; }
}
