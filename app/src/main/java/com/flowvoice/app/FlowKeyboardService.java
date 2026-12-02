package com.flowvoice.app;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public class FlowKeyboardService extends InputMethodService {

    private static final int IDLE = 0;
    private static final int REC = 1;
    private static final int BUSY = 2;
    private static final String[] MODELS = {"gemini-2.5-flash", "gemini-flash-latest", "gemini-2.0-flash"};
    private static final String[] MODE_NAMES = {"Clean", "Pro", "Casual", "Raw"};

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int state = IDLE;
    private volatile int sessionId = 0;
    private TextView status;
    private Button mic;
    private Button modeBtn;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("flow", MODE_PRIVATE);
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    private GradientDrawable round(String color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(color));
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Button small(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setBackground(round("#2A2A3F", 14));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams lp(float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), weight);
        p.setMargins(dp(3), 0, dp(3), 0);
        return p;
    }

    @Override
    public View onCreateInputView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#14141F"));
        root.setPadding(dp(10), dp(10), dp(10), dp(10));

        status = new TextView(this);
        status.setText("Tap the mic and start talking");
        status.setTextColor(Color.parseColor("#B8B8D0"));
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        root.addView(status, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        mic = new Button(this);
        mic.setAllCaps(false);
        mic.setTextColor(Color.WHITE);
        mic.setTextSize(18);
        mic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72));
        mlp.topMargin = dp(8);
        mlp.bottomMargin = dp(8);
        root.addView(mic, mlp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        row.addView(small("\uD83C\uDF10", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.showInputMethodPicker();
            }
        }), lp(1f));

        modeBtn = small(MODE_NAMES[prefs().getInt("mode", 0)], new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int m = (prefs().getInt("mode", 0) + 1) % MODE_NAMES.length;
                prefs().edit().putInt("mode", m).apply();
                modeBtn.setText(MODE_NAMES[m]);
                setStatus("Style: " + MODE_NAMES[m]);
            }
        });
        row.addView(modeBtn, lp(1.3f));

        row.addView(small("space", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InputConnection ic = getCurrentInputConnection();
                if (ic != null) {
                    ic.commitText(" ", 1);
                }
            }
        }), lp(2f));

        row.addView(small("\u232B", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InputConnection ic = getCurrentInputConnection();
                if (ic == null) {
                    return;
                }
                CharSequence sel = ic.getSelectedText(0);
                if (sel != null && sel.length() > 0) {
                    ic.commitText("", 1);
                } else {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
                }
            }
        }), lp(1f));

        row.addView(small("\u21B5", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sendDefaultEditorAction(true)) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
                }
            }
        }), lp(1f));

        root.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        setState(IDLE);
        return root;
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        if (state == REC) {
            sessionId++;
            setState(IDLE);
            setStatus("Cancelled");
        }
    }

    private void setStatus(String s) {
        if (status != null) {
            status.setText(s);
        }
    }

    private void setState(int s) {
        state = s;
        if (mic == null) {
            return;
        }
        if (s == IDLE) {
            mic.setText("\u25CF  Tap to speak");
            mic.setBackground(round("#6C4DFF", 36));
        } else if (s == REC) {
            mic.setText("\u25A0  Tap to stop");
            mic.setBackground(round("#E5384B", 36));
        } else {
            mic.setText("Thinking...");
            mic.setBackground(round("#555570", 36));
        }
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private void toggle() {
        if (state == BUSY) {
            return;
        }
        if (state == IDLE) {
            startRec();
        } else {
            setState(BUSY);
            setStatus("Transcribing...");
        }
    }

    private String buildPrompt() {
        int mode = prefs().getInt("mode", 0);
        String base = "You are a dictation engine. Transcribe the speech in this audio and output ONLY the final text, with no quotes and no commentary. If there is no speech, output nothing. ";
        if (mode == 3) {
            return base + "Transcribe exactly word for word with punctuation. Keep filler words.";
        }
        String clean = "Remove filler words (um, uh, like, you know) and false starts. If the speaker corrects themselves, keep only the final version. Add correct punctuation and capitalization. Format spoken lists as lists when clearly intended. Keep the speaker's language. ";
        if (mode == 1) {
            return base + clean + "Also rewrite the text in polished, professional, concise wording.";
        }
        if (mode == 2) {
            return base + clean + "Also rewrite the text in a friendly, casual, natural tone.";
        }
        return base + clean + "Keep the speaker's own wording.";
    }

    private void startRec() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus("Allow the microphone in the Flow Voice app");
            openApp();
            return;
        }
        final String key = prefs().getString("key", "").trim();
        if (key.isEmpty()) {
            setStatus("Add your Gemini API key in the Flow Voice app");
            openApp();
            return;
        }
        final int sr = 16000;
        int min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            min = 4096;
        }
        AudioRecord r = null;
        try {
            r = new AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4);
        } catch (Exception e) {
            r = null;
        }
        if (r == null || r.getState() != AudioRecord.STATE_INITIALIZED) {
            if (r != null) {
                r.release();
            }
            setStatus("Could not open the microphone");
            return;
        }
        final AudioRecord rec = r;
        final int session = ++sessionId;
        rec.startRecording();
        setState(REC);
        setStatus("Listening... tap again to finish");

        new Thread(new Runnable() {
            @Override
            public void run() {
                ByteArrayOutputStream pcm = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                long max = 16000L * 2L * 240L;
                while (state == REC && session == sessionId) {
                    int n = rec.read(b, 0, b.length);
                    if (n > 0) {
                        pcm.write(b, 0, n);
                        if (pcm.size() > max) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (state == REC && session == sessionId) {
                                        setState(BUSY);
                                        setStatus("Transcribing...");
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

                if (session != sessionId) {
                    return;
                }
                byte[] data = pcm.toByteArray();
                if (data.length < 16000) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            setState(IDLE);
                            setStatus("Too short, try again");
                        }
                    });
                    return;
                }
                String text = null;
                String err = null;
                try {
                    text = transcribe(key, wav(data));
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
                            setStatus("Error: " + fe);
                            return;
                        }
                        InputConnection ic = getCurrentInputConnection();
                        if (ic != null) {
                            ic.commitText(ft + " ", 1);
                            setStatus("Done. Tap the mic to talk again");
                        } else {
                            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(ClipData.newPlainText("flow", ft));
                            setStatus("No text box open. Copied to clipboard");
                        }
                    }
                });
            }
        }).start();
    }

    private byte[] wav(byte[] pcm) {
        int sr = 16000;
        int ch = 1;
        int bits = 16;
        ByteBuffer bb = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        bb.putInt(36 + pcm.length);
        bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        bb.putInt(16);
        bb.putShort((short) 1);
        bb.putShort((short) ch);
        bb.putInt(sr);
        bb.putInt(sr * ch * bits / 8);
        bb.putShort((short) (ch * bits / 8));
        bb.putShort((short) bits);
        bb.put("data".getBytes(StandardCharsets.US_ASCII));
        bb.putInt(pcm.length);
        bb.put(pcm);
        return bb.array();
    }

    private String readAll(InputStream is) throws Exception {
        if (is == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        is.close();
        return out.toString("UTF-8");
    }

    private String shortMsg(String resp) {
        try {
            return new JSONObject(resp).getJSONObject("error").getString("message");
        } catch (Exception e) {
            return resp.length() > 150 ? resp.substring(0, 150) : resp;
        }
    }

    private String transcribe(String key, byte[] wavBytes) throws Exception {
        String b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP);
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", buildPrompt()));
        parts.put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "audio/wav").put("data", b64)));
        JSONObject body = new JSONObject();
        body.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
        body.put("generationConfig", new JSONObject().put("temperature", 0.2));
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

        boolean vertexFirst = key.startsWith("AQ.");
        String firstErr = null;
        for (String model : MODELS) {
            for (int attempt = 0; attempt < 2; attempt++) {
                boolean vertex = (attempt == 0) == vertexFirst;
                String u;
                if (vertex) {
                    u = "https://aiplatform.googleapis.com/v1/publishers/google/models/" + model + ":generateContent?key=" + key;
                } else {
                    u = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
                }
                HttpURLConnection c = null;
                String err = null;
                try {
                    c = (HttpURLConnection) new URL(u).openConnection();
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(40000);
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    if (!vertex) {
                        c.setRequestProperty("x-goog-api-key", key);
                    }
                    c.setFixedLengthStreamingMode(payload.length);
                    OutputStream os = c.getOutputStream();
                    os.write(payload);
                    os.close();
                    int code = c.getResponseCode();
                    String resp = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
                    if (code >= 400) {
                        err = "HTTP " + code + ": " + shortMsg(resp);
                    } else {
                        JSONObject j = new JSONObject(resp);
                        JSONArray cand = j.optJSONArray("candidates");
                        if (cand == null || cand.length() == 0) {
                            err = "No result (silence or blocked)";
                        } else {
                            JSONArray ps = cand.getJSONObject(0).getJSONObject("content").optJSONArray("parts");
                            StringBuilder sb = new StringBuilder();
                            if (ps != null) {
                                for (int i = 0; i < ps.length(); i++) {
                                    sb.append(ps.getJSONObject(i).optString("text", ""));
                                }
                            }
                            String t = sb.toString().trim();
                            if (!t.isEmpty()) {
                                return t;
                            }
                            err = "No speech detected";
                        }
                    }
                } catch (Exception e) {
                    err = e.getClass().getSimpleName() + ": " + e.getMessage();
                } finally {
                    if (c != null) {
                        c.disconnect();
                    }
                }
                if (firstErr == null && err != null) {
                    firstErr = err;
                }
            }
        }
        String out = firstErr == null ? "Unknown error" : firstErr;
        if (out.length() > 200) {
            out = out.substring(0, 200);
        }
        throw new Exception(out);
    }
}
