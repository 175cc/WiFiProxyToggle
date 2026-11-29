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

    Result run(String command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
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
        String output = collector.text();
        if (!finished) {
            return new Result(false, -1, output, "Root 命令超时");
        }
        if (collector.failure != null) {
            return new Result(false, process.exitValue(), output, "读取 Root 输出失败：" + collector.failure.getMessage());
        }
        return new Result(process.exitValue() == 0, process.exitValue(), output, "");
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

        String text() {
            String result = new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
            return truncated ? result + "\n[输出已截断]" : result;
        }
    }
}
