package dev.banshpal.localmind.ui;

import android.view.View;

import dev.banshpal.localmind.EngineManager;
import dev.banshpal.localmind.MainActivity;

/** One tab of the app. Views are built lazily and kept, so chat state survives tab switches. */
public abstract class Screen {
    protected final MainActivity a;
    private View view;

    protected Screen(MainActivity a) {
        this.a = a;
    }

    public final View view() {
        if (view == null) view = build();
        return view;
    }

    protected boolean built() {
        return view != null;
    }

    protected abstract View build();

    public void onShow() {}

    public void onHide() {}

    public void onEngineState(EngineManager.State state, String message) {}

    protected int dp(float v) {
        return Ui.dp(a, v);
    }
}
