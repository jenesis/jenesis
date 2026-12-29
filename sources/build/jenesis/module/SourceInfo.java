package build.jenesis.module;

import module java.base;

public record SourceInfo(Path file, SequencedSet<String> imports, SequencedMap<String, String> versions) {

    public SourceInfo file(Path file) {
        return new SourceInfo(file, imports, versions);
    }
}
