package com.stsvita.backend;

import com.megacrit.cardcrawl.core.GameCursor;
import com.megacrit.cardcrawl.core.Settings;

/** Touch-only input policy. Leave combat targeting and the saved PC settings alone. */
final class HarmonyTouch {
    static void enable() {
        Settings.TOUCHSCREEN_ENABLED = true;
        Settings.isTouchScreen = true;
        GameCursor.hidden = true;
    }
}
