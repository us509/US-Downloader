package com.myapp.downloader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

final class SizeEstimate {

    private SizeEstimate() {
    }

    static String text(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    static long bytes(JSONObject info, boolean audio, String format, String quality) {
        double duration = info.optDouble("duration", 0);
        String number = quality.replaceAll("[^0-9]", "");
        JSONArray formats = info.optJSONArray("formats");

        if (audio) {
            if (format.equals("WAV")) {
                return (long) (duration * 192000);
            }
            if (!number.isEmpty()) {
                return (long) (duration * Integer.parseInt(number) * 125);
            }
            if (format.equals("MP3")) {
                return (long) (duration * 245 * 125);
            }
            return bestAudio(formats, duration);
        }

        int wanted = number.isEmpty() ? Integer.MAX_VALUE : Integer.parseInt(number);
        JSONObject best = null;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; formats != null && i < formats.length(); i++) {
            JSONObject item = formats.optJSONObject(i);
            if (item == null || item.optString("vcodec", "none").equals("none")) {
                continue;
            }
            int width = item.optInt("width", 0);
            int height = item.optInt("height", 0);
            int res = width > 0 && height > 0 ? Math.min(width, height) : height;
            long score = res <= wanted ? 1000000L + res : -res;
            score *= 100000;
            if (format.equals("MP4") && item.optString("vcodec").startsWith("avc")) {
                score += 50000;
            }
            score += (long) Math.min(item.optDouble("tbr", 0), 40000);
            if (score > bestScore) {
                bestScore = score;
                best = item;
            }
        }
        if (best == null) {
            return size(info, duration);
        }
        long video = size(best, duration);
        if (video > 0 && best.optString("acodec", "none").equals("none")) {
            video += bestAudio(formats, duration);
        }
        return video;
    }

    private static long bestAudio(JSONArray formats, double duration) {
        long result = 0;
        double rate = -1;
        for (int i = 0; formats != null && i < formats.length(); i++) {
            JSONObject item = formats.optJSONObject(i);
            if (item == null || !item.optString("vcodec", "none").equals("none")
                    || item.optString("acodec", "none").equals("none")) {
                continue;
            }
            double current = item.optDouble("abr", item.optDouble("tbr", 0));
            if (current > rate) {
                rate = current;
                result = size(item, duration);
            }
        }
        return result;
    }

    private static long size(JSONObject item, double duration) {
        long exact = item.optLong("filesize", 0);
        if (exact > 0) {
            return exact;
        }
        long approx = item.optLong("filesize_approx", 0);
        if (approx > 0) {
            return approx;
        }
        return (long) (item.optDouble("tbr", 0) * 125 * duration);
    }
}
