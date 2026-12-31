package com.urinthh.splasm;

interface IShellService {
    void destroy() = 16777114; // the number Shizuku uses to stop the service
    String exec(String command) = 1;
}
