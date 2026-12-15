package com.example.winmtr;

import android.net.wifi.ScanResult;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Helper Wi-Fi: konversi frekuensi ke channel, band, lebar kanal, dan warna sinyal. */
final class WifiUtil {
    private WifiUtil() {
    }

    /** Nomor channel dari frekuensi (MHz); -1 jika tidak dikenal. */
    static int channelFor(int freq) {
        if (freq == 2484) {
            return 14;
        }
        if (freq >= 2412 && freq <= 2472) {
            return (freq - 2407) / 5;
        }
        if (freq >= 5150 && freq <= 5895) {
            return (freq - 5000) / 5;
        }
        if (freq >= 5955 && freq <= 7115) {
            return (freq - 5950) / 5;
        }
        return -1;
    }

    static String bandFor(int freq) {
        if (freq >= 2400 && freq < 2500) {
            return "2.4 GHz";
        }
        if (freq >= 5000 && freq < 5900) {
            return "5 GHz";
        }
        if (freq >= 5925 && freq < 7125) {
            return "6 GHz";
        }
        return "-";
    }

    static String widthLabel(int width) {
        if (width == ScanResult.CHANNEL_WIDTH_20MHZ) {
            return "20";
        }
        if (width == ScanResult.CHANNEL_WIDTH_40MHZ) {
            return "40";
        }
        if (width == ScanResult.CHANNEL_WIDTH_80MHZ) {
            return "80";
        }
        if (width == ScanResult.CHANNEL_WIDTH_160MHZ) {
            return "160";
        }
        return "-";
    }

    /** Warna sinyal ala WiFiman: hijau kuat, kuning sedang, merah lemah. */
    static int signalColor(int dbm) {
        if (dbm >= -67) {
            return ToolScreen.GOOD;
        }
        if (dbm >= -75) {
            return ToolScreen.WARN;
        }
        return ToolScreen.BAD;
    }

    /** Ringkasan channel: saran 2.4 GHz (1/6/11) dan jumlah AP per channel 5 GHz. */
    static String channelSummary(List<ScanResult> results) {
        int[] candidates = {1, 6, 11};
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        Map<Integer, Integer> five = new TreeMap<>();
        int count24 = 0;

        for (ScanResult r : results) {
            int ch = channelFor(r.frequency);
            if (ch <= 0) {
                continue;
            }
            if (ch <= 14) {
                count24++;
            } else if (ch >= 36 && ch <= 177) {
                Integer n = five.get(ch);
                five.put(ch, n == null ? 1 : n + 1);
            }
        }

        StringBuilder sb = new StringBuilder();
        if (count24 == 0) {
            sb.append("2.4 GHz: tidak ada AP terdeteksi");
        } else {
            for (int c : candidates) {
                int score = 0;
                for (ScanResult r : results) {
                    int ch = channelFor(r.frequency);
                    if (ch >= 1 && ch <= 14 && Math.abs(ch - c) < 5) {
                        score++;
                    }
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            sb.append("2.4 GHz: saran channel ").append(best)
                    .append(" (AP tumpang tindih: ").append(bestScore).append(")");
        }

        sb.append("\n5 GHz: ");
        if (five.isEmpty()) {
            sb.append("tidak ada AP terdeteksi");
        } else {
            int shown = 0;
            for (Map.Entry<Integer, Integer> e : five.entrySet()) {
                if (shown++ > 0) {
                    sb.append(", ");
                }
                sb.append("ch").append(e.getKey()).append(":").append(e.getValue());
                if (shown >= 8) {
                    break;
                }
            }
        }
        return sb.toString();
    }
}
