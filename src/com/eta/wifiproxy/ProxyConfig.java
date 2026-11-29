package com.eta.wifiproxy;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/** 已校验的手动 HTTP 代理配置。 */
final class ProxyConfig {
    private static final Pattern HOSTNAME = Pattern.compile(
            "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]+");

    final String host;
    final int port;

    private ProxyConfig(String host, int port) {
        this.host = host;
        this.port = port;
    }

    static ProxyConfig parse(String rawHost, String rawPort) {
        String host = rawHost == null ? "" : rawHost.trim();
        String portText = rawPort == null ? "" : rawPort.trim();
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (!isValidHost(host)) {
            throw new IllegalArgumentException("代理地址格式不正确");
        }
        if (portText.length() == 0) throw new IllegalArgumentException("代理端口必须是 1–65535");
        for (int i = 0; i < portText.length(); i++) {
            char digit = portText.charAt(i);
            if (digit < '0' || digit > '9') throw new IllegalArgumentException("代理端口必须是 1–65535");
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("代理端口必须是 1–65535");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("代理端口必须是 1–65535");
        }
        return new ProxyConfig(host, port);
    }

    static boolean isValidHost(String host) {
        if (host == null || host.length() == 0 || host.length() > 253
                || host.indexOf(' ') >= 0 || host.indexOf('\t') >= 0
                || host.indexOf('\n') >= 0 || host.indexOf('\r') >= 0) {
            return false;
        }
        if (host.indexOf(':') >= 0) {
            if (!IPV6.matcher(host).matches()) return false;
            try { return InetAddress.getByName(host) instanceof Inet6Address; }
            catch (UnknownHostException e) { return false; }
        }
        if (looksLikeIpv4(host)) return isIpv4(host);
        return HOSTNAME.matcher(host).matches();
    }

    private static boolean looksLikeIpv4(String host) {
        int dots = 0;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c == '.') dots++;
            else if (c < '0' || c > '9') return false;
        }
        return dots == 3;
    }

    private static boolean isIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (part.length() == 0 || part.length() > 3) return false;
            int value = 0;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') return false;
                value = value * 10 + c - '0';
            }
            if (value > 255) return false;
        }
        return true;
    }

    String asHttpProxy() {
        return host.indexOf(':') >= 0 ? "[" + host + "]:" + port : host + ":" + port;
    }
}
