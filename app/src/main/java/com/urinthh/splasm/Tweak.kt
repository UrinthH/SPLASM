package com.urinthh.splasm

/** Every card in the list on the right. Each text says only what the tweak really does. */
enum class Tweak(val title: String, val detail: String, val oneShot: Boolean = false, val needsShizuku: Boolean = true) {
    KEEP_ALIVE("Keep SPLASM Running", "Helps stop your phone from closing SPLASM while you play. Tap to see the Infinix steps.", needsShizuku = false),
    VOLUME("Volume Booster", "A floating slider up to +50 dB that can stay on after SPLASM closes. Loud earphones can hurt your hearing.", needsShizuku = false),
    REFRESH("Adjust Refresh Rate", "Keep the screen at one speed: higher for smoothness, lower to save battery."),
    FIXED("Fixed Performance", "Asks the phone to hold a steady speed instead of jumping up and down. Only some phones support it."),
    OPTIMIZE("Optimize System", "Closes background processes now to free memory for your game.", oneShot = true),
    NETWORK("Network Performance", "Stops background Wi-Fi and Bluetooth scans and turns on Data Saver. It can't lower server ping."),
    TOUCH("Touch Response", "Shortens Android's long-press delay. It can't raise your screen's touch sampling rate."),
    GYRO("Fix Gyro Delay", "Turns off Battery Saver and measures how fast your gyroscope really updates."),
    ANIMATIONS("Speed Up Animations", "Sets system animations to 0.5x so menus feel quicker. Game FPS stays the same."),
    BLURS("Disable Window Blurs", "Turns off blur behind panels and dialogs to save graphics work."),
    FOCUS("Gaming Focus Mode", "Stops notification banners from dropping over your game."),
    SHADER("Shader Optimization", "Precompiles an app's code (not its shaders) and lets you pick native or ANGLE graphics."),
    FSTRIM("Storage Optimizer", "Runs fstrim so storage can clean up deleted blocks. Expect a small change at most.", oneShot = true),
    RAM("RAM Booster", "Shows which apps use the most memory and stops the ones you pick.", oneShot = true),
    CACHE("Clear App Caches", "Deletes temporary cache files of all apps. Accounts and saved data stay.", oneShot = true),
    DNS("Custom DNS", "Uses a private DNS for privacy or ad blocking. Reset it if the internet stops."),
    CROSSHAIR("Crosshair Overlay", "Draws a crosshair in the middle of the screen. Some games treat overlays as cheating.", needsShizuku = false),
    MONITOR("Hardware Monitor", "PC-style FPS, frametime, CPU, RAM and temperatures at the top left. Touches pass through.", needsShizuku = false),
    CLICKER("Auto Click & Swipe", "Taps or swipes one spot on a timer. Many online games ban accounts for this."),
    GAME_MODE("Native Game Mode", "Android 12+. Asks for performance mode for the app you pick, if it supports it.")
}
