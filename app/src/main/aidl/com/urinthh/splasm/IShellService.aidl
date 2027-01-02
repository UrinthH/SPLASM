package com.urinthh.splasm;

interface IShellService {
    void destroy() = 16777114;
    // start SPLASM's service again if the process behind [app] dies
    void guard(IBinder app) = 8;
    void unguard() = 9; // the number Shizuku uses to stop the service
    String exec(String command) = 1;

    // the volume booster, run here so it stays on when SPLASM is closed
    String boost(int mode, int level, int voice) = 2; // "ok|note" or "failed|why"
    void boostLevels(int level, int voice) = 3;
    void stopBoost() = 4;
    String boostState() = 5; // "mode|level|voice" while boosting, else empty
    String boostNote() = 6;
    String boostDetails() = 7;

    // the voice changer, run here because only shell may stand in for another app's microphone
    String voiceStart(int voice, in int[] uids, int method) = 10; // why not, or empty
    void voiceSet(int voice) = 11;
    void voiceStop() = 12;
    String voiceState() = 13; // "voice|method|status" while on, else empty
    String voiceRecord(int seconds) = 14; // the Test button: "ok|loudest" or "failed|why"
    void voicePlay(int voice) = 15;
    String voiceDetails() = 16;

    // frees memory when it runs low while one of [games] is on screen
    void watch(in String[] games, boolean free) = 17;
    String watchState() = 18; // "times|last gain in MB" while watching, else empty
}
