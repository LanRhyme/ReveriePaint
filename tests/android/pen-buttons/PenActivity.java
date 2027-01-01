// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.penprobe;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.SparseIntArray;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;

/** Observe Android input before the drawing app's device matching and button merging. */
public final class PenActivity extends Activity {
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final SparseIntArray states = new SparseIntArray();
    private TextView log;
    private ScrollView scroll;
    private long start;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        TextView header = new TextView(this);
        header.setTextSize(17);
        header.setText(getString(R.string.title) + "  ·  " + Build.MODEL + "  ·  Android " + Build.VERSION.RELEASE
                + "\n" + getString(R.string.instructions));
        page.addView(header);
        Button clear = new Button(this);
        clear.setText(R.string.clear);
        clear.setOnClickListener(view -> {
            states.clear();
            lines.clear();
            log.setText("");
        });
        page.addView(clear);
        scroll = new ScrollView(this);
        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        scroll.addView(log);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);
    }

    private void record(InputEvent event, String details) {
        if (lines.isEmpty()) start = event.getEventTime();
        InputDevice device = event.getDevice();
        if (lines.size() >= 48) lines.removeFirst();
        lines.addLast((event.getEventTime() - start) + "ms  #" + event.getDeviceId()
                + " " + (device == null ? "<null>" : device.getName())
                + " src=" + hex(event.getSource()) + "  " + details);
        log.setText(TextUtils.join("\n", lines));
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private static String hex(int value) {
        return "0x" + Integer.toHexString(value);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key >= KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY && key <= KeyEvent.KEYCODE_STYLUS_BUTTON_TAIL) {
            String action = event.getAction() == KeyEvent.ACTION_DOWN ? "DOWN" : "UP";
            record(event, action + " key=" + key + " scan=" + event.getScanCode()
                    + (event.isCanceled() ? " CANCELED" : ""));
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void observe(MotionEvent event) {
        int id = event.getDeviceId();
        int previous = states.get(id, -1);
        int state = event.getButtonState();
        int button = event.getActionButton();
        int action = event.getActionMasked();
        int tool = event.getToolType(0);
        boolean pen = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
                || event.isFromSource(InputDevice.SOURCE_STYLUS);
        if (!pen && state == 0 && button == 0 && previous <= 0) return;
        if (state == previous && button == 0 &&
                (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_MOVE)) return;
        states.put(id, state);
        record(event, MotionEvent.actionToString(action) + " state=" + hex(state) + " button=" + hex(button));
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        observe(event);
        return super.dispatchGenericMotionEvent(event);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        observe(event);
        return super.dispatchTouchEvent(event);
    }
}
