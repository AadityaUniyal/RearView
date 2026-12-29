package io.github.aadityauniyal.rearview.feed;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

class FeedHostsTest {

    private static InetAddress ip(String literal) throws UnknownHostException {
        // A literal is parsed, never looked up.
        return InetAddress.getByName(literal);
    }

    @Test
    void privateLocalAndReservedAddressesAreNotPublic() throws UnknownHostException {
        String[] closed = {
            "127.0.0.1", "127.8.9.10", "0.0.0.0", "0.1.2.3", "10.0.0.1", "172.16.0.1", "172.31.255.255",
            "192.168.1.1", "169.254.169.254", "100.64.0.1", "100.100.100.200", "100.127.255.255", "192.0.0.10",
            "198.18.0.1", "198.19.255.255", "224.0.0.1", "240.0.0.1", "255.255.255.255",
            "::", "::1", "fe80::1", "fc00::1", "fd00:ec2::254", "ff02::1",
            "::ffff:127.0.0.1", "::ffff:169.254.169.254", "::ffff:10.0.0.1", "::127.0.0.1", "64:ff9b::a9fe:a9fe",
        };
        for (String literal : closed) {
            assertFalse(FeedHosts.isPublic(ip(literal)), literal);
        }
    }

    @Test
    void publicAddressesArePublic() throws UnknownHostException {
        String[] open = {
            "1.1.1.1", "8.8.8.8", "100.63.255.255", "100.128.0.1", "172.15.255.255", "172.32.0.1", "192.0.2.1",
            "198.17.255.255", "198.20.0.1", "223.255.255.254", "2606:4700:4700::1111", "::ffff:8.8.8.8",
            "64:ff9b::808:808",
        };
        for (String literal : open) {
            assertTrue(FeedHosts.isPublic(ip(literal)), literal);
        }
    }

    @Test
    void publicOnlyRefusesLocalHostsAndNamesNoHost() {
        FeedHosts.Check check = FeedHosts.publicOnly();
        for (String url : new String[] {"http://127.0.0.1:8080/vp.pb", "http://localhost/vp.pb",
            "http://169.254.169.254/latest/meta-data/", "http://[::1]/x", "http://10.1.2.3/gtfs.zip",
            "http://[::ffff:7f00:1]/x"}) {
            IOException refused = assertThrows(IOException.class, () -> check.check(URI.create(url)), url);
            assertTrue(refused.getMessage().contains("private or local address"), refused.getMessage());
        }
        assertThrows(IOException.class, () -> check.check(URI.create("file:///etc/passwd")));
        assertDoesNotThrow(() -> check.check(URI.create("https://8.8.8.8/vp.pb")));
        assertDoesNotThrow(() -> FeedHosts.any().check(URI.create("http://127.0.0.1/vp.pb")));
    }
}
