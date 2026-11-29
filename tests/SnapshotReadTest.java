package com.eta.wifiproxy;

import android.content.SharedPreferences;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Exercise the repository, its generated shell script, and the bounded collector together. */
public final class SnapshotReadTest {
    private static final List<String> KEYS = List.of("global_http_proxy_host", "global_http_proxy_port",
            "global_http_proxy_exclusion_list", "global_proxy_pac_url", "http_proxy");
    private static final String SHIM = """
            settings() {
                printf '%s %s %s\\n' "$1" "$2" "$3" >> "$TRACE" || return 97
                [ "$#:$1:$2" = '3:get:global' ] || return 98
                case "$3" in
                    global_http_proxy_host)           v=$V0;;
                    global_http_proxy_port)           v=$V1;;
                    global_http_proxy_exclusion_list) v=$V2;;
                    global_proxy_pac_url)             v=$V3;;
                    http_proxy)                       v=$V4;;
                    *) return 99;;
                esac
                printf '%s' "$v" || return 97
                [ "$3" != "$FAIL_KEY" ] || return 23
            }
            """;
    private static final ProxyConfig TARGET = ProxyConfig.parse("proxy.invalid", "8080");
    private static int cases;

    // Even requesting a snapshot editor during an initial read failure is a test failure.
    private static final SharedPreferences PREFS = new SharedPreferences() {
        public boolean getBoolean(String k, boolean d) { return d; }
        public String getString(String k, String d) { return d; }
        public Editor edit() { throw new AssertionError("unexpected snapshot edit"); }
    };

    private static final class Fixture {
        final Path trace;
        final RootCommandRunner runner;
        final ProxyRepository repo;
        int launches;

        Fixture(Path dir, String[] records, int failAt) throws Exception {
            trace = dir.resolve("settings.trace");
            Files.writeString(trace, "");
            runner = new RootCommandRunner(command -> {
                launches++;
                ProcessBuilder b = new ProcessBuilder("/bin/sh", "-c", SHIM + command).redirectErrorStream(true);
                Map<String, String> env = b.environment();
                env.clear();
                env.put("PATH", "/dev/null"); // Builtins and the local settings function only.
                env.put("TRACE", trace.toString());
                env.put("FAIL_KEY", failAt < 0 ? "" : KEYS.get(failAt));
                for (int i = 0; i < records.length; i++) env.put("V" + i, records[i]);
                return b.start();
            });
            repo = new ProxyRepository(PREFS, runner);
        }

        void onlyReads(int n) throws Exception {
            List<String> want = new ArrayList<>();
            for (String key : KEYS.subList(0, n)) want.add("get global " + key);
            List<String> got = Files.readAllLines(trace);
            if (launches != 1 || !got.equals(want)) throw new AssertionError("unexpected launches/commands: " + launches + "/" + got);
        }
    }

    private static void accepts(Path dir, String[] records, String... expected) throws Exception {
        Fixture f = new Fixture(dir, records, -1);
        ProxyState s = f.repo.read();
        if (!Arrays.equals(expected, new String[]{s.host, s.port, s.exclusionList, s.pacUrl, s.httpProxy}))
            throw new AssertionError("five fields did not round-trip in order");
        f.onlyReads(5);
        cases++;
    }

    private static void rejects(Path dir, String[] records, int failAt, Class<?> error, String detail) throws Exception {
        for (boolean enable : new boolean[]{true, false}) {
            Fixture f = new Fixture(dir, records, failAt);
            try {
                if (enable) f.repo.enable(TARGET); else f.repo.disable();
                throw new AssertionError("accepted a failed initial read");
            } catch (IllegalArgumentException | IllegalStateException e) {
                if (!error.isInstance(e) || !e.getMessage().contains(detail)) throw new AssertionError("wrong failure", e);
            }
            f.onlyReads(failAt < 0 ? 5 : failAt + 1);
            cases++;
        }
    }

    private static void badFrame(Path dir, String... records) throws Exception {
        rejects(dir, records, -1, IllegalArgumentException.class, "");
    }

    // Wi-Fi still uses run(), not the global five-record decoder.
    private static void wifiWire(Path dir, String wire, int rc) throws Exception {
        Fixture f = new Fixture(dir, new String[]{"\r\n" + wire + "\r\n"}, -1);
        RootCommandRunner.Result r = f.runner.run("printf '%s' \"$V0\"; exit " + rc);
        if (!wire.equals(r.output) || r.exitCode != rc || r.success != (rc == 0))
            throw new AssertionError("legacy Wi-Fi frame/status changed");
        f.onlyReads(0);
        cases++;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]).toAbsolutePath();
        String[] both = {"\n", "3128\n", "*.example.invalid\n", "null\n", "\n"};
        accepts(dir, both, "", "3128", "*.example.invalid", null, "");
        accepts(dir, new String[]{"\n", "\n", "\n", "\n", "\n"}, "", "", "", "", "");
        accepts(dir, new String[]{"null\r\n", "0\r\n", "\r\n", "null\r\n", ":0\r\n"}, null, "0", "", null, ":0");

        // The failing command can emit plausible data AND exit nonzero, including on the fifth get.
        for (int i = 0; i < KEYS.size(); i++) rejects(dir, both, i, IllegalStateException.class, "退出码 23");
        badFrame(dir, "a\n", "1\n", "c\n", "d\n", "");       // Only four records.
        badFrame(dir, "a\n", "1\n", "c\n", "d\n", "last");   // No final terminator.
        badFrame(dir, "a\n", "1\n", "c\nextra\n", "d\n", "e\n");
        badFrame(dir, "a\n", "1\n", "c\n", "d\n", "\n\n");  // Extra empty record.
        badFrame(dir, "a\rb\n", "1\n", "c\n", "d\n", "e\n");

        // The first 16 KiB are a complete valid frame even in the oversized case.
        String pad = "x".repeat(16 * 1024 - 5);
        String[] cap = {"\n", "\n", "\n", "\n", pad + "\n"};
        accepts(dir, cap, "", "", "", "", pad);
        cap[4] += "x";
        rejects(dir, cap, -1, IllegalStateException.class, "截断");

        wifiWire(dir, "WIFI2|OK|" + WifiProxySpec.key("fixture") + "|" + WifiProxySpec.text("Wi-Fi") + "|" + WifiProxySpec.none().encode(), 0);
        wifiWire(dir, "WIFI2|ERR|" + WifiProxySpec.text("fixture error"), 2);
        System.out.println("SnapshotReadTest passed: " + cases + " cases");
    }
}
