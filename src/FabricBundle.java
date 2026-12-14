import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

final class FabricBundle {
    private static final String METADATA = "fabric.mod.json";
    private static final int MAX_METADATA = 1024 * 1024;

    private static String requiredString(JsonObject json, String key) {
        var value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank()) {
            throw new IllegalArgumentException(key);
        }
        return value.getAsString();
    }

    private static String readId(Path file) throws IOException {
        if (!Files.isRegularFile(file) || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            throw new IOException("Выберите файл .jar — " + file);
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            var entry = zip.getEntry(METADATA);
            if (entry == null || entry.isDirectory()) {
                throw new IOException("В этом JAR нет fabric.mod.json — " + file);
            }
            byte[] data;
            try (var in = zip.getInputStream(entry)) {
                data = in.readNBytes(MAX_METADATA + 1);
            }
            if (data.length > MAX_METADATA) throw new IOException("Слишком большой fabric.mod.json — " + file);
            JsonObject json = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
            String id = requiredString(json, "id");
            if (!id.matches("[a-z][a-z0-9_-]{1,63}")) {
                throw new IOException("Недопустимый идентификатор мода — " + file);
            }
            requiredString(json, "version");
            String environment = json.has("environment") ? requiredString(json, "environment") : "*";
            if (!environment.equals("*") && !environment.equals("client")) {
                throw new IOException("Для клиентской сборки нужен клиентский или универсальный мод — " + file);
            }
            return id;
        } catch (ZipException ex) {
            throw new IOException("Повреждённый JAR — " + file, ex);
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException ex) {
            throw new IOException("Неверный fabric.mod.json — " + file, ex);
        }
    }

    private static String bundleId(Map<String, Path> mods) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(String.join("\n", mods.keySet()).getBytes(StandardCharsets.UTF_8));
            return "modpair_" + HexFormat.of().formatHex(hash, 0, 10);
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        }
    }

    private static String nestedPath(String id) {
        return "META-INF/jars/" + id + ".jar";
    }

    private static byte[] metadata(Map<String, Path> mods) {
        JsonObject json = new JsonObject();
        json.addProperty("schemaVersion", 1);
        json.addProperty("id", bundleId(mods));
        json.addProperty("version", "1.0.0");
        json.addProperty("name", "ModPair • " + String.join(", ", mods.keySet()));
        json.addProperty("environment", "client");
        JsonArray jars = new JsonArray();
        JsonObject depends = new JsonObject();
        for (String id : mods.keySet()) {
            JsonObject jar = new JsonObject();
            jar.addProperty("file", nestedPath(id));
            jars.add(jar);
            // Nested mods are optional in Fabric unless the parent explicitly requires them.
            depends.addProperty(id, "*");
        }
        json.add("jars", jars);
        json.add("depends", depends);
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static JarEntry entry(String path) {
        JarEntry entry = new JarEntry(path);
        entry.setTime(0);
        return entry;
    }

    static void build(List<Path> inputs, Path destination) throws IOException {
        if (inputs.isEmpty()) throw new IOException("Добавьте хотя бы один мод Fabric.");
        Path target = destination.toAbsolutePath().normalize();
        if (target.getFileName() == null || !target.toString().endsWith(".jar") || target.getFileName().toString().startsWith(".")) {
            throw new IOException("Выберите имя без точки в начале и с расширением .jar");
        }
        Map<String, Path> mods = new TreeMap<>();
        for (Path input : inputs) {
            String id = readId(input);
            Path previous = mods.putIfAbsent(id, input);
            if (previous != null) {
                throw new IOException("Одинаковый ID мода «" + id + "». Оставьте одну версию.\n"
                        + previous + "\n" + input);
            }
        }
        ModPair.writeNew(target, tmp -> {
            try (var out = new JarOutputStream(Files.newOutputStream(tmp))) {
                out.putNextEntry(entry(METADATA));
                out.write(metadata(mods));
                out.closeEntry();
                out.setLevel(0);
                for (var mod : mods.entrySet()) {
                    out.putNextEntry(entry(nestedPath(mod.getKey())));
                    Files.copy(mod.getValue(), out);
                    out.closeEntry();
                }
            }
        });
    }
}
