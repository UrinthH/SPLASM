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
}
