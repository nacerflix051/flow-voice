package com.flowvoice.app;

import android.util.Base64;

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
import java.util.ArrayList;

final class Engine {

    private static final String[] MODELS = {"gemini-2.5-flash", "gemini-flash-latest", "gemini-2.0-flash"};
    private static volatile String good = null;

    private Engine() {
    }

    static String prompt(int mode) {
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

    static byte[] wav(byte[] pcm) {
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

    private static String readAll(InputStream is) throws Exception {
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

    private static String shortMsg(String resp) {
        try {
            return new JSONObject(resp).getJSONObject("error").getString("message");
        } catch (Exception e) {
            return resp.length() > 150 ? resp.substring(0, 150) : resp;
        }
    }

    static String transcribe(String key, int mode, byte[] pcm) throws Exception {
        String b64 = Base64.encodeToString(wav(pcm), Base64.NO_WRAP);
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", prompt(mode)));
        parts.put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "audio/wav").put("data", b64)));
        JSONArray contents = new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts));

        boolean vFirst = key.startsWith("AQ.");
        ArrayList<String> order = new ArrayList<String>();
        for (String m : MODELS) {
            order.add(m + "|" + (vFirst ? 1 : 0));
            order.add(m + "|" + (vFirst ? 0 : 1));
        }
        String g = good;
        if (g != null && order.contains(g)) {
            order.remove(g);
            order.add(0, g);
        }

        String firstErr = null;
        for (String cand : order) {
            String[] p = cand.split("\\|");
            String model = p[0];
            boolean vertex = p[1].equals("1");
            JSONObject gen = new JSONObject().put("temperature", 0.2);
            if (model.contains("2.5")) {
                gen.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
            }
            JSONObject body = new JSONObject().put("contents", contents).put("generationConfig", gen);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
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
                    JSONArray cands = j.optJSONArray("candidates");
                    if (cands == null || cands.length() == 0) {
                        err = "No result (silence or blocked)";
                    } else {
                        JSONArray ps = cands.getJSONObject(0).getJSONObject("content").optJSONArray("parts");
                        StringBuilder sb = new StringBuilder();
                        if (ps != null) {
                            for (int i = 0; i < ps.length(); i++) {
                                sb.append(ps.getJSONObject(i).optString("text", ""));
                            }
                        }
                        String t = sb.toString().trim();
                        if (!t.isEmpty()) {
                            good = cand;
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
        String out = firstErr == null ? "Unknown error" : firstErr;
        if (out.length() > 200) {
            out = out.substring(0, 200);
        }
        throw new Exception(out);
    }
}
