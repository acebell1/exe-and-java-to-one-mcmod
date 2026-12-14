import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.discovery.DirectoryModCandidateFinder;
import net.fabricmc.loader.impl.discovery.ModCandidateImpl;
import net.fabricmc.loader.impl.discovery.ModDiscoverer;
import net.fabricmc.loader.impl.discovery.ModResolver;
import net.fabricmc.loader.impl.game.GameProvider;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.fabricmc.loader.impl.metadata.DependencyOverrides;
import net.fabricmc.loader.impl.metadata.VersionOverrides;

// Optional integration check for Fabric Loader 0.16.14. Only the game and launcher are stand-ins.
public class FabricSmoke {
    private static <T> T stub(Class<T> type, Map<String, Object> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (!answers.containsKey(method.getName())) throw new AssertionError(method);
                    return answers.get(method.getName());
                }));
    }

    private static Path input(Path dir, String id) throws Exception {
        Path jar = dir.resolve(id + ".jar");
        try (var zip = new JarOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new JarEntry("fabric.mod.json"));
            zip.write("""
                    {"schemaVersion":1,"id":"%s","version":"1.0.0","environment":"client"}
                    """.formatted(id).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("fabric-smoke");
        try {
            Path mods = Files.createDirectory(dir.resolve("mods"));
            FabricBundle.build(List.of(input(dir, "first_demo"), input(dir, "second_demo")), mods.resolve("both.jar"));
            FabricLauncherBase.setLauncher(stub(FabricLauncher.class, Map.of(
                    "getEnvironmentType", EnvType.CLIENT, "isDevelopment", false)));
            var loader = FabricLoaderImpl.INSTANCE;
            loader.setGameProvider(stub(GameProvider.class, Map.of(
                    "getLaunchDirectory", dir, "getBuiltinMods", List.of())));
            var discoverer = new ModDiscoverer(new VersionOverrides(), new DependencyOverrides(dir));
            discoverer.addCandidateFinder(new DirectoryModCandidateFinder(mods, false));
            Map<String, Set<ModCandidateImpl>> disabled = new HashMap<>();
            var found = discoverer.discoverMods(loader, disabled);
            var resolved = ModResolver.resolve(found, EnvType.CLIENT, disabled);
            var nested = resolved.stream().filter(m -> !m.isRoot()).map(ModCandidateImpl::getId).sorted().toList();
            if (!nested.equals(List.of("first_demo", "second_demo"))) throw new AssertionError(nested);
            System.out.println("Fabric resolved both nested mods from one JAR: " + nested);
        } finally {
            try (var files = Files.walk(dir)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }
}
