package countuppercase;

import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.lang.module.Configuration;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ResolvedModule;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URISyntaxException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class Main {
    static final int ITERATIONS = Math.max(Integer.getInteger("iterations", 1), 1);
    static final boolean STRESS_UNLOADED = Boolean.getBoolean("unloaded");

    public static void main(String[] args) throws Exception {
        System.out.println("my loader: " + Main.class.getClassLoader());
        printLayer("my layer", Main.class.getModule().getLayer());
        printLayer("Object layer", Object.class.getModule().getLayer());
        printLayer("boot layer", ModuleLayer.boot());

        // System.out.println("STRESS_UNLOADED: " + STRESS_UNLOADED);
        String sentence = String.join(" ", args);
        for (int iter = 0; iter < ITERATIONS; iter++) {
            if (ITERATIONS != 1) {
                System.out.println("-- iteration " + (iter + 1) + " --");
            }
            long total = 0, start = System.currentTimeMillis(), last = start;
            for (int i = 1; i < 10_000_000; i++) {
                // if (STRESS_UNLOADED) {
                //     i = identity(i, null);
                // }
                total += sentence.chars().filter(Character::isUpperCase).count();
                if (i % 1_000_000 == 0) {
                    long now = System.currentTimeMillis();
                    System.out.printf("%d (%d ms)%n", i / 1_000_000, now - last);
                    last = now;
                }
            }
            System.out.printf("total: %d (%d ms)%n", total, System.currentTimeMillis() - start);
        }
    }

    private static PrintStream printLayer(String name, ModuleLayer layer) throws IOException {
        String s = layer.modules().stream()
                .map(Module::getName)
                .sorted()
                .collect(Collectors.joining(", "));
        Path dotFile = writeDotFile(name, layer);
        return System.out.printf(" %10s: %x parents=%d, dot=%s, [%s]%n", name, System.identityHashCode(layer), layer.parents().size(), dotFile, s);
    }

    private static Path writeDotFile(String name, ModuleLayer layer) throws IOException {
        Configuration configuration = layer.configuration();
        Path dotDirectory = dotOutputDirectory();
        Files.createDirectories(dotDirectory);
        Path dotFile = dotDirectory.resolve(String.format("layer-%s-%x.dot", sanitize(name), System.identityHashCode(layer)));
        Graph readsGraph = buildReadsGraph(configuration);
        Graph requiresTransitiveGraph = buildRequiresTransitiveGraph(configuration, readsGraph.nodes);
        Graph reducedGraph = readsGraph.reduce(requiresTransitiveGraph);

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(dotFile))) {
            out.printf("digraph \"%s\" {%n", name);
            out.println("  nodesep=0.5;");
            out.println("  ranksep=0.6;");
            out.println("  pencolor=transparent;");
            out.println("  node [shape=plaintext, fontcolor=\"#000000\", fontname=\"DejaVuSans\", fontsize=12, margin=\".2, .2\"];");
            out.println("  edge [penwidth=2, color=\"#a9a9a9\", arrowhead=open, arrowsize=1];");

            ArrayList<ResolvedModule> modules = configuration.modules().stream()
                    .sorted(Comparator.comparing(ResolvedModule::name))
                    .collect(Collectors.toCollection(ArrayList::new));
            for (ResolvedModule module : modules) {
                if (!reducedGraph.contains(module.name()) || reducedGraph.adjacentNodes(module.name()).isEmpty()) {
                    continue;
                }
                Set<String> requiresTransitive = module.reference().descriptor().requires().stream()
                        .filter(require -> require.modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE))
                        .map(ModuleDescriptor.Requires::name)
                        .collect(Collectors.toSet());
                for (String dependency : reducedGraph.adjacentNodes(module.name()).stream().sorted().toList()) {
                    String attributes = edgeAttributes(requiresTransitive, dependency);
                    out.printf("  \"%s\" -> \"%s\" [%s];%n", module.name(), dependency, attributes);
                }
            }

            out.println("}");
        }
        return dotFile;
    }

    private static Path dotOutputDirectory() throws IOException {
        try {
            Path codeSource = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return codeSource.getParent().resolveSibling("dot");
        } catch (URISyntaxException e) {
            throw new IOException("Failed to determine dot output directory", e);
        }
    }

    private static String edgeAttributes(Set<String> requiresTransitive, String dependency) {
        if (dependency.equals("java.base")) {
            return "color=\"#dddddd\"";
        }
        if (requiresTransitive.contains(dependency)) {
            return "";
        }
        return "style=\"dashed\"";
    }

    private static String sanitize(String name) {
        return name.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-)|(-$)", "");
    }

    private static Graph buildReadsGraph(Configuration configuration) {
        Graph.Builder builder = new Graph.Builder();
        configuration.modules().forEach(module -> {
            builder.addNode(module.name());
            module.reads().stream()
                    .map(ResolvedModule::name)
                    .forEach(dependency -> builder.addEdge(module.name(), dependency));
        });
        return builder.build();
    }

    private static Graph buildRequiresTransitiveGraph(Configuration configuration, Set<String> roots) {
        ArrayDeque<String> deque = new ArrayDeque<>(roots);
        Set<String> visited = new HashSet<>();
        Graph.Builder builder = new Graph.Builder();

        while (!deque.isEmpty()) {
            String moduleName = deque.pop();
            if (!visited.add(moduleName)) {
                continue;
            }
            builder.addNode(moduleName);
            configuration.findModule(moduleName).ifPresent(module -> module.reference().descriptor().requires().stream()
                    .filter(require -> require.modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE)
                            || require.name().equals("java.base"))
                    .map(ModuleDescriptor.Requires::name)
                    .forEach(dependency -> {
                        deque.add(dependency);
                        builder.addEdge(moduleName, dependency);
                    }));
        }

        return builder.build().reduce();
    }

    private static final class Graph {
        private final Set<String> nodes;
        private final Map<String, Set<String>> edges;

        private Graph(Set<String> nodes, Map<String, Set<String>> edges) {
            this.nodes = Set.copyOf(nodes);
            Map<String, Set<String>> copy = new HashMap<>();
            edges.forEach((source, targets) -> copy.put(source, Set.copyOf(targets)));
            this.edges = Map.copyOf(copy);
        }

        private boolean contains(String node) {
            return nodes.contains(node);
        }

        private Set<String> adjacentNodes(String node) {
            return edges.getOrDefault(node, Set.of());
        }

        private Graph reduce() {
            Builder builder = new Builder();
            nodes.forEach(source -> {
                builder.addNode(source);
                adjacentNodes(source).stream()
                        .filter(target -> !pathExists(source, target, false))
                        .forEach(target -> builder.addEdge(source, target));
            });
            return builder.build();
        }

        private Graph reduce(Graph preservedGraph) {
            Builder builder = new Builder();
            nodes.forEach(source -> {
                builder.addNode(source);
                adjacentNodes(source).stream()
                        .filter(target -> !preservedGraph.pathExists(source, target, true) && !pathExists(source, target, false))
                        .forEach(target -> builder.addEdge(source, target));
            });
            preservedGraph.edges.keySet().forEach(source -> preservedGraph.adjacentNodes(source).stream()
                    .filter(target -> adjacentNodes(source).contains(target))
                    .forEach(target -> builder.addEdge(source, target)));
            return builder.build().reduce();
        }

        private boolean pathExists(String source, String target, boolean includeAdjacent) {
            if (!nodes.contains(source) || !nodes.contains(target)) {
                return false;
            }
            if (includeAdjacent && adjacentNodes(source).contains(target)) {
                return true;
            }
            ArrayDeque<String> deque = new ArrayDeque<>();
            Set<String> visited = new HashSet<>();
            deque.push(source);
            while (!deque.isEmpty()) {
                String node = deque.pop();
                if (node.equals(target)) {
                    return true;
                }
                if (!visited.add(node)) {
                    continue;
                }
                adjacentNodes(node).stream()
                        .filter(next -> includeAdjacent || !Objects.equals(node, source) || !Objects.equals(next, target))
                        .forEach(deque::push);
            }
            return false;
        }

        private static final class Builder {
            private final Set<String> nodes = new HashSet<>();
            private final Map<String, Set<String>> edges = new HashMap<>();

            private void addNode(String node) {
                if (nodes.add(node)) {
                    edges.computeIfAbsent(node, _unused -> new HashSet<>());
                }
            }

            private void addEdge(String source, String target) {
                addNode(source);
                addNode(target);
                edges.get(source).add(target);
            }

            private Graph build() {
                return new Graph(nodes, edges);
            }
        }
    }

    static void printSystemProperties() {
        System.getProperties().stringPropertyNames().stream().sorted()
                        .forEach(n -> System.out.printf("%s -> %s%n", n, System.getProperty(n)));
    }

    static int identity(int i, Unloaded ignore) {
        return i;
    }

    static class Unloaded {
    }
}
