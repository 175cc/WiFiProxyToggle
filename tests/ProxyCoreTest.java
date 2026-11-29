package com.eta.wifiproxy;

/** Minimal dependency-free regression tests for proxy input and state handling. */
public final class ProxyCoreTest {
    private static int checks;

    private ProxyCoreTest() { }

    public static void main(String[] args) {
        accepts("192.0.2.10", "8080", "192.0.2.10:8080");
        accepts("proxy.example.com", "65535", "proxy.example.com:65535");
        accepts("[2001:db8::1]", "443", "[2001:db8::1]:443");
        accepts("2001:db8::1", "1", "[2001:db8::1]:1");
        rejects("", "8080");
        rejects("192.0.2.999", "8080");
        rejects("a:b", "8080");
        rejects("bad host", "8080");
        rejects("proxy.example.com;id", "8080");
        rejects("proxy.example.com", "0");
        rejects("proxy.example.com", "65536");
        rejects("proxy.example.com", "not-a-port");
        rejects("proxy.example.com", "+80");

        ProxyState normal = ProxyState.parse("null\n0\nnull\nnull\n:0\n");
        check(normal.isDisabled(), "normal disabled state detected");
        ProxyState pac = ProxyState.parse("null\n0\nnull\nhttp://pac.example/proxy.pac\n:0\n");
        check(!pac.isDisabled(), "PAC is not reported as disabled");
        ProxyState staticProxy = ProxyState.parse("proxy.example.com\n8080\n*.bypass.example\nnull\nproxy.example.com:8080\n");
        check(staticProxy.matchesManual(ProxyConfig.parse("proxy.example.com", "8080")), "manual proxy state matches");
        check(!staticProxy.matchesManual(ProxyConfig.parse("proxy.example.com", "8888")), "wrong port does not match");

        System.out.println("ProxyCoreTest passed: " + checks + " checks");
    }

    private static void accepts(String host, String port, String expected) {
        ProxyConfig config = ProxyConfig.parse(host, port);
        check(expected.equals(config.asHttpProxy()), "expected " + expected + " got " + config.asHttpProxy());
    }

    private static void rejects(String host, String port) {
        try {
            ProxyConfig.parse(host, port);
            throw new AssertionError("expected rejection for host=" + host + " port=" + port);
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks++;
    }
}
