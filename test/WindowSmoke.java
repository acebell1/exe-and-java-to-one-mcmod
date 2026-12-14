import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import javax.swing.*;

// Run in an isolated graphical session. Exercise the actual Swing chooser and background worker.
public class WindowSmoke {
    private static Stream<Component> children(Component component) {
        if (!(component instanceof Container c)) return Stream.of(component);
        return Stream.concat(Stream.of(c), Arrays.stream(c.getComponents()).flatMap(WindowSmoke::children));
    }

    private static void press(JFrame frame, String name) {
        var button = children(frame).filter(c -> c instanceof JButton b && name.equals(b.getText()))
                .map(JButton.class::cast).findFirst().orElseThrow();
        if (!button.isEnabled()) throw new AssertionError("Disabled button " + name);
        SwingUtilities.invokeLater(button::doClick);
    }

    private static Path input(Path dir, String id) throws Exception {
        Path path = dir.resolve(id + ".jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(path))) {
            jar.putNextEntry(new JarEntry("fabric.mod.json"));
            jar.write("""
                    {"schemaVersion":1,"id":"%s","version":"1.0.0"}
                    """.formatted(id).getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return path;
    }

    private static void exercise(Path dir) throws Exception {
        File[] inputs = {input(dir, "client_one").toFile(), input(dir, "client_two").toFile()};
        Path target = dir.resolve("combined.jar");
        ModPairApp.main(new String[0]);
        JFrame[] frame = new JFrame[1];
        SwingUtilities.invokeAndWait(() -> {
            frame[0] = Arrays.stream(Window.getWindows()).filter(w -> w instanceof JFrame && w.isShowing())
                    .map(JFrame.class::cast).findFirst().orElseThrow();
            press(frame[0], "Добавить…");
        });
        for (int i = 0; i < 200; i++) {
            Thread.sleep(100);
            SwingUtilities.invokeAndWait(() -> {
                var dialog = Arrays.stream(Window.getWindows()).filter(w -> w instanceof JDialog && w.isShowing())
                        .findFirst();
                if (dialog.isEmpty()) return;
                var chooser = children(dialog.get()).filter(JFileChooser.class::isInstance)
                        .map(JFileChooser.class::cast).findFirst().orElseThrow();
                if (chooser.isMultiSelectionEnabled()) {
                    chooser.setSelectedFiles(inputs);
                    chooser.approveSelection();
                    SwingUtilities.invokeLater(() -> press(frame[0], "Собрать JAR…"));
                } else {
                    chooser.setSelectedFile(target.toFile());
                    chooser.approveSelection();
                }
            });
            if (Files.exists(target)) {
                try (var jar = new ZipFile(target.toFile())) {
                    if (jar.size() != 3 || jar.getEntry("META-INF/jars/client_one.jar") == null
                            || jar.getEntry("META-INF/jars/client_two.jar") == null) {
                        throw new AssertionError("Unexpected output JAR");
                    }
                }
                System.out.println("Swing exported two Fabric mods in one file");
                return;
            }
        }
        throw new AssertionError("No bundle produced");
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("modpair-gui");
        try {
            exercise(dir);
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                for (Window w : Window.getWindows()) w.dispose();
            });
            try (var files = Files.walk(dir)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }
}
