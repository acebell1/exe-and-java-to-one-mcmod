import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.spi.ToolProvider;

public class Build {
    private static void run(String tool, String... args) throws IOException {
        int result = ToolProvider.findFirst(tool).orElseThrow().run(System.out, System.err, args);
        if (result != 0) throw new IOException(tool + " failed with exit code " + result);
    }

    private static void execute(Path directory, String... command) throws Exception {
        int result = new ProcessBuilder(command).directory(directory.toFile()).inheritIO().start().waitFor();
        if (result != 0) throw new IOException(command[0] + " failed with exit code " + result);
    }

    private static Path gson(Path output, Path temp) throws Exception {
        Path jar = output.resolve("gson-2.13.2.jar");
        Path source = jar;
        if (!Files.exists(jar)) {
            source = temp.resolve(jar.getFileName());
            execute(temp, "curl", "--fail", "--silent", "--show-error", "--output", source.toString(),
                    "https://repo.maven.apache.org/maven2/com/google/code/gson/gson/2.13.2/gson-2.13.2.jar");
        }
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source));
        if (!HexFormat.of().formatHex(digest).equals("dd0ce1b55a3ed2080cb70f9c655850cda86c206862310009dcb5e5c95265a5e0")) {
            throw new IOException("Gson checksum mismatch: " + source);
        }
        if (!source.equals(jar)) Files.move(source, jar);
        return jar;
    }

    public static void main(String[] args) throws Exception {
        Path output = Files.createDirectories(Path.of("build").toAbsolutePath());
        Path temp = Files.createTempDirectory(output, "compile-");
        try {
            Path gson = gson(output, temp);
            Path classes = Files.createDirectory(temp.resolve("classes"));
            Path bin = Path.of(System.getProperty("java.home"), "bin");
            run("javac", "--release", "17", "-Xlint:all,-classfile", "-encoding", "UTF-8",
                    "-classpath", gson.toString(), "-d", classes.toString(),
                    "src/FabricBundle.java", "src/ModPair.java", "src/ModPairApp.java");
            execute(classes, bin.resolve("jar").toString(), "xf", gson.toString(), "com/google/gson");
            Path jar = temp.resolve("ModPair.jar");
            run("jar", "--create", "--file", jar.toString(), "--main-class", "ModPairApp",
                    "-C", classes.toString(), ".", "LICENSE", "LICENSE-Gson.txt");
            run("javac", "--release", "17", "-Xlint:all,-classfile", "-encoding", "UTF-8", "-classpath",
                    jar.toString(), "-d", temp.toString(), "test/ModPairTest.java");
            execute(temp, bin.resolve("java").toString(), "-Djava.awt.headless=true", "-cp",
                    jar + java.io.File.pathSeparator + temp, "ModPairTest");
            Files.copy(jar, output.resolve("ModPair.jar"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            System.out.println("Built build/ModPair.jar");
        } finally {
            try (var files = Files.walk(temp)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }
}
