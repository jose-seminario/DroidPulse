package com.droidpulse.mobile;

interface IShellService {
    void destroy() = 16777114;
    String exec(in String[] cmd) = 1;
    String execShell(String shellCmd) = 2;
}
