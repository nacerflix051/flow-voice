package com.flowvoice.app;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;

public class FlowAccessibilityService extends AccessibilityService {

    private static final int IDLE = 0;
    private static final int REC = 1;
    private static final int BUSY = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private TextView bubble;
    private WindowManager.LayoutParams lp;
    private boolean shown = false;
    private volatile int state = IDLE;
    private volatile int session = 0;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            refresh();
        }
    };

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("flow", MODE_PRIVATE);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        bubble = new TextView(this);
        bubble.setGravity(Gravity.CENTER);
        bubble.setTextColor(Color.WHITE);
        bubble.setTextSize(22);
        bubble.setElevation(dp(6));
        lp = new WindowManager.LayoutParams(
                dp(60), dp(60),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        lp.x = prefs().getInt("bx", dm.widthPixels - dp(84));
        lp.y = prefs().getInt("by", dm.heightPixels / 3);
        setState(IDLE);

        bubble.setOnTouchListener(new View.OnTouchListener() {
            float dx;
            float dy;
            int sx;
            int sy;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        dx = e.getRawX();
                        dy = e.getRawY();
                        sx = lp.x;
                        sy = lp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float mx = e.getRawX() - dx;
                        float my = e.getRawY() - dy;
                        if (Math.abs(mx) > dp(8) || Math.abs(my) > dp(8)) {
                            moved = true;
                        }
                        if (moved) {
                            lp.x = (int) (sx + mx);
                            lp.y = (int) (sy + my);
                            if (shown) {
                                try {
                                    wm.updateViewLayout(bubble, lp);
                                } catch (Exception ex) {
                                }
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            prefs().edit().putInt("bx", lp.x).putInt("by", lp.y).apply();
                        } else {
                            toggle();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        main.removeCallbacks(refreshTask);
        main.postDelayed(refreshTask, 200);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        setShown(false);
        super.onDestroy();
    }

    private void refresh() {
        if (state != IDLE) {
            return;
        }
        boolean editable = false;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (f != null && f.isEditable()) {
                    editable = true;
                }
            }
        } catch (Exception e) {
        }
        setShown(editable);
    }

    private void setShown(boolean want) {
        if (want == shown || wm == null || bubble == null) {
            return;
        }
        try {
            if (want) {
                wm.addView(bubble, lp);
            } else {
                wm.removeView(bubble);
            }
            shown = want;
        } catch (Exception e) {
        }
    }

    private void setState(int s) {
        state = s;
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        if (s == IDLE) {
            g.setColor(Color.parseColor("#6C4DFF"));
            bubble.setText("\uD83C\uDFA4");
        } else if (s == REC) {
            g.setColor(Color.parseColor("#E5384B"));
            bubble.setText("\u25A0");
        } else {
            g.setColor(Color.parseColor("#555570"));
            bubble.setText("\u2026");
        }
        bubble.setBackground(g);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void toggle() {
        if (state == BUSY) {
            return;
        }
        if (state == IDLE) {
            startRec();
        } else {
            setState(BUSY);
        }
    }

    private void startRec() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Open the Flow Voice app and tap Allow microphone");
            return;
        }
        final String key = prefs().getString("key", "").trim();
        if (key.isEmpty()) {
            toast("Open the Flow Voice app and save your Gemini key");
            return;
        }
        final int mode = prefs().getInt("mode", 0);
        int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            min = 4096;
        }
        AudioRecord r = null;
        try {
            r = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4);
        } catch (Exception e) {
            r = null;
        }
        if (r == null || r.getState() != AudioRecord.STATE_INITIALIZED) {
            if (r != null) {
                r.release();
            }
            toast("Could not open the microphone");
            return;
        }
        final AudioRecord rec = r;
        final int mySession = ++session;
        try {
            rec.startRecording();
        } catch (Exception e) {
            rec.release();
            toast("Microphone blocked: " + e.getMessage());
            return;
        }
        setState(REC);

        new Thread(new Runnable() {
            @Override
            public void run() {
                ByteArrayOutputStream pcm = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                long max = 16000L * 2L * 240L;
                while (state == REC && mySession == session) {
                    int n = rec.read(b, 0, b.length);
                    if (n > 0) {
                        pcm.write(b, 0, n);
                        if (pcm.size() > max) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (state == REC) {
                                        setState(BUSY);
                                    }
                                }
                            });
                            break;
                        }
                    } else if (n < 0) {
                        break;
                    }
                }
                try {
                    rec.stop();
                } catch (Exception e) {
                }
                rec.release();

                final byte[] data = pcm.toByteArray();
                if (data.length < 12000) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            setState(IDLE);
                            toast("Too short, try again");
                            refresh();
                        }
                    });
                    return;
                }
                String text = null;
                String err = null;
                try {
                    text = Engine.transcribe(key, mode, data);
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String ft = text;
                final String fe = err;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        setState(IDLE);
                        if (ft == null) {
                            toast("Error: " + fe);
                        } else {
                            insert(ft);
                        }
                        refresh();
                    }
                });
            }
        }).start();
    }

    private void insert(String text) {
        String t = text + " ";
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("flow", t));
            AccessibilityNodeInfo root = getRootInActiveWindow();
            AccessibilityNodeInfo f = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (f != null) {
                if (f.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                    return;
                }
                CharSequence cur = f.getText();
                String base = (cur == null || f.isShowingHintText()) ? "" : cur.toString();
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, base + t);
                if (f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return;
                }
            }
            toast("Copied. Long-press the text box and tap Paste");
        } catch (Exception e) {
            toast("Paste failed: " + e.getMessage());
        }
    }
}
