package build.jenesis;

import module java.base;
import build.jenesis.module.SourceInfo;
import build.jenesis.module.SourceInfoParser;

public final class JpxAgent {

    private static final String LAUNCHER = "jdk.compiler/com.sun.tools.javac.launcher.";

    private JpxAgent() {
    }

    public static void premain(String argument) {
        String command = System.getProperty("sun.java.command", "");
        if (!command.startsWith(LAUNCHER) || command.indexOf(' ') < 0) {
            return;
        }
        Environment environment = new Environment(Make.ambient(Map.of()));
        Program program;
        try {
            boolean compile = switch (argument == null ? "" : argument) {
                case "" -> false;
                case "compile" -> true;
                default -> throw new IllegalArgumentException("Unknown argument of the jpx agent: " + argument
                        + " - name its jar alone, as -javaagent:<jar>, or as -javaagent:<jar>=compile to keep the"
                        + " classes of every source file");
            };
            program = resolve(environment, command.substring(command.indexOf(' ') + 1), compile);
        } catch (SourceProgram.CompilationException _) {
            environment.err().accept("error: compilation failed");
            System.exit(1);
            return;
        } catch (InterruptedException | ReflectiveOperationException | IOException | RuntimeException e) {
            environment.err().accept("jpx: " + (e.getMessage() == null ? e : e.getMessage()));
            System.exit(1);
            return;
        }
        if (program != null) {
            System.exit(program.run());
        }
    }

    private static Program resolve(Environment environment, String launched, boolean compile)
            throws IOException, InterruptedException, ReflectiveOperationException {
        List<String> line = List.of(ProcessHandle.current().info().arguments().orElseGet(() -> new String[0]));
        int index = 0;
        while (index < line.size() && !String.join(" ", line.subList(index, line.size())).equals(launched)) {
            index++;
        }
        boolean known = index < line.size();
        int end = launched.indexOf(".java ");
        String target = known ? line.get(index) : end < 0 ? launched : launched.substring(0, end + 5);
        Path file = Path.of(target);
        if (!target.endsWith(".java") || !Files.isRegularFile(file)) {
            return null;
        }
        Jpx jpx = Jpx.ofEnvironment(environment, PathPlacement.INFERRED);
        SourceInfo source = jpx.identify(new SourceInfoParser(Platform.ofEnvironment(environment)), file);
        List<String> missing = source.imports().stream()
                .filter(module -> ModuleLayer.boot().findModule(module).isEmpty())
                .toList();
        if (missing.isEmpty() && !compile || Files.isRegularFile(source.root().resolve("module-info.java"))) {
            return null;
        }
        if (!known && !launched.equals(target)) {
            if (missing.isEmpty()) {
                return null;
            }
            throw new IllegalStateException("This system does not tell a process its arguments, so that those of "
                    + file + " cannot be told apart - run it as jpx " + launched);
        }
        for (String property : List.of("java.class.path", "jdk.module.path")) {
            if (!Set.of("", ".").contains(System.getProperty(property, ""))) {
                if (missing.isEmpty()) {
                    return null;
                }
                throw new IllegalArgumentException(file + " imports " + String.join(", ", missing)
                        + ", which the jpx agent resolves only for a program without a path of its own, but "
                        + property + " is " + System.getProperty(property)
                        + " - leave the path out and import its modules, or add every module to it");
            }
        }
        List<String> reported = new ArrayList<>();
        Jpx.Installation installation = jpx.install(source)
                .options(known ? line.subList(0, index) : List.of())
                .err(missing.isEmpty() ? reported::add : environment.err());
        try {
            installation = jpx.compile(installation);
        } catch (IllegalArgumentException | SourceProgram.CompilationException e) {
            if (missing.isEmpty()) {
                return null;
            }
            throw e;
        }
        reported.forEach(environment.err());
        SequencedProperties properties = installation.properties();
        String modulepath = properties.getProperty("modulepath"), classpath = properties.getProperty("classpath");
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        if (classpath != null) {
            loader = new URLClassLoader(urls(installation.join(classpath)), loader);
        }
        if (modulepath != null) {
            ModuleFinder finder = ModuleFinder.of(Arrays.stream(installation.join(modulepath).split(File.pathSeparator))
                    .map(Path::of)
                    .toArray(Path[]::new));
            Set<String> roots = finder.findAll().stream()
                    .map(reference -> reference.descriptor().name())
                    .collect(Collectors.toSet());
            loader = ModuleLayer.boot()
                    .defineModulesWithOneLoader(ModuleLayer.boot().configuration()
                            .resolveAndBind(finder, ModuleFinder.of(), roots), loader)
                    .findLoader(roots.iterator().next());
        }
        loader = new SourceLoader(urls(installation.classes().toString()),
                loader,
                new CodeSource(file.toAbsolutePath().toUri().toURL(), (CodeSigner[]) null));
        System.setProperty("jdk.launcher.sourcefile", file.toAbsolutePath().toString());
        Class<?> type = Class.forName(source.mainClass(), false, loader);
        for (Class<?>[] parameters : new Class<?>[][]{{String[].class}, {}}) {
            for (Class<?> candidate = type; candidate != null; candidate = candidate.getSuperclass()) {
                for (Method method : candidate.getDeclaredMethods()) {
                    if (method.getName().equals("main")
                            && method.getReturnType() == void.class
                            && !Modifier.isPrivate(method.getModifiers())
                            && Arrays.equals(method.getParameterTypes(), parameters)) {
                        return new Program(type,
                                method,
                                known ? line.subList(index + 1, line.size()) : List.of());
                    }
                }
            }
        }
        if (missing.isEmpty()) {
            return null;
        }
        throw new IllegalArgumentException(file + " declares no main method in " + type.getName()
                + " - declare one as void main() or void main(String[])");
    }

    private static URL[] urls(String path) throws MalformedURLException {
        List<URL> urls = new ArrayList<>();
        for (String file : path.split(File.pathSeparator)) {
            urls.add(Path.of(file).toUri().toURL());
        }
        return urls.toArray(URL[]::new);
    }

    private static final class SourceLoader extends URLClassLoader {

        private final CodeSource source;

        private SourceLoader(URL[] urls, ClassLoader parent, CodeSource source) {
            super(urls, parent);
            this.source = source;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                return findResource(name.replace('.', '/') + ".class") == null
                        ? super.loadClass(name, resolve)
                        : findClass(name);
            }
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            URL resource = findResource(name.replace('.', '/') + ".class");
            if (resource == null) {
                throw new ClassNotFoundException(name);
            }
            try (InputStream in = resource.openStream()) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length, source);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    private record Program(Class<?> type, Method main, List<String> arguments) {

        private int run() {
            int code = 0;
            Thread current = Thread.currentThread();
            current.setContextClassLoader(type.getClassLoader());
            try {
                main.setAccessible(true);
                Object instance = null;
                if (!Modifier.isStatic(main.getModifiers())) {
                    Constructor<?> constructor = type.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    instance = constructor.newInstance();
                }
                main.invoke(instance, main.getParameterCount() == 0
                        ? new Object[0]
                        : new Object[]{arguments.toArray(String[]::new)});
            } catch (Throwable e) {
                Throwable thrown = e instanceof InvocationTargetException ? e.getCause() : e;
                List<StackTraceElement> trace = List.of(thrown.getStackTrace());
                int last = trace.size();
                while (last > 0 && !trace.get(last - 1).getClassName().equals(main.getDeclaringClass().getName())) {
                    last--;
                }
                if (last > 0) {
                    thrown.setStackTrace(trace.subList(0, last).toArray(StackTraceElement[]::new));
                }
                current.getUncaughtExceptionHandler().uncaughtException(current, thrown);
                code = 1;
            }
            try {
                for (Optional<Thread> running; (running = Thread.getAllStackTraces().keySet().stream()
                        .filter(thread -> thread != current && !thread.isDaemon())
                        .findFirst()).isPresent(); ) {
                    running.get().join();
                }
            } catch (InterruptedException _) {
                current.interrupt();
            }
            return code;
        }
    }
}
