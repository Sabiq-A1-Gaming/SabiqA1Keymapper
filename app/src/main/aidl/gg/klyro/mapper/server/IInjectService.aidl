package gg.klyro.mapper.server;

import gg.klyro.mapper.server.IInputCallback;

interface IInjectService {
    String ping() = 1;
    String init(String nativeLibDir) = 2;
    void registerCallback(IInputCallback callback) = 3;
    void down(int id, float x, float y) = 4;
    void move(int id, float x, float y) = 5;
    void up(int id) = 6;
    void releaseAll() = 7;
    void grabMouse(boolean on) = 8;
    void moveCursor(float x, float y) = 9;
    void setTouchPass(boolean on, float w, float h) = 10;
    void setIgnoredDevices(String names) = 11;
    String getDiagnostics() = 12;
    void destroy() = 16777114;
}
