package be.capstan.customizer.core.merge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AutotextMerger implements FileMerger {

    @Override
    public void merge(Path remoteFile, Path localFile) throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        if (Files.isRegularFile(localFile)) {
            loadEntries(localFile, entries);
        }
        loadEntries(remoteFile, entries);

        Path parent = localFile.getParent();
        if (parent != null && !Files.isDirectory(parent)) {
            Files.createDirectories(parent);
        }
        StringBuilder sb = new StringBuilder();
        for (String line : entries.values()) {
            sb.append(line).append(System.lineSeparator());
        }
        Files.writeString(localFile, sb.toString(), StandardCharsets.UTF_8);
    }

    private void loadEntries(Path file, Map<String, String> target) throws Exception {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (String line : lines) {
            String[] fields = line.split("\t", -1);
            if (fields.length >= 2) {
                String key = fields[0] + "\t" + fields[1];
                target.put(key, line);
            }
        }
    }
}
