package com.example.winmtr;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Primitif jaringan yang dipakai bersama oleh beberapa tool. */
final class NetProbe {
    private static final Pattern ICMP_TIME = Pattern.compile("time[=<]([0-9.]+)\\s*ms");

    private NetProbe() {
    }

    static Inet4Address resolveIpv4(String host) throws UnknownHostException {
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address instanceof Inet4Address) {
                return (Inet4Address) address;
            }
        }
        throw new UnknownHostException("Host tidak memiliki alamat IPv4.");
    }

    static String messageFor(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    static boolean isRefused(IOException e) {
        String message = e.getMessage();
        return message != null && (message.contains("refused") || message.contains("ECONNREFUSED"));
    }

    static String formatIp(int ip) {
        // DhcpInfo menyimpan IPv4 dengan oktet pertama di byte terendah.
        return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + "." + ((ip >>> 24) & 0xff);
    }

    /**
     * Mengukur RTT TCP (connect). Koneksi yang ditolak (RST) tetap dihitung sebagai
     * respons. Mengembalikan -1 jika timeout.
     */
    static double tcpPing(InetAddress target, int port, int timeoutMs) throws IOException {
        long start = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(target, port), timeoutMs);
        } catch (SocketTimeoutException e) {
            return -1;
        } catch (ConnectException e) {
            if (!isRefused(e)) {
                throw e;
            }
        }
        return elapsedMs(start);
    }

    /** Ping ICMP lewat binary ping sistem. Mengembalikan -1 jika tidak ada balasan. */
    static double icmpPing(String host) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("ping", "-c", "1", "-W", "2", host)
                .redirectErrorStream(true)
                .start();
        try {
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            process.waitFor();
            String text = output.toString();
            Matcher matcher = ICMP_TIME.matcher(text);
            if (matcher.find()) {
                return Double.parseDouble(matcher.group(1));
            }
            if (text.contains("Operation not permitted")) {
                throw new IOException("ICMP tidak diizinkan di perangkat ini");
            }
            return -1;
        } finally {
            process.destroy();
        }
    }

    private static final Pattern ICMP_FROM = Pattern.compile("[Ff]rom\\s+([0-9]{1,3}(?:\\.[0-9]{1,3}){3})");

    /** Hasil satu probe ICMP dengan TTL tertentu. address null jika tidak ada balasan. */
    static final class IcmpHop {
        final String address;
        final boolean reached;
        final double rttMs;
        final String raw;

        IcmpHop(String address, boolean reached, double rttMs, String raw) {
            this.address = address;
            this.reached = reached;
            this.rttMs = rttMs;
            this.raw = raw;
        }
    }

    /**
     * Probe ICMP dengan TTL: "ping -c 1 -t TTL host". Jika router di hop itu membalas
     * Time Exceeded, toybox ping mencetak "From <ip>" yang kita ambil sebagai alamat hop.
     * Jika tujuan membalas, baris berisi "time=". Format keluaran belum diverifikasi
     * di perangkat, jadi output mentah juga dikembalikan untuk diperiksa.
     */
    static IcmpHop icmpTraceProbe(String host, int ttl) throws IOException, InterruptedException {
        long start = System.nanoTime();
        Process process = new ProcessBuilder("ping", "-c", "1", "-t", String.valueOf(ttl), "-W", "2", host)
                .redirectErrorStream(true)
                .start();
        try {
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            process.waitFor();
            String text = output.toString();
            if (text.contains("Operation not permitted")) {
                throw new IOException("ICMP tidak diizinkan di perangkat ini");
            }
            Matcher from = ICMP_FROM.matcher(text);
            String address = from.find() ? from.group(1) : null;
            boolean reached = text.contains("time=") && !text.contains("exceeded");
            if (address == null && !reached) {
                return new IcmpHop(null, false, -1, text);
            }
            Matcher time = ICMP_TIME.matcher(text);
            double rtt = time.find() ? Double.parseDouble(time.group(1)) : elapsedMs(start);
            return new IcmpHop(address, reached, rtt, text);
        } finally {
            process.destroy();
        }
    }

    /** Hasil satu probe TTL untuk traceroute. */
    static final class ProbeResult {
        final boolean responded;
        final boolean destinationReached;
        final long millis;
        final String error;

        private ProbeResult(boolean responded, boolean destinationReached, long millis, String error) {
            this.responded = responded;
            this.destinationReached = destinationReached;
            this.millis = millis;
            this.error = error;
        }

        static ProbeResult reply(long millis, boolean destinationReached) {
            return new ProbeResult(true, destinationReached, millis, null);
        }

        static ProbeResult timeout() {
            return new ProbeResult(false, false, 0, null);
        }

        static ProbeResult failure(String error) {
            return new ProbeResult(false, false, 0, error);
        }
    }

    /** Probe TCP dengan TTL tertentu. Dipakai oleh traceroute. */
    static ProbeResult traceProbe(Inet4Address target, int ttl, int port, int timeoutMs) {
        FileDescriptor fd = null;
        long start = System.nanoTime();
        try {
            fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_STREAM, OsConstants.IPPROTO_TCP);
            Os.setsockoptInt(fd, OsConstants.IPPROTO_IP, OsConstants.IP_TTL, ttl);
            Os.fcntlInt(fd, OsConstants.F_SETFL, OsConstants.O_NONBLOCK);

            try {
                Os.connect(fd, new InetSocketAddress(target, port));
                return ProbeResult.reply(elapsedMillis(start), true);
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.ECONNREFUSED) {
                    return ProbeResult.reply(elapsedMillis(start), true);
                }
                if (e.errno != OsConstants.EINPROGRESS && e.errno != OsConstants.EALREADY) {
                    if (e.errno == OsConstants.EHOSTUNREACH || e.errno == OsConstants.ENETUNREACH) {
                        return ProbeResult.reply(elapsedMillis(start), false);
                    }
                    return ProbeResult.failure(e.getMessage());
                }
            } catch (SocketException e) {
                return ProbeResult.failure(messageFor(e));
            }

            StructPollfd pollfd = new StructPollfd();
            pollfd.fd = fd;
            pollfd.events = (short) (OsConstants.POLLOUT | OsConstants.POLLERR | OsConstants.POLLHUP);
            int ready = Os.poll(new StructPollfd[]{pollfd}, timeoutMs);
            if (ready == 0) {
                return ProbeResult.timeout();
            }

            // revents saja tidak cukup: RST dari tujuan dan ICMP dari router
            // sama-sama memberi POLLERR. Os.getsockoptInt(SO_ERROR) tidak ada di API
            // publik, jadi error tersimpan dibaca lewat connect kedua: socket yang sudah
            // gagal mengembalikan errno-nya (ECONNREFUSED, EHOSTUNREACH, ...), dan socket
            // yang tersambung mengembalikan EISCONN.
            int storedError = 0;
            try {
                Os.connect(fd, new InetSocketAddress(target, port));
            } catch (ErrnoException e) {
                storedError = e.errno;
            } catch (SocketException e) {
                return ProbeResult.failure(messageFor(e));
            }
            long millis = elapsedMillis(start);
            if (storedError == 0 || storedError == OsConstants.EISCONN
                    || storedError == OsConstants.ECONNREFUSED) {
                // Tujuan menjawab (SYN-ACK atau RST): tujuan sudah tercapai.
                return ProbeResult.reply(millis, true);
            }
            if (storedError == OsConstants.EHOSTUNREACH || storedError == OsConstants.ENETUNREACH) {
                // Router perantara mengirim ICMP error: ini respons hop.
                return ProbeResult.reply(millis, false);
            }
            if (storedError == OsConstants.ETIMEDOUT) {
                return ProbeResult.timeout();
            }
            return ProbeResult.failure("errno " + storedError);
        } catch (ErrnoException e) {
            return ProbeResult.failure(e.getMessage());
        } catch (SecurityException e) {
            return ProbeResult.failure(messageFor(e));
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (ErrnoException ignored) {
                    // Penutupan socket probe bersifat best-effort.
                }
            }
        }
    }

    /** Statistik RTT: kirim, terima, min/rata/maks, dan jitter (RFC 3550). */
    static final class RttStats {
        int sent;
        int received;
        double sum;
        double min = Double.MAX_VALUE;
        double max;
        double last = -1;
        double jitter;
        private double prev = -1;

        /** rtt negatif berarti tidak ada respons. */
        void record(double rtt) {
            sent++;
            last = rtt;
            if (rtt < 0) {
                return;
            }
            received++;
            sum += rtt;
            min = Math.min(min, rtt);
            max = Math.max(max, rtt);
            if (prev >= 0) {
                double delta = Math.abs(rtt - prev);
                jitter += (delta - jitter) / 16.0;
            }
            prev = rtt;
        }

        double avg() {
            return received == 0 ? -1 : sum / received;
        }

        double minOrNeg() {
            return received == 0 ? -1 : min;
        }

        double maxOrNeg() {
            return received == 0 ? -1 : max;
        }

        double jitterOrNeg() {
            return received < 2 ? -1 : jitter;
        }

        double lossPercent() {
            return sent == 0 ? 0 : 100.0 * (sent - received) / sent;
        }
    }

    static long elapsedMillis(long startNanos) {
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    static double elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000.0;
    }
}
