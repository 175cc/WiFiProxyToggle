package com.eta.wifiproxy;

import android.content.SharedPreferences;

/** 管理全局手动代理，并在停用时恢复启用前的完整设置快照。 */
final class ProxyRepository {
    private static final String[] KEYS = {
            "global_http_proxy_host", "global_http_proxy_port",
            "global_http_proxy_exclusion_list", "global_proxy_pac_url", "http_proxy"
    };
    private static final String[] PREF_KEYS = {"saved_host", "saved_port", "saved_exclusion", "saved_pac", "saved_http_proxy"};
    private final SharedPreferences preferences;
    private final RootCommandRunner root;

    ProxyRepository(SharedPreferences preferences) { this(preferences, new RootCommandRunner()); }

    ProxyRepository(SharedPreferences preferences, RootCommandRunner root) {
        this.preferences = preferences;
        this.root = root;
    }

    ProxyState read() throws Exception {
        RootCommandRunner.Result result = root.runSnapshot(readScript());
        if (!result.success) throw commandError("读取系统代理状态失败", result);
        return ProxyState.parse(result.output);
    }

    ProxyState enable(ProxyConfig config) throws Exception {
        ProxyState before = read();
        boolean hadSnapshot = preferences.getBoolean("snapshot_active", false);
        if (before.matchesManual(config)) {
            if (!hadSnapshot && !saveSnapshot(before)) throw new IllegalStateException("无法保存原代理设置");
            return before;
        }
        if (!hadSnapshot && !saveSnapshot(before)) throw new IllegalStateException("无法保存原代理设置，未执行切换");

        String script = "settings put global global_http_proxy_host " + quote(config.host)
                + " && settings put global global_http_proxy_port " + quote(String.valueOf(config.port))
                + " && settings put global global_proxy_pac_url ''"
                + " && settings put global http_proxy " + quote(config.asHttpProxy())
                + " && printf 'OK\\n'";
        try {
            runWrite("设置系统代理失败", script);
            ProxyState after = read();
            if (!after.matchesManual(config)) throw new IllegalStateException("系统读回状态与目标配置不一致");
            return after;
        } catch (Exception failure) {
            try {
                restore(before);
                if (!hadSnapshot) clearSnapshot();
            } catch (Exception rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    ProxyState disable() throws Exception {
        ProxyState current = read();
        boolean hadSnapshot = preferences.getBoolean("snapshot_active", false);
        if (hadSnapshot) {
            ProxyState target = readSnapshot();
            restore(target);
            ProxyState after = read();
            if (!target.matches(after)) throw new IllegalStateException("系统读回状态与预期恢复状态不一致");
            clearSnapshot();
            return after;
        }

        if (manualProxyIsDisabled(current)) return current;
        if (!saveSnapshot(current)) throw new IllegalStateException("无法保存当前代理设置，未执行关闭");
        ProxyState after;
        try {
            String script = "settings put global global_http_proxy_host ''"
                    + " && settings put global global_http_proxy_port 0"
                    + " && settings put global http_proxy ':0'"
                    + " && printf 'OK\\n'";
            runWrite("关闭手动代理失败", script);
            after = read();
            if (!manualProxyIsDisabled(after)
                    || !sameNullable(current.pacUrl, after.pacUrl)
                    || !sameNullable(current.exclusionList, after.exclusionList)) {
                throw new IllegalStateException("系统读回状态与预期关闭状态不一致");
            }
        } catch (Exception failure) {
            try {
                restore(current);
                clearSnapshot();
            } catch (Exception rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
        clearSnapshot();
        return after;
    }

    private static boolean manualProxyIsDisabled(ProxyState state) {
        return ProxyState.isBlank(state.host)
                && (ProxyState.isBlank(state.port) || "0".equals(state.port))
                && (ProxyState.isBlank(state.httpProxy) || ":0".equals(state.httpProxy));
    }

    private void restore(ProxyState state) throws Exception {
        StringBuilder script = new StringBuilder();
        for (int i = 0; i < KEYS.length; i++) {
            if (script.length() > 0) script.append(" && ");
            if (stateValue(state, i) == null) {
                script.append("settings delete global ").append(KEYS[i]);
            } else {
                script.append("settings put global ").append(KEYS[i]).append(' ')
                        .append(quote(stateValue(state, i)));
            }
        }
        script.append(" && printf 'OK\\n'");
        runWrite("恢复原代理设置失败", script.toString());
        ProxyState actual = read();
        if (!state.matches(actual)) throw new IllegalStateException("恢复后系统状态校验失败");
    }

    private boolean saveSnapshot(ProxyState state) {
        SharedPreferences.Editor editor = preferences.edit().putBoolean("snapshot_active", true);
        for (int i = 0; i < PREF_KEYS.length; i++) {
            String value = stateValue(state, i);
            editor.putBoolean(PREF_KEYS[i] + "_is_null", value == null);
            editor.putString(PREF_KEYS[i], value == null ? "" : value);
        }
        return editor.commit();
    }

    private ProxyState readSnapshot() {
        String[] values = new String[PREF_KEYS.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = preferences.getBoolean(PREF_KEYS[i] + "_is_null", true)
                    ? null : preferences.getString(PREF_KEYS[i], "");
        }
        return new ProxyState(values[0], values[1], values[2], values[3], values[4]);
    }

    private void clearSnapshot() {
        SharedPreferences.Editor editor = preferences.edit().putBoolean("snapshot_active", false);
        for (String key : PREF_KEYS) {
            editor.remove(key);
            editor.remove(key + "_is_null");
        }
        if (!editor.commit()) throw new IllegalStateException("代理已恢复，但本地快照清理失败");
    }

    private static String stateValue(ProxyState state, int index) {
        switch (index) {
            case 0: return state.host;
            case 1: return state.port;
            case 2: return state.exclusionList;
            case 3: return state.pacUrl;
            default: return state.httpProxy;
        }
    }

    private static String readScript() {
        StringBuilder script = new StringBuilder();
        for (String key : KEYS) {
            if (script.length() > 0) script.append(" && ");
            script.append("settings get global ").append(key).append(" 2>/dev/null");
        }
        return script.toString();
    }

    private void runWrite(String title, String script) throws Exception {
        RootCommandRunner.Result result = root.run(script);
        if (!result.success) throw commandError(title, result);
    }

    private static Exception commandError(String title, RootCommandRunner.Result result) {
        String detail = result.error.length() > 0 ? result.error : result.output;
        if (detail.length() == 0) detail = "退出码 " + result.exitCode;
        return new IllegalStateException(title + "：" + detail);
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\"'\"'") + "'"; }
    private static boolean sameNullable(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }
}
