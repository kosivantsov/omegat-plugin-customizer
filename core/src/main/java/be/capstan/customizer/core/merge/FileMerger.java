package be.capstan.customizer.core.merge;

import java.nio.file.Path;

public interface FileMerger {
    void merge(Path remoteFile, Path localFile) throws Exception;
}
