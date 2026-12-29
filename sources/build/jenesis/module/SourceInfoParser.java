package build.jenesis.module;

import module java.base;
import module jdk.compiler;
import build.jenesis.ModuleGraph;
import build.jenesis.Platform;
import javax.tools.ToolProvider;

public class SourceInfoParser {

    private static final String GROUP = "main";

    private final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    private final Platform platform;

    public SourceInfoParser(Platform platform) {
        this.platform = platform;
    }

    public SourceInfo identify(Path source) throws IOException {
        if (!Files.isRegularFile(source)) {
            throw new IllegalArgumentException("No source file " + source + " in " + Path.of("").toAbsolutePath()
                    + ": a target ending in .java names a file, and a module whose name ends so is named with its"
                    + " version, as " + source.getFileName() + "@<version>");
        }
        SequencedSet<String> imports = new LinkedHashSet<>();
        SequencedMap<String, String> pins = new LinkedHashMap<>(), versions = new LinkedHashMap<>();
        SequencedMap<String, SequencedMap<String, String>> variants = new LinkedHashMap<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, null)) {
            JavacTask javac = (JavacTask) compiler.getTask(new PrintWriter(Writer.nullWriter()),
                    files,
                    null,
                    null,
                    null,
                    files.getJavaFileObjects(source));
            DocTrees trees = DocTrees.instance(javac);
            for (CompilationUnitTree unit : javac.parse()) {
                for (ImportTree tree : unit.getImports()) {
                    String name = tree.getQualifiedIdentifier().toString();
                    if (tree.isModule() && !ModuleGraph.isSystemModule(name)) {
                        imports.add(name);
                    }
                }
                for (UnknownBlockTagTree tag : tags(trees, new TreePath(unit))) {
                    if (!tag.getTagName().equals("jenesis.pin")) {
                        throw new IllegalArgumentException("Unsupported @" + tag.getTagName() + " in " + source
                                + ": a source file run on its own takes @jenesis.pin alone - declare a module in a"
                                + " module-info.java and build it as a project for any other tag");
                    }
                    ModuleInfoParser.pin(GROUP, ModuleInfoParser.content(tag), pins, variants);
                }
                for (Tree declaration : unit.getTypeDecls()) {
                    TreePath path = TreePath.getPath(unit, declaration);
                    List<TreePath> paths = new ArrayList<>(List.of(path));
                    if (declaration instanceof ClassTree type) {
                        type.getMembers().forEach(member -> paths.add(new TreePath(path, member)));
                    }
                    for (TreePath documented : paths) {
                        List<UnknownBlockTagTree> misplaced = tags(trees, documented);
                        if (!misplaced.isEmpty()) {
                            throw new IllegalArgumentException("Misplaced @" + misplaced.getFirst().getTagName()
                                    + " in " + source + ": a source file is pinned by the documentation comment"
                                    + " above its first import");
                        }
                    }
                }
            }
        }
        variants.forEach((key, variant) -> {
            String selected = platform.select(key, pins.get(key), variant);
            if (selected != null) {
                pins.put(key, selected);
            }
        });
        pins.forEach((key, version) -> {
            if (!key.startsWith(GROUP + "/")) {
                throw new IllegalArgumentException("Illegal @jenesis.pin of " + key + " in " + source
                        + ": a source file resolves the modules it imports and has no group "
                        + key.substring(0, key.indexOf('/')));
            }
            versions.put(key.substring(GROUP.length() + 1), version);
        });
        return new SourceInfo(source, imports, versions);
    }

    private static List<UnknownBlockTagTree> tags(DocTrees trees, TreePath path) {
        DocCommentTree comment = trees.getDocCommentTree(path);
        return comment == null ? List.of() : comment.getBlockTags().stream()
                .filter(UnknownBlockTagTree.class::isInstance)
                .map(UnknownBlockTagTree.class::cast)
                .filter(tag -> tag.getTagName().startsWith("jenesis."))
                .toList();
    }
}
