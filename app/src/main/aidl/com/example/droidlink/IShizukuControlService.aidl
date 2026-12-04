package com.example.droidlink;

interface IShizukuControlService {
    boolean tap(float x, float y, long durationMs);
    boolean swipe(float x1, float y1, float x2, float y2, long durationMs);
    boolean keyEvent(int keyCode);
    boolean expandNotifications();
    boolean inputAsciiText(String text);
    void destroy();
}
