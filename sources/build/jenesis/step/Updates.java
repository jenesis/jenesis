package build.jenesis.step;

import module java.base;
import build.jenesis.Environment;
import build.jenesis.Environment.Setting;
import build.jenesis.Resolver;
import build.jenesis.SequencedProperties;

public record Updates(SequencedMap<String, String> versions) implements Serializable {

    public static final String UPDATES = "updates.properties", NAMED = "named/", CHANGED = "changed/";
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9_.+-]+");

    public static Updates ofEnvironment(Environment environment) {
        List<String> entries = environment.entries("pin.update", Setting.COMMAND);
        SequencedMap<String, String> versions = new LinkedHashMap<>();
        for (String entry : entries == null ? List.<String>of() : entries) {
            int at = entry.indexOf('@');
            String name = at < 0 ? entry : entry.substring(0, at), version = at < 0 ? "" : entry.substring(at + 1);
            List<String> segments = List.of(name.split("/", -1));
            if (segments.stream().anyMatch(String::isBlank)
                    || name.lastIndexOf(':') > (segments.size() < 3 ? -1 : name.indexOf('/'))
                    || at >= 0 && !VERSION.matcher(version).matches()) {
                throw new IllegalArgumentException("Malformed jenesis.pin.update entry '" + entry
                        + "': expected <module>, <groupId>/<artifactId> or <group>/<repository>/<coordinate>,"
                        + " optionally followed by @<version>, and a comma between entries");
            }
            String key = switch (segments.size()) {
                case 1 -> "main/module/" + name;
                case 2 -> "main/maven/" + name;
                default -> name.startsWith("maven/") ? "main/" + name : name;
            };
            String previous = versions.putIfAbsent(key, version);
            if (previous != null && !previous.equals(version)) {
                throw new IllegalArgumentException("jenesis.pin.update names " + name + " twice, "
                        + (previous.isEmpty() ? "without a version" : "at " + previous) + " and "
                        + (version.isEmpty() ? "without one" : "at " + version) + ": name it once");
            }
        }
        return new Updates(versions);
    }

    public Updates following(SequencedProperties followed) {
        SequencedMap<String, String> versions = new LinkedHashMap<>(this.versions);
        followed.forEachProperty(versions::putIfAbsent);
        return new Updates(versions);
    }

    private List<String> named(String group, String coordinate, String module) {
        String key = group + "/" + coordinate;
        return versions.sequencedKeySet().stream()
                .filter(name -> key.equals(name)
                        || key.startsWith(name + "/")
                        || module != null && name.equals(group + "/module/" + module))
                .toList();
    }

    public SequencedProperties runners(String group,
                                       SequencedMap<String, String> runners,
                                       SequencedMap<String, String> pinned,
                                       List<Path> folders) throws IOException {
        Set<String> changes = new HashSet<>();
        for (Path folder : folders) {
            Path file = folder.resolve(Dependencies.UPDATED);
            if (Files.isRegularFile(file)) {
                SequencedProperties.ofFiles(file).forEachProperty((_, change) -> changes.add(change));
            }
        }
        SequencedProperties followed = new SequencedProperties();
        runners.forEach((coordinate, version) -> {
            String pin = pinned.get(group + "/" + coordinate);
            if (version != null && pin != null && changes.contains(pin.split(" ")[0] + " " + version)) {
                followed.setProperty(group + "/" + coordinate, version);
            }
        });
        return followed;
    }

    public void agents(SequencedMap<String, String> pinned) {
        pinned.entrySet().removeIf(entry -> named(
                entry.getKey().substring(0, entry.getKey().indexOf('/')),
                entry.getKey().substring(entry.getKey().indexOf('/') + 1),
                null).stream().anyMatch(name -> {
                    String version = versions.get(name);
                    if (!version.isEmpty()) {
                        entry.setValue(version);
                    }
                    return version.isEmpty();
                }));
    }

    SequencedMap<String, String> inlined(String group, SequencedMap<String, String> pins, Set<String> roots) {
        SequencedMap<String, String> remaining = new LinkedHashMap<>(pins);
        remaining.keySet().removeIf(pin -> !named(group, "maven/" + pin, null).isEmpty()
                && roots.stream().anyMatch(root -> root.startsWith(pin + "/")));
        return remaining;
    }

    SequencedMap<String, String> released(String group,
                                          SequencedMap<String, String> pins,
                                          SequencedMap<String, String> governed,
                                          Set<String> roots,
                                          Resolver.Resolution resolution,
                                          Set<String> released,
                                          SequencedMap<String, String> selected) {
        Map<String, List<String>> children = new HashMap<>();
        UnaryOperator<String> vertex = coordinate -> resolution.vertices().containsKey(coordinate)
                ? coordinate
                : coordinate.substring(0, coordinate.lastIndexOf('/'));
        for (Resolver.Edge edge : resolution.edges()) {
            if (edge.parent() != null) {
                children.computeIfAbsent(vertex.apply(edge.parent()), _ -> new ArrayList<>())
                        .add(vertex.apply(edge.coordinate()));
            }
        }
        Queue<String> queue = new ArrayDeque<>();
        resolution.vertices().forEach((coordinate, node) -> {
            List<String> names = node.internal() ? List.of() : named(group, coordinate, node.module());
            if (names.isEmpty()) {
                return;
            }
            queue.add(coordinate);
            String bare = coordinate.substring(coordinate.indexOf('/') + 1);
            List<String> asked = names.stream()
                    .map(versions::get)
                    .filter(version -> !version.isEmpty())
                    .distinct()
                    .toList();
            if (asked.isEmpty()) {
                return;
            }
            if (asked.size() > 1) {
                throw new IllegalArgumentException("jenesis.pin.update asks for " + bare + " at "
                        + String.join(" and ", asked) + ", through the names " + String.join(" and ", names)
                        + ": name one version");
            }
            String version = asked.getFirst();
            for (String root : roots) {
                if (root.startsWith(bare + "/") && !root.equals(bare + "/" + version)) {
                    throw new IllegalArgumentException("jenesis.pin.update asks for " + bare + " at " + version
                            + ", but its declaration, as a <version> or an imported bill of materials in a pom.xml, says "
                            + root.substring(bare.length() + 1) + ": change the version there and name " + bare
                            + " without one");
                }
            }
            String key = node.module() != null && roots.contains(node.module()) ? node.module() : bare;
            selected.put(key, classifier(pins.get(key)).map(value -> value + ":" + version).orElse(version));
        });
        Set<String> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            String coordinate = queue.remove(), bare = coordinate.substring(coordinate.indexOf('/') + 1);
            Resolver.Vertex node = resolution.vertices().get(coordinate);
            if (node == null || !visited.add(coordinate)) {
                continue;
            }
            if (named(group, coordinate, node.module()).isEmpty() && (node.module() != null && roots.contains(node.module())
                    || roots.stream().anyMatch(root -> root.equals(bare) || root.startsWith(bare + "/")))) {
                continue;
            }
            released.add(bare);
            if (node.module() != null) {
                released.add(node.module());
            }
            queue.addAll(children.getOrDefault(coordinate, List.of()));
        }
        Map<String, String> modules = new HashMap<>();
        resolution.vertices().forEach((coordinate, node) -> {
            if (node.module() != null) {
                modules.put(node.module(), coordinate.substring(coordinate.indexOf('/') + 1));
            }
        });
        SequencedMap<String, String> remaining = new LinkedHashMap<>();
        pins.forEach((pin, value) -> {
            if (released.stream().noneMatch(name -> name.equals(pin) || name.startsWith(pin + "/"))) {
                remaining.put(pin, value);
                return;
            }
            String decided = governed.getOrDefault(pin, governed.get(modules.get(pin)));
            if (decided != null) {
                remaining.put(pin, value.startsWith(decided + " ") ? value : decided);
            } else {
                classifier(value).ifPresent(kept -> remaining.put(pin, kept));
            }
        });
        remaining.putAll(selected);
        return remaining;
    }

    void record(String group,
                SequencedMap<String, String> pins,
                Resolver.Resolution resolution,
                SequencedProperties updated) {
        resolution.vertices().forEach((coordinate, node) -> {
            if (node.internal()) {
                return;
            }
            String bare = coordinate.substring(coordinate.indexOf('/') + 1);
            named(group, coordinate, node.module()).forEach(name -> updated.setProperty(NAMED + name,
                    group + "/" + bare + " " + Objects.requireNonNullElse(node.resolvedVersion(), "unversioned")));
            String pin = pins.get(bare);
            if (pin == null && node.module() != null) {
                pin = pins.get(node.module());
            }
            if (pin == null || node.resolvedVersion() == null) {
                return;
            }
            String qualified = pin.split(" ")[0], version = classifier(pin)
                    .map(value -> qualified.substring(Math.min(value.length() + 1, qualified.length())))
                    .orElse(qualified);
            if (!version.isEmpty() && !version.equals(node.resolvedVersion())) {
                updated.setProperty(CHANGED + group + "/" + bare, version + " " + node.resolvedVersion());
            }
        });
    }

    private static Optional<String> classifier(String pin) {
        if (pin == null || !pin.startsWith(":")) {
            return Optional.empty();
        }
        String qualified = pin.split(" ")[0];
        int divider = qualified.indexOf(':', 1);
        return Optional.of(divider < 0 ? qualified : qualified.substring(0, divider));
    }
}
