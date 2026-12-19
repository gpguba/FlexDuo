package com.gerf.flexduo;

/** Shared, in-process state between the service, the panel and the settings screen. */
final class FlexState {
    static FlexService service;
    static PanelActivity panelActivity;
    static PanelView panelView;
    /** The app sharing the screen with the panel. */
    static String topPkg;
    static int posture = Posture.UNKNOWN;

    private FlexState() {}
}
