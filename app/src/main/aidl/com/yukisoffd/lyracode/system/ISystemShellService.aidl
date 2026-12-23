package com.yukisoffd.lyracode.system;

interface ISystemShellService {
    String execute(String command, int timeoutSeconds);
    void destroy();
    boolean injectTouch(in android.view.MotionEvent event);
}
