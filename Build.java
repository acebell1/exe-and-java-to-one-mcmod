import java.nio.file.Files;
import java.nio.file.Path;
import java.util.spi.ToolProvider;

public class Build {
    private static void run(String tool, String... args) {
        int result = ToolProvider.findFirst(tool).orElseThrow().run(System.out, System.err, args);
        if (result != 0) System.exit(result);
    }

    public static void main(String[] args) throws Exception {
        Path output = Path.of("build");
        Files.createDirectories(output);
        Path classes = Files.createTempDirectory(output, "classes-");
        try {
            run("javac", "--release", "17", "-Xlint:all", "-encoding", "UTF-8", "-d", classes.toString(),
                    "src/ModPair.java", "src/ModPairApp.java");
            run("jar", "--create", "--file", "build/ModPair.jar", "--main-class", "ModPairApp",
                    "-C", classes.toString(), ".", "LICENSE");
            run("javac", "--release", "17", "-Xlint:all", "-encoding", "UTF-8", "-classpath", "build/ModPair.jar",
                    "-d", classes.toString(), "test/ModPairTest.java");
            String classpath = "build/ModPair.jar" + java.io.File.pathSeparator + classes;
            String javaCmd = ProcessHandle.current().info().command().orElseThrow();
            int result = new ProcessBuilder(javaCmd, "-cp", classpath, "ModPairTest").inheritIO().start().waitFor();
            if (result != 0) throw new IllegalStateException("Tests failed");
            System.out.println("Built build/ModPair.jar");
        } finally {
            try (var files = Files.list(classes)) {
                for (Path file : files.toList()) Files.delete(file);
            }
            Files.delete(classes);
        }
    }
}
