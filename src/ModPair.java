import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

final class ModPair {
    private static final List<String> MOD_MARKERS = List.of(
            "fabric.mod.json", "quilt.mod.json", "META-INF/mods.toml",
            "META-INF/neoforge.mods.toml", "mcmod.info");

    private static Path file(Path path, String extension) throws IOException {
        if (path == null || !Files.isRegularFile(path) || !Files.isReadable(path)
                || !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(extension)) {
            throw new IOException("Выберите доступный файл " + extension + " — " + path);
        }
        return path.toAbsolutePath().normalize();
    }

    private static Path mod(Path path) throws IOException {
        Path jar = file(path, ".jar");
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (String marker : MOD_MARKERS) {
                ZipEntry entry = zip.getEntry(marker);
                if (entry != null && !entry.isDirectory()) return jar;
            }
        } catch (ZipException ex) {
            throw new IOException("Повреждённый или неверный JAR — " + jar, ex);
        }
        throw new IOException("В JAR нет описания мода Fabric, Quilt, Forge или NeoForge.");
    }

    private static Path exe(Path path) throws IOException {
        Path program = file(path, ".exe");
        try (var stream = Files.newInputStream(program)) {
            if (stream.read() != 'M' || stream.read() != 'Z') {
                throw new IOException("Нет заголовка Windows EXE — " + program);
            }
        }
        return program;
    }

    private static void add(ZipOutputStream zip, String directory, Path file) throws IOException {
        String name = file.getFileName().toString();
        if (name.contains("\\") || name.contains(":")) {
            throw new IOException("Недопустимое имя для архива Windows — " + name);
        }
        zip.putNextEntry(new ZipEntry(directory + "/" + name));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    // Write next to the destination and publish only a completed file. Never replace user files.
    @FunctionalInterface
    private interface Writer {
        void write(Path temporary) throws IOException;
    }

    private static void writeNew(Path target, Writer writer) throws IOException {
        if (Files.exists(target)) throw new IOException("Файл уже существует — " + target);
        Path temporary = Files.createTempFile(target.getParent(), ".modpair-", ".tmp");
        try {
            writer.write(temporary);
            Files.move(temporary, target);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void exportZip(Path jar, Path program, Path destination) throws IOException {
        Path mod = mod(jar);
        Path app = exe(program);
        Path target = destination.toAbsolutePath().normalize();
        if (!target.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("Выберите имя с расширением .zip");
        }
        writeNew(target, tmp -> {
            try (var zip = new ZipOutputStream(Files.newOutputStream(tmp))) {
                add(zip, "mods", mod);
                add(zip, "apps", app);
            }
        });
    }

    record Plan(Path mod, Path mods, Path launcher, Path companion, String instance) {
        Path target() {
            return mods.resolve(mod.getFileName());
        }
    }

    static Plan prepare(Path jar, Path directory, Path launcher, Path companion) throws IOException {
        Path mod = mod(jar);
        Path game = exe(launcher);
        Path app = companion == null ? null : exe(companion);
        if (app != null && Files.isSameFile(game, app)) {
            throw new IOException("Выберите разные EXE для лаунчера и приложения.");
        }
        if (directory == null || directory.getFileName() == null
                || !directory.getFileName().toString().equalsIgnoreCase("mods")
                || !Files.isDirectory(directory)) {
            throw new IOException("Выберите существующую папку mods нужного профиля.");
        }
        Path mods = directory.toAbsolutePath().normalize();
        String instance = null;
        if (game.getFileName().toString().equalsIgnoreCase("prismlauncher.exe")) {
            Path minecraft = mods.getParent();
            Path root = minecraft.getParent();
            if (root == null || root.getFileName() == null
                    || !List.of(".minecraft", "minecraft").contains(minecraft.getFileName().toString())
                    || !Files.isRegularFile(root.resolve("instance.cfg"))
                    || root.getFileName().toString().startsWith("-")) {
                throw new IOException("Для Prism выберите папку сборки с instance.cfg → .minecraft или minecraft → mods.");
            }
            instance = root.getFileName().toString();
        }
        return new Plan(mod, mods, game, app, instance);
    }

    @FunctionalInterface
    interface Starter {
        void start(List<String> command) throws IOException;
    }

    static void launch(Plan plan, Starter starter) throws IOException {
        Path target = plan.target();
        if (Files.exists(target)) {
            if (!Files.isRegularFile(target) || Files.mismatch(plan.mod(), target) != -1) {
                throw new IOException("В mods уже есть другой файл с таким именем. Установка отменена.\n" + target);
            }
        } else {
            writeNew(target, tmp -> {
                try (var out = Files.newOutputStream(tmp)) {
                    Files.copy(plan.mod(), out);
                }
            });
        }
        String launcher = plan.launcher().toString();
        try {
            starter.start(plan.instance() == null
                    ? List.of(launcher) : List.of(launcher, "-l", plan.instance()));
        } catch (IOException ex) {
            throw new IOException("Мод в mods. Не удалось открыть лаунчер.\n" + ex.getMessage(), ex);
        }
        if (plan.companion() != null) {
            try {
                starter.start(List.of(plan.companion().toString()));
            } catch (IOException ex) {
                throw new IOException("Лаунчер запущен, но приложение не открылось.\n" + ex.getMessage(), ex);
            }
        }
    }

    static void startOnWindows(List<String> command) throws IOException {
        new ProcessBuilder(command)
                .directory(Path.of(command.get(0)).getParent().toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start().getOutputStream().close();
    }
}
