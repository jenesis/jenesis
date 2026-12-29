package build.jenesis.module;

import module java.base;
import module jdk.compiler;
import build.jenesis.ModuleGraph;
import build.jenesis.Platform;
import javax.lang.model.element.Modifier;
import javax.tools.ToolProvider;

public class SourceInfoParser {

    private static final String GROUP = "main";

    private final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    private final Platform platform;

    public SourceInfoParser(Platform platform) {
        this.platform = platform;
    }

    public Platform platform() {
        return platform;
    }

    public SourceInfo identify(Path source) throws IOException {
        if (!Files.isRegularFile(source)) {
            throw new IllegalArgumentException("No source file " + source + " in " + Path.of("").toAbsolutePath()
                    + ": a target ending in .java names a file, and a module whose name ends so is named with its"
                    + " version, as " + source.getFileName() + "@<version>");
        }
        Path folder = source.toAbsolutePath().normalize().getParent(), root = folder;
        String mainClass = null;
        SequencedSet<String> imports = new LinkedHashSet<>();
        SequencedSet<Path> read = new LinkedHashSet<>(), folders = new LinkedHashSet<>();
        SequencedMap<String, String> pins = new LinkedHashMap<>(), versions = new LinkedHashMap<>();
        SequencedMap<String, SequencedMap<String, String>> variants = new LinkedHashMap<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, null)) {
            JavacTask javac = (JavacTask) compiler.getTask(new PrintWriter(Writer.nullWriter()),
                    files,
                    null,
                    List.of("-proc:none", "-implicit:none"),
                    null,
                    files.getJavaFileObjects(source));
            DocTrees trees = DocTrees.instance(javac);
            List<CompilationUnitTree> units = new ArrayList<>();
            javac.addTaskListener(new TaskListener() {
                @Override
                public void finished(TaskEvent event) {
                    if (event.getKind() == TaskEvent.Kind.PARSE) {
                        units.add(event.getCompilationUnit());
                    }
                }
            });
            CompilationUnitTree named = javac.parse().iterator().next();
            if (named.getPackageName() != null) {
                Path location = Path.of(named.getPackageName().toString().replace('.', '/'));
                if (folder.endsWith(location)) {
                    for (Path _ : location) {
                        root = root.getParent();
                    }
                }
            }
            files.setLocationFromPaths(StandardLocation.CLASS_PATH, List.of());
            files.setLocationFromPaths(StandardLocation.SOURCE_PATH, List.of(root));
            javac.analyze();
            String simple = source.getFileName().toString().replaceFirst("\\.java$", "");
            List<TypeElement> types = named.getTypeDecls().stream()
                    .filter(ClassTree.class::isInstance)
                    .map(type -> (TypeElement) trees.getElement(TreePath.getPath(named, type)))
                    .filter(Objects::nonNull)
                    .toList();
            for (TypeElement type : types) {
                if (type == types.getFirst() && javac.getElements().getAllMembers(type).stream().anyMatch(member ->
                        member instanceof ExecutableElement method
                                && method.getSimpleName().contentEquals("main")
                                && !method.getModifiers().contains(Modifier.PRIVATE)
                                && (method.getParameters().isEmpty() || method.getParameters().size() == 1
                                && method.getParameters().getFirst().asType().toString().equals("java.lang.String[]")))
                        || mainClass == null && type.getSimpleName().contentEquals(simple)) {
                    mainClass = type.getQualifiedName().toString();
                }
            }
            if (mainClass == null && !types.isEmpty()) {
                mainClass = types.getFirst().getQualifiedName().toString();
            }
            for (CompilationUnitTree unit : units) {
                Path file = Path.of(unit.getSourceFile().toUri());
                read.add(file);
                folders.add(file.getParent());
                for (ImportTree tree : unit.getImports()) {
                    String name = tree.getQualifiedIdentifier().toString();
                    if (!tree.isModule() && name.endsWith(".*")) {
                        folders.add(root.resolve(name.substring(0, name.length() - 2).replace('.', '/')));
                    }
                    if (tree.isModule() && !ModuleGraph.isSystemModule(name)) {
                        imports.add(name);
                    }
                }
                refuse(trees, unit, new TreePath(unit));
                for (Tree declaration : unit.getTypeDecls()) {
                    TreePath path = TreePath.getPath(unit, declaration);
                    refuse(trees, unit, path);
                    if (declaration instanceof ClassTree type) {
                        for (Tree member : type.getMembers()) {
                            TreePath documented = new TreePath(path, member);
                            if (!(member instanceof MethodTree method) || !method.getName().contentEquals("main")) {
                                refuse(trees, unit, documented);
                            } else if (unit == named) {
                                for (UnknownBlockTagTree tag : tags(trees, documented)) {
                                    if (!tag.getTagName().equals("jenesis.pin")) {
                                        throw new IllegalArgumentException("Unsupported @" + tag.getTagName() + " in "
                                                + source + ": a source file run on its own takes @jenesis.pin alone"
                                                + " - declare a module in a module-info.java and build it as a"
                                                + " project for any other tag");
                                    }
                                    ModuleInfoParser.pin(GROUP, ModuleInfoParser.content(tag), pins, variants);
                                }
                            }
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
        return new SourceInfo(source, root, mainClass, imports, versions, read, folders);
    }

    private static void refuse(DocTrees trees, CompilationUnitTree unit, TreePath path) {
        List<UnknownBlockTagTree> misplaced = tags(trees, path);
        if (!misplaced.isEmpty()) {
            throw new IllegalArgumentException("Misplaced @" + misplaced.getFirst().getTagName() + " in "
                    + Path.of(unit.getSourceFile().toUri()).getFileName() + ": every module of a program is pinned by"
                    + " the documentation comment of the main method that is run");
        }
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
