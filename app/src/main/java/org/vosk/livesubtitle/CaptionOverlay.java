package org.vosk.livesubtitle;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.RequiresApi;

/** The floating caption window: drag it anywhere, expand it, or close it to stop and save. */
@RequiresApi(Build.VERSION_CODES.O)
final class CaptionOverlay {
    private static final int MAX_HISTORY = 4000;

    private final Context context;
    private final WindowManager windowManager;
    private final WindowManager.LayoutParams params;
    private final View root;
    private final ScrollView scroll;
    private final TextView text;
    private final ImageButton expand;
    private final StringBuilder history = new StringBuilder();
    private boolean expanded;

    @SuppressLint({"ClickableViewAccessibility", "InflateParams"})
    CaptionOverlay(Context context, Runnable onClose) {
        this.context = context;
        windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        root = LayoutInflater.from(context).inflate(R.layout.overlay_caption, null);
        scroll = root.findViewById(R.id.caption_scroll);
        text = root.findViewById(R.id.caption_text);
        expand = root.findViewById(R.id.caption_expand);
        expand.setOnClickListener(v -> {
            expanded = !expanded;
            applySize();
        });
        root.findViewById(R.id.caption_close).setOnClickListener(v -> onClose.run());
        root.findViewById(R.id.caption_header).setOnTouchListener(new DragListener());

        params = new WindowManager.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.y = dp(72);
        applySize();
        windowManager.addView(root, params);
    }

    /** Shows a status line until the first words arrive. */
    void showStatus(String message) {
        if (history.length() == 0) show(message);
    }

    /** Shows a message instead of the captions. */
    void replaceText(String message) {
        history.setLength(0);
        show(message);
    }

    void showPartial(String partial) {
        show(history + " " + partial);
    }

    /** Adds formatted text after everything added before. */
    void append(String formatted) {
        history.append(formatted);
        if (history.length() > MAX_HISTORY) history.delete(0, history.length() - MAX_HISTORY);
        show(history.toString());
    }

    void onConfigurationChanged() {
        params.x = 0;
        params.y = dp(72);
        applySize();
    }

    void remove() {
        windowManager.removeView(root);
    }

    private void show(String value) {
        text.setText(value.trim());
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void applySize() {
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        params.width = Math.min(metrics.widthPixels - dp(24), dp(560));
        ViewGroup.LayoutParams scrollParams = scroll.getLayoutParams();
        scrollParams.height = expanded ? Math.min(dp(280), metrics.heightPixels / 2) : dp(84);
        scroll.setLayoutParams(scrollParams);
        expand.setImageResource(expanded ? R.drawable.ic_caption_collapse : R.drawable.ic_caption_expand);
        expand.setContentDescription(context.getString(expanded ? R.string.caption_collapse : R.string.caption_expand));
        if (root.isAttachedToWindow()) windowManager.updateViewLayout(root, params);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private final class DragListener implements View.OnTouchListener {
        private float touchX;
        private float touchY;
        private int startX;
        private int startY;

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touchX = event.getRawX();
                    touchY = event.getRawY();
                    startX = params.x;
                    startY = params.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    DisplayMetrics metrics = context.getResources().getDisplayMetrics();
                    int maxX = Math.max(0, (metrics.widthPixels - root.getWidth()) / 2);
                    int maxY = Math.max(0, metrics.heightPixels - root.getHeight());
                    params.x = clamp(startX + Math.round(event.getRawX() - touchX), -maxX, maxX);
                    // Bottom gravity: y grows upwards.
                    params.y = clamp(startY - Math.round(event.getRawY() - touchY), 0, maxY);
                    windowManager.updateViewLayout(root, params);
                    return true;
                default:
                    return false;
            }
        }

        private int clamp(int value, int min, int max) {
            return Math.max(min, Math.min(max, value));
        }
    }
}
