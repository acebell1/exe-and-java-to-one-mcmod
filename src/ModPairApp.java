import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;

public final class ModPairApp {
    private static final Color INK = new Color(0x162D38);
    private static final Color TEAL = new Color(0x006B61);
    private static final Color MUTED = new Color(0x475D67);
    private static final Color PAPER = new Color(0xF2F6F5);
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private final Preferences prefs = Preferences.userRoot().node("ModPair");
    private final JFrame window = new JFrame("ModPair");
    private final JLabel status = label("Выбирайте моды и программы только из доверенных источников.", 13, MUTED);
    private final JButton export = button("Собрать JAR…", TEAL);
    private final DefaultListModel<Path> files = new DefaultListModel<>();
    private final JList<Path> selection = new JList<>(files);
    private final JButton add = button("Добавить…", MUTED);
    private final JButton remove = button("Убрать", MUTED);
    private final JLabel count = label("", 13, MUTED);
    private final JButton launch = button("Перейти к запуску…", INK);
    private final Choice mod = new Choice("mod", "Готовый JAR", "jar");
    private final Choice app = new Choice("app", "Локальный EXE", "exe");
    private final Choice mods = new Choice("mods", "Папка mods", null);
    private final Choice launcher = new Choice("launcher", "Лаунчер", "exe");
    private final JCheckBox includeApp = new JCheckBox("Запустить и выбранное приложение");
    private boolean busy;

    private static JLabel label(String title, int size, Color color) {
        JLabel label = new JLabel(title);
        label.setForeground(color);
        label.setFont(new Font(Font.SANS_SERIF, size >= 17 ? Font.BOLD : Font.PLAIN, size));
        return label;
    }

    private static JButton button(String text, Color color) {
        JButton button = new JButton(text);
        button.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        button.setForeground(Color.WHITE);
        button.setBackground(color);
        button.addPropertyChangeListener("enabled", event ->
                button.setBackground(button.isEnabled() ? color : new Color(0xDCE6E5)));
        button.setBorder(new EmptyBorder(10, 16, 10, 16));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    private static JPanel row(Component left, Component center, Component right) {
        JPanel panel = new JPanel(new BorderLayout(12, 0));
        panel.setOpaque(false);
        if (left != null) panel.add(left, BorderLayout.WEST);
        if (center != null) panel.add(center, BorderLayout.CENTER);
        if (right != null) panel.add(right, BorderLayout.EAST);
        return panel;
    }

    private static JPanel stack(int gap, Component... components) {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (Component component : components) {
            if (panel.getComponentCount() != 0) panel.add(Box.createVerticalStrut(gap));
            panel.add(row(null, component, null));
        }
        return panel;
    }

    private final class Choice {
        final String key;
        final String title;
        final String extension;
        final JTextField path = new JTextField(32);
        final JButton browse = button("Выбрать…", MUTED);
        final JPanel panel;

        Choice(String key, String title, String extension) {
            this.key = key;
            this.title = title;
            this.extension = extension;
            JLabel label = label(title, 14, INK);
            label.setPreferredSize(new Dimension(136, 36));
            path.setEditable(false);
            path.setFocusable(false);
            path.setBackground(Color.WHITE);
            path.setForeground(INK);
            path.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
            path.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(
                    new Color(0xC6D5D4)), new EmptyBorder(4, 8, 4, 8)));
            path.getAccessibleContext().setAccessibleName(title);
            browse.getAccessibleContext().setAccessibleName("Выбрать — " + title);
            set(prefs.get(key, ""));
            browse.addActionListener(event -> choose());
            panel = row(label, path, browse);
        }

        void set(String value) {
            path.setText(value);
            path.setToolTipText(value.isEmpty() ? null : value);
            path.setCaretPosition(value.length());
        }

        Path value() {
            return path.getText().isBlank() ? null : Path.of(path.getText());
        }

        void choose() {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle(title);
            if (extension == null) {
                chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                String data = System.getenv("APPDATA");
                if (data != null) chooser.setCurrentDirectory(Path.of(data, ".minecraft").toFile());
            } else {
                chooser.setFileFilter(new FileNameExtensionFilter("*." + extension, extension));
                chooser.setAcceptAllFileFilterUsed(false);
            }
            if (value() != null) chooser.setSelectedFile(value().toFile());
            if (chooser.showDialog(window, "Выбрать") == JFileChooser.APPROVE_OPTION) {
                set(chooser.getSelectedFile().getAbsolutePath());
                includeApp.setSelected(false);
                refresh();
            }
        }

        void remember() {
            prefs.put(key, path.getText());
        }
    }

    private JPanel bundlePanel() {
        selection.setVisibleRowCount(4);
        selection.setFixedCellHeight(23);
        selection.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        selection.setForeground(INK);
        selection.setSelectionBackground(TEAL);
        selection.setSelectionForeground(Color.WHITE);
        selection.getAccessibleContext().setAccessibleName("Исходные моды Fabric");
        selection.addListSelectionListener(event -> remove.setEnabled(!busy && !selection.isSelectionEmpty()));
        JScrollPane scroll = new JScrollPane(selection);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(0xC6D5D4)));
        scroll.setPreferredSize(new Dimension(485, 100));
        add.addActionListener(event -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Добавьте моды Fabric");
            chooser.setMultiSelectionEnabled(true);
            chooser.setFileFilter(new FileNameExtensionFilter("Моды Fabric (*.jar)", "jar"));
            chooser.setAcceptAllFileFilterUsed(false);
            if (!files.isEmpty()) chooser.setCurrentDirectory(files.lastElement().getParent().toFile());
            if (chooser.showDialog(window, "Добавить") == JFileChooser.APPROVE_OPTION) {
                for (var file : chooser.getSelectedFiles()) {
                    Path path = file.toPath().toAbsolutePath().normalize();
                    if (!files.contains(path)) files.addElement(path);
                }
                if (!files.isEmpty()) selection.ensureIndexIsVisible(files.size() - 1);
                refresh();
            }
        });
        remove.addActionListener(event -> {
            int[] indices = selection.getSelectedIndices();
            for (int i = indices.length - 1; i >= 0; i--) files.remove(indices[i]);
            refresh();
        });
        return stack(8, row(label("01   Один JAR для Fabric", 18, TEAL), null, count),
                label("Выберите несколько JAR с Ctrl или Shift. Можно добавлять из разных папок.", 13, MUTED),
                row(null, scroll, stack(8, add, remove)),
                row(null, label("Внутри будут только выбранные моды.", 13, MUTED), export));
    }

    private void refresh() {
        count.setText("Модов в сборке — " + files.size());
        add.setEnabled(!busy);
        remove.setEnabled(!busy && !selection.isSelectionEmpty());
        export.setEnabled(!busy && !files.isEmpty());
        mod.browse.setEnabled(!busy && WINDOWS);
        app.browse.setEnabled(!busy && WINDOWS);
        mods.browse.setEnabled(!busy && WINDOWS);
        launcher.browse.setEnabled(!busy && WINDOWS);
        includeApp.setEnabled(!busy && WINDOWS && app.value() != null);
        launch.setEnabled(!busy && WINDOWS && mod.value() != null
                && launcher.value() != null && mods.value() != null);
    }

    @FunctionalInterface
    private interface Operation {
        String run() throws IOException;
    }

    private void error(Throwable failure) {
        status.setText("Операция не завершена.");
        JOptionPane.showMessageDialog(window, failure.getMessage(), "ModPair", JOptionPane.ERROR_MESSAGE);
    }

    private void run(String message, Operation operation, Runnable success) {
        busy = true;
        window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        refresh();
        status.setText(message);
        status.setToolTipText(null);
        new SwingWorker<String, Void>() {
            protected String doInBackground() throws IOException {
                return operation.run();
            }

            protected void done() {
                busy = false;
                window.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
                refresh();
                try {
                    status.setText(get());
                    status.setToolTipText(status.getText());
                    success.run();
                } catch (ExecutionException ex) {
                    error(ex.getCause());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    error(ex);
                }
            }
        }.execute();
    }

    private void exportJar() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Сохранить мод Fabric");
        chooser.setFileFilter(new FileNameExtensionFilter("Мод Fabric (*.jar)", "jar"));
        chooser.setSelectedFile(new java.io.File("ModPair-Fabric.jar"));
        if (chooser.showSaveDialog(window) != JFileChooser.APPROVE_OPTION) return;
        String name = chooser.getSelectedFile().getAbsolutePath();
        if (name.toLowerCase(Locale.ROOT).endsWith(".jar")) name = name.substring(0, name.length() - 4);
        Path destination = Path.of(name + ".jar");
        List<Path> inputs = Collections.list(files.elements());
        run("Собираю мод Fabric…", () -> {
            FabricBundle.build(inputs, destination);
            return "Готово. Модов внутри — " + inputs.size() + ". Файл — " + destination;
        }, () -> {
            mod.set(destination.toString());
            mod.remember();
            includeApp.setSelected(false);
            refresh();
        });
    }

    private void confirmLaunch() {
        try {
            ModPair.Plan plan = ModPair.prepare(mod.value(), mods.value(), launcher.value(),
                    includeApp.isSelected() ? app.value() : null);
            String details = "Скопировать мод из\n" + plan.mod() + "\nв\n" + plan.target()
                    + "\n\nОткрыть лаунчер\n" + plan.launcher()
                    + (plan.instance() == null ? "\nВыберите профиль и нажмите «Играть» в лаунчере."
                    : "\nСборка Prism — " + plan.instance())
                    + (plan.companion() == null ? "\n\nБез дополнительного приложения."
                    : "\n\nТакже запустить программу Windows\n" + plan.companion()
                    + "\n\nПрограмма получит права вашей учётной записи.");
            JTextArea text = new JTextArea(details, 17, 52);
            text.setLineWrap(true);
            text.setEditable(false);
            text.setCaretPosition(0);
            text.setMargin(new Insets(10, 10, 10, 10));
            Object[] options = {"Отмена", plan.companion() == null ? "Открыть лаунчер" : "Запустить оба EXE"};
            int result = JOptionPane.showOptionDialog(window, new JScrollPane(text), "Проверьте пути перед запуском",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
            if (result != 1) return;
            run("Устанавливаю мод и запускаю…", () -> {
                ModPair.launch(plan, ModPair::startOnWindows);
                return plan.instance() == null ? "Лаунчер открыт. Выберите профиль и нажмите «Играть»."
                        : "Команда запуска передана Prism Launcher.";
            }, () -> {
                for (Choice choice : List.of(mod, app, mods, launcher)) choice.remember();
                includeApp.setSelected(false);
            });
        } catch (IOException ex) {
            error(ex);
        }
    }

    private static BufferedImage icon() {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setColor(INK);
        g.fillRoundRect(0, 0, 64, 64, 14, 14);
        g.setColor(new Color(0x69E7BD));
        g.fillRect(11, 11, 25, 25);
        g.setColor(Color.WHITE);
        g.fillRect(28, 28, 25, 25);
        g.setColor(TEAL);
        g.fillRect(28, 28, 8, 8);
        g.dispose();
        return image;
    }

    private void show() {
        window.setIconImage(icon());
        window.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        export.addActionListener(event -> exportJar());
        launch.addActionListener(event -> confirmLaunch());
        includeApp.setOpaque(false);
        includeApp.setForeground(INK);
        includeApp.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        JPanel header = row(new JLabel(new ImageIcon(icon())), stack(2, label("ModPair", 26, INK),
                label("Minecraft Java Edition   /   Fabric    •    1.1.0", 14, MUTED)), null);
        JPanel profile = stack(8, label("02   Запуск на Windows", 18, TEAL),
                label(WINDOWS ? "Приложение остаётся на компьютере и запускается по подтверждению."
                        : "На этой системе можно собрать JAR. Для совместного запуска нужна Windows.", 13, MUTED),
                mod.panel, mods.panel, launcher.panel, app.panel, row(null, includeApp, launch));
        JPanel content = stack(12, header, new JSeparator(), bundlePanel(), new JSeparator(), profile,
                new JSeparator(), status);
        content.setOpaque(true);
        content.setBackground(PAPER);
        content.setBorder(new EmptyBorder(14, 24, 14, 24));
        window.setContentPane(content);
        refresh();
        window.pack();
        window.setMinimumSize(window.getSize());
        window.setLocationRelativeTo(null);
        window.setVisible(true);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            UIManager.put("Button.disabledText", MUTED);
            UIManager.put("CheckBox.disabledText", MUTED);
            UIManager.put("Separator.background", PAPER);
            UIManager.put("Separator.foreground", new Color(0xC6D5D4));
            new ModPairApp().show();
        });
    }
}
