package com.myapp.downloader;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Second route for TikTok: asks the free tikwm.com service for a direct media link. */
final class TikTok {

    final String media;
    final String name;

    private TikTok(String media, String name) {
        this.media = media;
        this.name = name;
    }

    static TikTok find(String url, boolean audio) throws Exception {
        String api = "https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(url, "UTF-8");
        HttpURLConnection connection = (HttpURLConnection) new URL(api).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android)");
        StringBuilder body = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                connection.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                body.append(line);
            }
        } finally {
            connection.disconnect();
        }
        JSONObject reply = new JSONObject(body.toString());
        JSONObject data = reply.optJSONObject("data");
        if (reply.optInt("code", -1) != 0 || data == null) {
            throw new IOException("tikwm: " + reply.optString("msg", "jawab nahin mila"));
        }
        boolean photos = data.optJSONArray("images") != null;
        // Audio ke liye chhoti file kaafi hai, video ke liye HD.
        String media = data.optString(audio ? "play" : "hdplay");
        if (media.isEmpty()) {
            media = data.optString(audio ? "hdplay" : "play");
        }
        if (photos) {
            if (!audio) {
                throw new IOException("Yeh photo post hai, is mein video nahin");
            }
            media = data.optString("music");
        }
        if (media.isEmpty()) {
            throw new IOException("tikwm: media link nahin mila");
        }
        if (media.startsWith("/")) {
            media = "https://www.tikwm.com" + media;
        }
        String name = data.optString("title").replaceAll("[^\\p{L}\\p{M}\\p{N} _-]", "").trim();
        if (name.length() > 40) {
            name = name.substring(0, 40).trim();
        }
        return new TikTok(media, (name.isEmpty() ? "TikTok" : name) + " " + data.optString("id"));
    }
}
