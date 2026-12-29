package io.github.aadityauniyal.rearview.feed;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * Which hosts the server may fetch feeds from. An admin gives the URLs, and the server fetches them, so a URL that
 * names a private or local address would let whoever holds an admin session make the server reach its own network:
 * a database beside it, or a cloud's metadata service, which hands out the machine's credentials. By default only
 * hosts whose every address is public are fetched. Each fetch, and each redirect a timetable fetch follows, is
 * checked just before it is sent.
 *
 * <p>The check resolves the name, and the HTTP client resolves it again to connect, so a name whose answer changes
 * between the two (DNS rebinding) is not stopped by this alone; the deployment notes say what else to do.
 *
 * <p>Tests and local development fetch from a server on this machine; setting the system property
 * {@value #ALLOW_PRIVATE} to {@code true} lets them.
 */
public final class FeedHosts {

    /** The system property that lets feeds be fetched from private and local addresses. */
    public static final String ALLOW_PRIVATE = "rearview.feeds.allowPrivateHosts";

    /** A check made before each request is sent. */
    @FunctionalInterface
    public interface Check {

        /** Throws if the server must not send a request to this URL. */
        void check(URI url) throws IOException;
    }

    private FeedHosts() {
    }

    /** Refuses any URL whose host has an address that is not public. */
    public static Check publicOnly() {
        return FeedHosts::requirePublic;
    }

    /** Lets every URL through. */
    public static Check any() {
        return url -> {
        };
    }

    /** {@link #publicOnly()}, unless the system property {@value #ALLOW_PRIVATE} is {@code true}. */
    public static Check configured() {
        return Boolean.getBoolean(ALLOW_PRIVATE) ? any() : publicOnly();
    }

    private static void requirePublic(URI url) throws IOException {
        String host = url.getHost();
        if (host == null || host.isEmpty()) {
            throw new IOException("the URL names no host");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new IOException("the host " + host + " cannot be found");
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new IOException("the host " + host + " is a private or local address; RearView only fetches "
                        + "feeds from public addresses");
            }
        }
    }

    /** Whether an address is one the public internet routes to anyone. */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return first != 0                                     // 0.0.0.0/8, "this network"
                    && !(first == 100 && (second & 0xc0) == 64)   // 100.64.0.0/10, carrier-grade NAT
                    && !(first == 192 && second == 0 && (b[2] & 0xff) == 0) // 192.0.0.0/24, protocol assignments
                    && !(first == 198 && (second & 0xfe) == 18)   // 198.18.0.0/15, benchmarking
                    && first < 240;                               // 240.0.0.0/4, reserved, and broadcast
        }
        if (address instanceof Inet6Address) {
            int first = b[0] & 0xff;
            if ((first & 0xfe) == 0xfc) {
                return false;                                     // fc00::/7, unique local
            }
            if (isMappedOrCompatible(b) || isNat64(b)) {
                // ::ffff:a.b.c.d, ::a.b.c.d and 64:ff9b::a.b.c.d carry an IPv4 address; judge that one.
                try {
                    return isPublic(InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isNat64(byte[] b) {
        if (b[0] != 0 || b[1] != 0x64 || b[2] != (byte) 0xff || b[3] != (byte) 0x9b) {
            return false;
        }
        for (int i = 4; i < 12; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMappedOrCompatible(byte[] b) {
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return (b[10] == 0 && b[11] == 0) || (b[10] == (byte) 0xff && b[11] == (byte) 0xff);
    }
}
