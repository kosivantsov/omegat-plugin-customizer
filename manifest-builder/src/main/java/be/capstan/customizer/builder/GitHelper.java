package be.capstan.customizer.builder;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class GitHelper {

    public static final class GitResult {
        public final int exitCode;
        public final String output;

        public GitResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output.trim();
        }

        public boolean isSuccess() {
            return exitCode == 0;
        }
    }

    private GitHelper() {
    }

    public static boolean isGitAvailable() {
        GitResult res = run(null, 5, "--version");
        return res.isSuccess();
    }

    public static boolean isGitWorkingTree(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return false;
        GitResult res = run(dir, 5, "rev-parse", "--is-inside-work-tree");
        return res.isSuccess() && "true".equalsIgnoreCase(res.output);
    }

    public static String getCurrentBranch(Path dir) {
        GitResult res = run(dir, 5, "rev-parse", "--abbrev-ref", "HEAD");
        return res.isSuccess() ? res.output : "";
    }

    public static boolean hasRemote(Path dir) {
        GitResult res = run(dir, 5, "remote");
        return res.isSuccess() && !res.output.isEmpty();
    }

    public static GitResult statusPorcelain(Path dir) {
        return run(dir, 15, "status", "--porcelain");
    }

    public static GitResult statusShort(Path dir) {
        return run(dir, 15, "status", "--short");
    }

    public static GitResult stageAll(Path dir) {
        return run(dir, 30, "add", "-A");
    }

    public static GitResult commit(Path dir, String message) {
        return run(dir, 30, "commit", "-m", message);
    }

    public static GitResult push(Path dir) {
        return run(dir, 60, "push");
    }

    private static GitResult run(Path workDir, int timeoutSeconds, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (workDir != null) {
            pb.directory(workDir.toFile());
        }
        pb.redirectErrorStream(true);
        try {
            Process p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line);
                }
            }
            boolean finished = p.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return new GitResult(-1, "Git command timed out.");
            }
            return new GitResult(p.exitValue(), sb.toString());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new GitResult(-1, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }
}
