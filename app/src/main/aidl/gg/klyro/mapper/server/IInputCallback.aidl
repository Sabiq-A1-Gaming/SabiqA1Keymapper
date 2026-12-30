package gg.klyro.mapper.server;

oneway interface IInputCallback {
    void onInput(int source, int type, int code, int value);
    void onForeground(String pkg);
    void onFps(int fps);
}
