package app.mimi.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;

/** Finds the same paired library on a directly connected Wi-Fi or Ethernet subnet. */
final class LanDiscovery {
    private static final int PORT = 48527;
    private static final String PREFIX = "MIMI-LAN-1 ";
    private static final int PROBE_TIMEOUT = 550;
    private static final long RETRY_MS = 8_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ConnectivityManager connectivity;
    private final SharedPreferences prefs;
    private final Runnable routeChanged;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Route route;
    private boolean pending;
    private long nextProbe;
    private int generation;

    LanDiscovery(Context context, SharedPreferences prefs, Runnable routeChanged) {
        this.routeChanged = routeChanged;
        this.prefs = prefs;
        connectivity = context.getSystemService(ConnectivityManager.class);
        if (connectivity == null) return;
        register(NetworkCapabilities.TRANSPORT_WIFI);
        register(NetworkCapabilities.TRANSPORT_ETHERNET);
    }

    private void register(int transport) {
        connectivity.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(transport)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
                new ConnectivityManager.NetworkCallback() {
                    @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                        networkChanged(network);
                    }
                    @Override public void onLost(Network network) { networkChanged(network); }
                });
    }

    private synchronized void networkChanged(Network network) {
        if (route != null && route.localNetwork.equals(network)) {
            route = null;
            routeChanged.run();
        }
        generation++;
        nextProbe = 0;
        refresh();
    }

    synchronized void refresh() {
        if (connectivity == null || pending || SystemClock.elapsedRealtime() < nextProbe) return;
        String origin = prefs.getString("origin", ""), token = prefs.getString("token", "");
        if (!RemoteLibrary.id(origin) || !token.matches("[0-9a-f]{64}")) return;
        if (route != null && route.matches(origin, token)) return;
        pending = true;
        int attempt = generation;
        worker.execute(() -> {
            try {
                Route found = discover(origin, token);
                synchronized (this) {
                    if (found != null && attempt == generation && found.matches(
                            prefs.getString("origin", ""), prefs.getString("token", ""))) {
                        route = found;
                        routeChanged.run();
                        prefs.edit().putString("lanAddress:" + origin, found.address.getHostAddress()).apply();
                        Log.i("MimiRemote", "Verified LAN route");
                    }
                }
            } finally {
                synchronized (this) {
                    pending = false;
                    if (attempt != generation) refresh();
                    else nextProbe = SystemClock.elapsedRealtime() + RETRY_MS;
                }
            }
        });
    }

    Route current(String origin, String token) {
        refresh();
        Route local = route;
        return local != null && local.matches(origin, token) ? local : null;
    }

    synchronized void failed(Route failed) {
        if (route == failed) {
            route = null;
            nextProbe = SystemClock.elapsedRealtime() + RETRY_MS;
            routeChanged.run();
            Log.i("MimiRemote", "LAN unavailable, using paired remote route");
        }
    }

    @SuppressWarnings("deprecation")
    private Route discover(String origin, String token) {
        for (Network network : connectivity.getAllNetworks()) {
            NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
            LinkProperties properties = connectivity.getLinkProperties(network);
            if (capabilities == null || properties == null
                    || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    || !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
            for (LinkAddress link : properties.getLinkAddresses()) {
                if (!privateAddress(link.getAddress()) || link.getPrefixLength() >= 31) continue;
                for (boolean bind : new boolean[]{true, false}) {
                    try {
                        Route found = probe(network, bind, link, origin, token);
                        if (found != null) return found;
                    } catch (IOException | GeneralSecurityException | SecurityException unavailable) {
                        // VPN policies may reject binding to the physical network; try its normal routes too.
                    }
                }
            }
        }
        return null;
    }

    private Route probe(Network network, boolean bind, LinkAddress link, String origin, String token)
            throws IOException, GeneralSecurityException {
        int mask = -1 << (32 - link.getPrefixLength());
        int local = bits(link.getAddress());
        int broadcast = local | ~mask;
        byte[] nonceBytes = new byte[32];
        RANDOM.nextBytes(nonceBytes);
        String nonce = hex(nonceBytes);
        byte[] query = (PREFIX + nonce).getBytes(StandardCharsets.US_ASCII);
        try (DatagramSocket socket = new DatagramSocket(null)) {
            if (bind) network.bindSocket(socket);
            socket.bind(new InetSocketAddress(0));
            socket.setBroadcast(true);
            String previous = prefs.getString("lanAddress:" + origin, "");
            if (previous.matches("[0-9.]{7,15}")) {
                InetAddress remembered = InetAddress.getByName(previous);
                if (privateAddress(remembered) && (bits(remembered) & mask) == (local & mask)) {
                    try { socket.send(new DatagramPacket(query, query.length, remembered, PORT)); }
                    catch (IOException ignored) {}
                }
            }
            try { socket.send(new DatagramPacket(query, query.length, address(broadcast), PORT)); }
            catch (IOException ignored) {}
            long until = SystemClock.elapsedRealtime() + PROBE_TIMEOUT;
            while (SystemClock.elapsedRealtime() < until) {
                socket.setSoTimeout((int) Math.max(1, until - SystemClock.elapsedRealtime()));
                DatagramPacket packet = new DatagramPacket(new byte[180], 180);
                socket.receive(packet);
                InetAddress peer = packet.getAddress();
                if (packet.getPort() != PORT || !privateAddress(peer) || (bits(peer) & mask) != (local & mask)) continue;
                String reply = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII);
                if (!reply.startsWith(PREFIX) || !reply.substring(PREFIX.length()).matches("[0-9a-f]{64} [0-9a-f]{64}")) continue;
                String fingerprint = reply.substring(PREFIX.length(), PREFIX.length() + 64);
                byte[] mac = PinnedTls.unhex(reply.substring(PREFIX.length() + 65));
                Mac hmac = Mac.getInstance("HmacSHA256");
                hmac.init(new SecretKeySpec(PinnedTls.unhex(token), "HmacSHA256"));
                if (!MessageDigest.isEqual(mac, hmac.doFinal((nonce + "\n" + origin + "\n" + fingerprint)
                        .getBytes(StandardCharsets.US_ASCII)))) continue;
                Route candidate = new Route(network, bind, (Inet4Address) peer, origin, token, PinnedTls.unhex(fingerprint));
                HttpsURLConnection check = candidate.open("/v1/lan");
                try {
                    check.setRequestMethod("HEAD");
                    check.setReadTimeout(PROBE_TIMEOUT);
                    check.setRequestProperty("Authorization", "Bearer " + token);
                    if (check.getResponseCode() == 204) return candidate;
                } finally { check.disconnect(); }
            }
        }
        return null;
    }

    private static boolean privateAddress(InetAddress address) {
        return address instanceof Inet4Address && address.isSiteLocalAddress();
    }

    private static int bits(InetAddress address) {
        int bits = 0;
        for (byte part : address.getAddress()) bits = (bits << 8) | (part & 255);
        return bits;
    }

    private static InetAddress address(int bits) throws IOException {
        return InetAddress.getByAddress(new byte[]{(byte)(bits >>> 24), (byte)(bits >>> 16), (byte)(bits >>> 8), (byte)bits});
    }

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) value.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return value.toString();
    }

    static final class Route {
        final Network localNetwork;
        final Inet4Address address;
        private final boolean bind;
        private final String origin, token;
        private final PinnedTls tls;

        Route(Network network, boolean bind, Inet4Address address, String origin, String token, byte[] fingerprint)
                throws GeneralSecurityException {
            this.localNetwork = network;
            this.bind = bind;
            this.address = address;
            this.origin = origin;
            this.token = token;
            tls = new PinnedTls(address.getHostAddress(), fingerprint);
        }

        boolean matches(String origin, String token) { return this.origin.equals(origin) && this.token.equals(token); }

        HttpsURLConnection open(String path) throws IOException {
            URL url = new URL("https", address.getHostAddress(), PORT, path);
            HttpsURLConnection conn = (HttpsURLConnection) (bind ? localNetwork.openConnection(url, Proxy.NO_PROXY)
                    : url.openConnection(Proxy.NO_PROXY));
            tls.configure(conn);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(PROBE_TIMEOUT);
            conn.setReadTimeout(20_000);
            return conn;
        }
    }
}
