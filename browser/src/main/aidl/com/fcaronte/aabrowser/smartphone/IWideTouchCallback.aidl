// Dal servizio di Shizuku all'app: gli eventi di tocco veri che la sonda vede sul display di Android Auto.
package com.fcaronte.aabrowser.smartphone;

oneway interface IWideTouchCallback {
    // Un evento di tocco: [action] come MotionEvent.getActionMasked, [actionIndex] il dito che cambia, un valore x, y e pressione
    // per ogni dito, [source] la sorgente (InputDevice.SOURCE_*), [displayId] il display, [eventTimeMs] SystemClock.uptimeMillis
    // dell'evento (lo stesso orologio dell'app).
    void onEvent(int action, int actionIndex, int pointerCount, in float[] x, in float[] y, in float[] pressure,
                 int source, int displayId, long eventTimeMs);

    // Cambio di stato del monitor ("stopped: ...", "error: ...").
    void onStatus(String message);
}
