package dev.ohealth.bridge.util;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * Minimal su executor (zero dependencies). Used only for root-assisted actions
 * explicitly triggered from the module UI (writing config, diagnostics, force-stop).
 */
public final class SuShell {

    public static class Result {
        public final boolean success;
        public final String output;

        Result(boolean success, String output) {
            this.success = success;
            this.output = output;
        }
    }

    private SuShell() {
    }

    public static boolean available() {
        return exec("id").success;
    }

    /**
     * Execute command via su (15s default timeout).
     * @return success = process exited cleanly (exit 0); output = combined stdout+stderr (truncated)
     */
    public static Result exec(String cmd) {
        return exec(cmd, 15L);
    }

    /**
     * Execute command via su with a custom timeout in seconds.
     * Supports multi-line scripts written to stdin sequentially.
     */
    public static Result exec(String cmd, long timeoutSec) {
        Process p = null;
        try {
            p = new ProcessBuilder("su").redirectErrorStream(true).start();
            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            os.writeBytes(cmd + "\n");
            os.writeBytes("exit\n");
            os.flush();

            final Process proc = p;
            final StringBuilder out = new StringBuilder();
            Thread eater = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                        String line;
                        while ((line = r.readLine()) != null) {
                            if (out.length() < 8000) {
                                out.append(line).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            eater.setDaemon(true);
            eater.start();

            boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                p.destroy();
                return new Result(false, "timeout(" + timeoutSec + "s)\n" + out);
            }
            eater.join(1000);
            boolean ok = p.exitValue() == 0;
            return new Result(ok, out.toString());
        } catch (Throwable t) {
            if (p != null) {
                p.destroy();
            }
            return new Result(false, String.valueOf(t));
        }
    }
}
