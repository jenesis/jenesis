package build.jenesis.module;

import module java.base;

public record SourceInfo(Path file,
                         Path root,
                         String mainClass,
                         SequencedSet<String> imports,
                         SequencedMap<String, String> versions,
                         SequencedSet<Path> files,
                         SequencedSet<Path> folders) {

    public SourceInfo file(Path file) {
        return new SourceInfo(file, root, mainClass, imports, versions, files, folders);
    }
}
