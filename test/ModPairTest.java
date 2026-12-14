import java.io.IOException;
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

    private static Path jar(Path path, String marker) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry(marker));
            zip.write("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return path;
    }

    private static void test(Path dir) throws IOException {
        Path mod = jar(dir.resolve("Мой мод.jar"), "fabric.mod.json");
        // Inert fixtures. Tests record commands and never run an executable.
        Path app = Files.writeString(dir.resolve("Приложение 1.EXE"), "MZ companion");
        Path launcher = Files.writeString(dir.resolve("Minecraft Launcher.exe"), "MZ launcher");
        Path archive = dir.resolve("Комплект.zip");
        ModPair.exportZip(mod, app, archive);
        try (var zip = new ZipFile(archive.toFile())) {
            check(zip.size() == 2, "exactly two entries");
            for (Path file : List.of(mod, app)) {
                String name = (file.equals(mod) ? "mods/" : "apps/") + file.getFileName();
                try (var data = zip.getInputStream(zip.getEntry(name))) {
                    check(Arrays.equals(data.readAllBytes(), Files.readAllBytes(file)), "unchanged " + name);
                }
            }
        }
        byte[] before = Files.readAllBytes(archive);
        reject(() -> ModPair.exportZip(mod, app, archive), "уже существует");
        check(Arrays.equals(before, Files.readAllBytes(archive)), "preserve existing archive");
        Path invalid = Files.writeString(dir.resolve("bad.exe"), "not an executable");
        Path another = dir.resolve("bad.zip");
        reject(() -> ModPair.exportZip(mod, invalid, another), "заголовка");
        Path nonMod = jar(dir.resolve("library.jar"), "Hello.class");
        reject(() -> ModPair.exportZip(nonMod, app, another), "описания мода");
        reject(() -> ModPair.exportZip(Files.writeString(nonMod, "bad"), app, another), "неверный JAR");
        check(Files.notExists(another), "no partial archive");
        if (java.io.File.separatorChar == '/') {
            Path unsafe = Files.writeString(dir.resolve("..\\name.exe"), "MZ");
            reject(() -> ModPair.exportZip(mod, unsafe, another), "Недопустимое имя");
            check(Files.notExists(another), "failed write leaves no archive");
        }
        Path mods = Files.createDirectory(dir.resolve("mods"));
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
