package build.jenesis.module;

import module java.base;

public record SourceInfo(Path file,
                         Path root,
                         SequencedSet<String> imports,
                         SequencedMap<String, String> versions) {

    public SourceInfo file(Path file) {
        return new SourceInfo(file, root, imports, versions);
    }
}
