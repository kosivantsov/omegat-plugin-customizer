package be.capstan.customizer.bootstrap;

import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.FetchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.ResetCommand;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

/**
 * Shared remote repository synchronization helper supporting:
 * - git+https://... or https://.../*.git (via OmegaT's bundled JGit)
 * - http(s)://... (via JDK HttpClient with SHA-256 cache reuse and pruning)
 * - file:/... (local directory copy with pruning)
 */
public final class RepoSyncer {

    private RepoSyncer() {
    }

    public static boolean isGitUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.trim().toLowerCase();
        return lower.startsWith("git+") || lower.endsWith(".git") || lower.endsWith(".git/");
    }

    public static String normalizeBaseUrl(String url) {
        String trimmed = url == null ? "" : url.trim();
        if (isGitUrl(trimmed)) {
            if (trimmed.endsWith("/")) {
                return trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed;
        }
        return trimmed.endsWith("/") ? trimmed : trimmed + "/";
    }

    public static String toGitCloneUrl(String url) {
        String trimmed = url.trim();
        if (trimmed.toLowerCase().startsWith("git+")) {
            trimmed = trimmed.substring(4);
        }
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public static boolean isFileUrl(String url) {
        if (url == null) {
            return false;
        }
        return url.trim().toLowerCase().startsWith("file:");
    }

    public static void ensureDirectory(Path dir) throws IOException {
        if (dir != null && !Files.isDirectory(dir)) {
            Files.createDirectories(dir);
        }
    }

    public static Path syncGitRepo(String repoUrl, Path localRepoDir) throws Exception {
        String gitUrl = toGitCloneUrl(repoUrl);
        Path gitMeta = localRepoDir.resolve(".git");
        boolean canReuse = false;

        if (Files.isDirectory(gitMeta)) {
            try (Git git = Git.open(localRepoDir.toFile())) {
                String existingOrigin = git.getRepository().getConfig().getString("remote", "origin", "url");
                if (gitUrl.equals(existingOrigin)) {
                    canReuse = true;
                    FetchCommand fetch = git.fetch().setRemoveDeletedRefs(true);
                    trySetDepth(fetch, 1);
                    fetch.call();
                    git.reset().setMode(ResetCommand.ResetType.HARD).setRef("FETCH_HEAD").call();
                    git.clean().setCleanDirectories(true).setForce(true).call();
                }
            } catch (Exception ex) {
                canReuse = false;
            }
        }

        if (!canReuse) {
            deleteRecursively(localRepoDir);
            ensureDirectory(localRepoDir.getParent());
            CloneCommand clone = Git.cloneRepository()
                    .setURI(gitUrl)
                    .setDirectory(localRepoDir.toFile());
            trySetDepth(clone, 1);
            try (Git ignored = clone.call()) {
                // Cloned successfully
            }
        }
        return localRepoDir;
    }

    private static void trySetDepth(Object command, int depth) {
        try {
            Method m = command.getClass().getMethod("setDepth", int.class);
            m.invoke(command, depth);
        } catch (Exception ignored) {
            // Older JGit versions without shallow clone support fall back to full clone/fetch
        }
    }

    public static Path syncFileRepo(String fileUrl, Path localCacheDir) throws IOException {
        Path sourceDir = Paths.get(URI.create(normalizeBaseUrl(fileUrl)));
        if (!Files.isDirectory(sourceDir)) {
            throw new IOException("Local repository directory not found: " + sourceDir);
        }
        ensureDirectory(localCacheDir);
        Set<String> present = new HashSet<>();

        Files.walkFileTree(sourceDir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (".git".equals(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path rel = sourceDir.relativize(file);
                String relStr = rel.toString().replace('\\', '/');
                present.add(relStr);
                Path dst = localCacheDir.resolve(rel);
                ensureDirectory(dst.getParent());
                Files.copy(file, dst, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });

        pruneCache(localCacheDir, present);
        return localCacheDir;
    }

    public static Path downloadHttpFile(String baseUrl, String relPath, Path localCacheDir, String expectedSha256) throws Exception {
        Path dst = localCacheDir.resolve(relPath).normalize();
        if (!dst.startsWith(localCacheDir.toAbsolutePath().normalize())) {
            throw new SecurityException("Path escapes cache dir: " + relPath);
        }
        if (expectedSha256 != null && !expectedSha256.isEmpty() && Files.isRegularFile(dst)) {
            if (expectedSha256.equalsIgnoreCase(sha256(dst))) {
                return dst;
            }
        }
        ensureDirectory(dst.getParent());
        String fullUrl = normalizeBaseUrl(baseUrl) + encodePath(relPath);
        Path tmp = dst.resolveSibling(dst.getFileName().toString() + ".part");
        try {
            downloadHttpRaw(fullUrl, tmp);
            Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
            return dst;
        } catch (Exception ex) {
            Files.deleteIfExists(tmp);
            throw ex;
        }
    }

    public static void downloadHttpRaw(String urlString, Path target) throws Exception {
        URI uri = URI.create(urlString);
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IOException("HTTP " + resp.statusCode() + " for " + urlString);
        }
        ensureDirectory(target.getParent());
        try (InputStream in = resp.body()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void pruneCache(Path cacheDir, Set<String> keepRelPaths) throws IOException {
        if (!Files.isDirectory(cacheDir)) {
            return;
        }
        Files.walkFileTree(cacheDir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (".git".equals(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String rel = cacheDir.relativize(file).toString().replace('\\', '/');
                if (!keepRelPaths.contains(rel)) {
                    Files.deleteIfExists(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (!dir.equals(cacheDir)) {
                    try (var s = Files.list(dir)) {
                        if (s.findAny().isEmpty()) {
                            Files.deleteIfExists(dir);
                        }
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.deleteIfExists(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static String encodePath(String relPath) {
        String[] segments = relPath.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(URLEncoder.encode(segments[i], StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return sb.toString();
    }

    public static String sha256(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(Files.readAllBytes(file));
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}
