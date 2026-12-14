import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class ModPairTest {
    private static int checks;

    private static void check(boolean passed, String name) {
        if (!passed) throw new AssertionError(name);
        checks++;
    }

    @FunctionalInterface
    private interface Action {
        void run() throws IOException;
    }

    private static void reject(Action action, String expected) {
        try {
            action.run();
            throw new AssertionError("Expected error: " + expected);
        } catch (IOException ex) {
            check(ex.getMessage().contains(expected), ex.toString());
        }
    }

    private static Path jar(Path path, String marker, String contents) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry(marker));
            zip.write(contents.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return path;
    }

    private static Path fabric(Path path, String id, String environment) throws IOException {
        return jar(path, "fabric.mod.json", """
                {"schemaVersion":1,"id":"%s","version":"1.0.0","environment":"%s"}
                """.formatted(id, environment));
    }

    private static Path bundleTests(Path dir) throws IOException {
        Path first = fabric(dir.resolve("Мой мод.jar"), "example_one", "*");
        Path second = fabric(Files.createDirectory(dir.resolve("другие")).resolve("Мой мод.jar"), "example_two", "client");
        Path bundle = dir.resolve("Сборка.jar");
        FabricBundle.build(List.of(second, first), bundle);
        try (var zip = new ZipFile(bundle.toFile())) {
            check(zip.size() == 3, "only metadata and two jars");
            var json = JsonParser.parseString(new String(zip.getInputStream(zip.getEntry("fabric.mod.json"))
                    .readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            check(json.get("schemaVersion").getAsInt() == 1, "Fabric schema");
            check(json.get("id").getAsString().matches("modpair_[a-f0-9]{20}"), "valid id");
            check("client".equals(json.get("environment").getAsString()), "client side");
            check(!json.has("entrypoints"), "no added executable code");
            var nested = json.getAsJsonArray("jars");
            check(nested.size() == 2, "two nested mod references");
            for (int i = 0; i < 2; i++) {
                String id = List.of("example_one", "example_two").get(i);
                String file = nested.get(i).getAsJsonObject().get("file").getAsString();
                check(file.equals("META-INF/jars/" + id + ".jar"), "nested path " + id);
                check(json.getAsJsonObject("depends").get(id).getAsString().equals("*"), "required mod " + id);
                try (var data = zip.getInputStream(zip.getEntry(file))) {
                    check(Arrays.equals(data.readAllBytes(), Files.readAllBytes(i == 0 ? first : second)),
                            "unchanged nested jar " + id);
                }
            }
        }
        Path repeat = dir.resolve("Повтор.jar");
        FabricBundle.build(List.of(first, second), repeat);
        check(Files.mismatch(bundle, repeat) == -1, "reproducible regardless of order");
        reject(() -> FabricBundle.build(List.of(first), bundle), "уже существует");
        check(Files.mismatch(bundle, repeat) == -1, "no overwrite");
        reject(() -> FabricBundle.build(List.of(first), dir.resolve(".hidden.jar")), "без точки");
        reject(() -> FabricBundle.build(List.of(first), dir.resolve("Hidden.JAR")), ".jar");
        Path single = dir.resolve("Один.jar");
        FabricBundle.build(List.of(first), single);
        try (var zip = new ZipFile(single.toFile())) {
            check(zip.size() == 2, "single mod works");
        }
        Path output = dir.resolve("Не создавать.jar");
        Path duplicate = fabric(dir.resolve("duplicate.jar"), "example_one", "*");
        reject(() -> FabricBundle.build(List.of(first, duplicate), output), "Одинаковый ID");
        reject(() -> FabricBundle.build(List.of(), output), "хотя бы один");
        reject(() -> FabricBundle.build(List.of(first), dir.resolve("bad.zip")), ".jar");
        Path forge = jar(dir.resolve("forge.jar"), "META-INF/mods.toml", "data");
        reject(() -> FabricBundle.build(List.of(first, forge), output), "нет fabric.mod.json");
        Path server = fabric(dir.resolve("server.jar"), "dedicated", "server");
        reject(() -> FabricBundle.build(List.of(server), output), "клиентский");
        Path invalid = fabric(dir.resolve("invalid.jar"), "../outside", "*");
        reject(() -> FabricBundle.build(List.of(invalid), output), "идентификатор");
        jar(invalid, "fabric.mod.json", "{");
        reject(() -> FabricBundle.build(List.of(invalid), output), "Неверный fabric.mod.json");
        jar(invalid, "fabric.mod.json", "{}");
        reject(() -> FabricBundle.build(List.of(invalid), output), "Неверный fabric.mod.json");
        Files.writeString(invalid, "invalid jar");
        reject(() -> FabricBundle.build(List.of(first, invalid), output), "Повреждённый");
        check(Files.notExists(output), "no partial output");
        return bundle;
    }

    private static void test(Path dir) throws IOException {
        Path mod = bundleTests(dir);
        Path app = Files.writeString(dir.resolve("Приложение 1.EXE"), "MZ companion");
        Path launcher = Files.writeString(dir.resolve("Minecraft Launcher.exe"), "MZ launcher");
        reject(() -> FabricBundle.build(List.of(mod, app), dir.resolve("bad.jar")), "файл .jar");
        Path mods = Files.createDirectory(dir.resolve("mods"));
        Path invalid = Files.writeString(dir.resolve("bad.exe"), "bad");
        reject(() -> ModPair.prepare(mod, mods, launcher, invalid), "заголовка");
        List<List<String>> commands = new ArrayList<>();
        var plan = ModPair.prepare(mod, mods, launcher, app);
        check(Files.notExists(plan.target()), "no install during preview");
        ModPair.launch(plan, commands::add);
        check(commands.equals(List.of(List.of(launcher.toString()), List.of(app.toString()))), "both programs");
        check(Files.mismatch(mod, plan.target()) == -1, "copy mod unmodified");
        check(Files.notExists(mods.resolve(app.getFileName())), "keep exe out of mods");
        commands.clear();
        ModPair.launch(ModPair.prepare(mod, mods, launcher, null), commands::add);
        check(commands.equals(List.of(List.of(launcher.toString()))), "repeat with no companion");
        commands.clear();
        reject(() -> ModPair.launch(plan, command -> {
            commands.add(command);
            throw new IOException("launcher error");
        }), "launcher error");
        check(commands.size() == 1, "stop if launcher fails");
        commands.clear();
        Files.writeString(plan.target(), "existing");
        reject(() -> ModPair.launch(plan, commands::add), "другой файл");
        check(commands.isEmpty() && Files.readString(plan.target()).equals("existing"), "no overwrite or launch");
        reject(() -> ModPair.prepare(mod, dir, launcher, app), "папку mods");
        reject(() -> ModPair.prepare(mod, mods, launcher, launcher), "разные EXE");
        Path prism = Files.writeString(dir.resolve("PrismLauncher.exe"), "MZ prism");
        reject(() -> ModPair.prepare(mod, mods, prism, app), "instance.cfg");
        Path root = dir.resolve("instances/Сборка 1");
        Path profile = Files.createDirectories(root.resolve(".minecraft/mods"));
        Files.createFile(root.resolve("instance.cfg"));
        ModPair.launch(ModPair.prepare(mod, profile, prism, app), commands::add);
        check(commands.equals(List.of(List.of(prism.toString(), "-l", "Сборка 1"), List.of(app.toString()))),
                "Prism instance as a single argument");
    }

    public static void main(String[] args) throws IOException {
        Path temp = Files.createTempDirectory("modpair-").toAbsolutePath();
        try {
            test(temp);
            System.out.println("Passed " + checks + " checks");
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
