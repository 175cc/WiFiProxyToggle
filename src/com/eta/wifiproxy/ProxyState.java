package com.eta.wifiproxy;

import java.util.Objects;

/** 系统 global 设置中与代理相关的状态快照。 */
final class ProxyState {
    final String host;
    final String port;
    final String exclusionList;
    final String pacUrl;
    final String httpProxy;

    ProxyState(String host, String port, String exclusionList, String pacUrl, String httpProxy) {
        this.host = normalize(host);
        this.port = normalize(port);
        this.exclusionList = normalize(exclusionList);
        this.pacUrl = normalize(pacUrl);
        this.httpProxy = normalize(httpProxy);
    }

    static ProxyState parse(String output) {
        String frame = output == null ? "" : output.replace("\r\n", "\n");
        if (!frame.endsWith("\n") || frame.indexOf('\r') >= 0)
            throw new IllegalArgumentException("系统状态行边界无效");
        // Drop one record terminator, not the empty fifth field immediately before it.
        String[] lines = frame.substring(0, frame.length() - 1).split("\n", -1);
        if (lines.length != 5) throw new IllegalArgumentException("系统状态应恰有五行");
        return new ProxyState(lines[0], lines[1], lines[2], lines[3], lines[4]);
    }

    boolean matches(ProxyState other) {
        return other != null && Objects.equals(host, other.host) && Objects.equals(port, other.port)
                && Objects.equals(exclusionList, other.exclusionList) && Objects.equals(pacUrl, other.pacUrl)
                && Objects.equals(httpProxy, other.httpProxy);
    }

    boolean matchesManual(ProxyConfig config) {
        return config != null && config.host.equals(host)
                && String.valueOf(config.port).equals(port)
                && config.asHttpProxy().equals(httpProxy)
                && isBlank(pacUrl);
    }

    boolean isDisabled() {
        return isBlank(host) && (isBlank(port) || "0".equals(port))
                && (isBlank(httpProxy) || ":0".equals(httpProxy)) && isBlank(pacUrl);
    }

    static boolean isBlank(String value) { return value == null || value.length() == 0; }

    static String normalize(String value) {
        if (value == null) return null;
        String result = value.trim();
        return "null".equalsIgnoreCase(result) ? null : result;
    }
}
