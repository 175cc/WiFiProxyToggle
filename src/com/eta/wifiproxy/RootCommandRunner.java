package com.eta.wifiproxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** 有超时、输出上限和进程回收的 su 命令执行器。 */
final class RootCommandRunner {
    private static final long TIMEOUT_SECONDS = 12;
    private static final int MAX_OUTPUT_BYTES = 16 * 1024;

    interface Launcher { Process start(String command) throws IOException; }
    private final Launcher launcher;

    RootCommandRunner() {
        this(command -> new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start());
    }

    RootCommandRunner(Launcher launcher) { this.launcher = launcher; }

    Result run(String command) throws IOException, InterruptedException {
        return run(command, false);
    }

    // Only the global snapshot uses LF-framed records. Keep the other callers' display output.
    Result runSnapshot(String command) throws IOException, InterruptedException {
        return run(command, true);
    }

    private Result run(String command, boolean snapshot) throws IOException, InterruptedException {
        Process process = launcher.start(command);
        Collector collector = new Collector(process.getInputStream());
        Thread reader = new Thread(collector, "proxy-root-output");
        reader.setDaemon(true);
        reader.start();

        boolean finished;
        try {
            finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            reader.interrupt();
            throw e;
        }
        if (!finished) {
            process.destroyForcibly();
            process.waitFor(2, TimeUnit.SECONDS);
        }
        reader.join(2000);
        String output = snapshot ? "" : collector.text();
        if (!finished) {
            return new Result(false, -1, output, "Root 命令超时");
        }
        int exitCode = process.exitValue();
        if (snapshot && reader.isAlive()) {
            return new Result(false, exitCode, "", "系统状态输出未读完");
        }
        if (collector.failure != null) {
            return new Result(false, exitCode, output, "读取 Root 输出失败：" + collector.failure.getMessage());
        }
        if (snapshot && collector.truncated) {
            return new Result(false, exitCode, "", "系统状态输出已截断");
        }
        if (snapshot && exitCode == 0) output = collector.rawText();
        return new Result(exitCode == 0, exitCode, output, "");
    }

    static final class Result {
        final boolean success;
        final int exitCode;
        final String output;
        final String error;

        Result(boolean success, int exitCode, String output, String error) {
            this.success = success;
            this.exitCode = exitCode;
            this.output = output;
            this.error = error;
        }
    }

    private static final class Collector implements Runnable {
        private final InputStream stream;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        volatile IOException failure;
        volatile boolean truncated;

        Collector(InputStream stream) { this.stream = stream; }

        @Override public void run() {
            byte[] buffer = new byte[1024];
            try (InputStream input = stream) {
                int n;
                while ((n = input.read(buffer)) != -1) {
                    int room = MAX_OUTPUT_BYTES - bytes.size();
                    if (room > 0) bytes.write(buffer, 0, Math.min(room, n));
                    if (n > room) truncated = true;
                }
            } catch (IOException e) {
                failure = e;
            }
        }

        String rawText() { return new String(bytes.toByteArray(), StandardCharsets.UTF_8); }

        String text() {
            String result = rawText().trim();
            return truncated ? result + "\n[输出已截断]" : result;
        }
    }
}
