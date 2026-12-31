/*
 * Copyright (c) 2026 Sebastian Erives, deltacv
 *
 * Use of this source code is governed by the MIT license
 * that can be found in the LICENSE file or at
 * https://opensource.org/licenses/MIT.
 */

package com.github.serivesmejia.eocvsim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.*;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Bootstrap {

    public static void main(String[] args) throws Exception {
        log("======================================");
        log("Starting EOCV-Sim Bootstrap");
        log("======================================");

        log("Runtime:");
        log("  java.version = " + System.getProperty("java.version"));
        log("  os.name      = " + System.getProperty("os.name"));
        log("  java.home    = " + System.getProperty("java.home"));
        log("  JAVA_HOME    = " + System.getenv("JAVA_HOME"));

        if (Boolean.getBoolean("eocvsim.bypass.bootstrap")) {
            log("Bootstrap bypass enabled");
            launchApp(args);
            return;
        }

        int current = getJavaMajorVersion(System.getProperty("java.version"));
        log("Detected runtime Java major: " + current);

        if (current >= 25) {
            log("Java 25+ detected → launching directly");
            launchApp(args);
            return;
        }

        log("Java 25+ NOT detected");

        File saved = loadSavedJavaHome();
        if (saved != null) {
            if (isJava25OrNewer(saved)) {
                log("Using saved Java 25+ from bootstrap.json: " + saved.getAbsolutePath());
                relaunch(saved, args);
                return;
            } else {
                log("Saved Java in bootstrap.json is no longer valid: " + saved.getAbsolutePath());
            }
        }

        File detected = findJava25();

        if (detected != null) {
            log("Autodetected Java 25+: " + detected.getAbsolutePath());
        } else {
            log("No Java 25+ installations detected");
        }

        File chosen = promptUser(detected, current);

        if (chosen == null) {
            log("User exited bootstrap");
            System.exit(0);
            return;
        }

        log("User selected: " + chosen.getAbsolutePath());

        relaunch(chosen, args);
    }

    // ---------------- UI ----------------

    public static final class PromptTest {
        public static void main(String[] args) {
            promptUser(new File("C:/Program Files/Java/jdk-25"), 0);
        }
    }

    static File promptUser(File detected, int currentJava) {

        boolean hasDetected = detected != null;

        log("Opening selection UI (detected=" + hasDetected + ")");

        final File[] result = new File[1];
        final Object lock = new Object();

        boolean isDark = currentJava >= 11 && isSystemDarkMode();
        try {
            if (isDark) {
                FlatDarkLaf.setup();
            } else {
                FlatLightLaf.setup();
            }
        } catch (Throwable t) {
            log("Failed to setup FlatLaf: " + t.getMessage());
        }

        JFrame dialog = new JFrame("VisionBench: Java 25 Required");

        try {
            URL icon = Bootstrap.class.getResource("/images/icon/ico_eocvsim_new_128.png");
            if (icon != null) {
                dialog.setIconImage(new ImageIcon(icon).getImage());
            }
        } catch (Exception ignored) { }

        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel();
        root.setBorder(BorderFactory.createEmptyBorder(18, 22, 18, 22));
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));

        // ---------------- TITLE ----------------
        JLabel title = new JLabel("VisionBench requires Java 25 or newer");
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        title.setHorizontalAlignment(SwingConstants.CENTER);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));

        // ---------------- INFO TEXT ----------------
        JTextArea info = new JTextArea();
        info.setEditable(false);
        info.setLineWrap(true);
        info.setWrapStyleWord(true);
        info.setOpaque(false);
        info.setFocusable(false);

        StringBuilder text = new StringBuilder();
        text.append("VisionBench was started with Java ")
                .append(currentJava)
                .append(", but requires Java 25 or newer to run.\n");
        if (!hasDetected) {
            text.append("No compatible Java installation was found automatically.\n\n");
        }
        text.append("Select a Java 25+ installation or continue with the detected one.");
        info.setText(text.toString());
        info.setMaximumSize(new Dimension(420, 120));

        // ---------------- DETECTED AREAS ----------------
        JLabel detectedLabel = null;
        JLabel detectedPath = null;

        if (hasDetected) {
            detectedLabel = new JLabel("Autodetected installation:");
            detectedLabel.setFont(info.getFont().deriveFont(Font.BOLD));
            detectedLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            detectedLabel.setHorizontalAlignment(SwingConstants.CENTER);

            detectedPath = new JLabel("<html><div style='text-align:center;'>" + detected.getAbsolutePath() + "</div></html>");
            detectedPath.setFont(info.getFont().deriveFont(Font.BOLD));
            detectedPath.setForeground(isDark ? new Color(0x4C, 0x9A, 0xFF) : new Color(0, 120, 215));
            detectedPath.setAlignmentX(Component.CENTER_ALIGNMENT);
            detectedPath.setHorizontalAlignment(SwingConstants.CENTER);
        }

        // ---------------- REMEMBER CHECKBOX ----------------
        JCheckBox rememberCheckbox = new JCheckBox("Remember this selection (don't ask again)", true);
        rememberCheckbox.setAlignmentX(Component.CENTER_ALIGNMENT);

        // ---------------- BUTTONS ----------------
        JButton continueBtn = new JButton("Continue with detected");
        JButton selectBtn = new JButton("Select from disk");
        JButton exitBtn = new JButton("Exit");

        continueBtn.setEnabled(hasDetected);
        continueBtn.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_ROUND_RECT);
        selectBtn.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_ROUND_RECT);
        exitBtn.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_ROUND_RECT);
        if (hasDetected) {
            dialog.getRootPane().setDefaultButton(continueBtn);
        }

        // Make the continue button long and the other two standard width
        continueBtn.setPreferredSize(new Dimension(360, 34));
        selectBtn.setPreferredSize(new Dimension(180, 32));
        exitBtn.setPreferredSize(new Dimension(180, 32));

        // ---------------- ACTIONS ----------------
        continueBtn.addActionListener(e -> {
            log("User: continue with detected");
            if (rememberCheckbox.isSelected()) {
                saveJavaHome(detected);
            }
            result[0] = detected;
            dialog.dispose();
            synchronized (lock) { lock.notifyAll(); }
        });

        selectBtn.addActionListener(e -> {
            log("User: browse disk");

            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);

            if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION) {
                File selected = chooser.getSelectedFile();
                log("Selected: " + selected.getAbsolutePath());

                if (isJava25OrNewer(selected)) {
                    log("Valid Java 25+ selected");
                    if (rememberCheckbox.isSelected()) {
                        saveJavaHome(selected);
                    }
                    result[0] = selected;
                    dialog.dispose();
                    synchronized (lock) { lock.notifyAll(); }
                } else {
                    log("Invalid Java selected");
                    JOptionPane.showMessageDialog(
                            dialog,
                            "This directory is not a valid Java 25 or newer installation.",
                            "Invalid Java",
                            JOptionPane.ERROR_MESSAGE
                    );
                }
            }
        });

        exitBtn.addActionListener(e -> {
            log("User exit");
            result[0] = null;
            dialog.dispose();
            synchronized (lock) { lock.notifyAll(); }
        });

        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                synchronized (lock) { lock.notifyAll(); }
            }
        });

        // ---------------- LAYOUT ----------------
        root.add(title);
        root.add(Box.createVerticalStrut(10));
        root.add(info);

        if (hasDetected) {
            root.add(Box.createVerticalStrut(8));
            root.add(detectedLabel);
            root.add(Box.createVerticalStrut(2));
            root.add(detectedPath);
        }

        root.add(Box.createVerticalStrut(10));
        root.add(rememberCheckbox);
        root.add(Box.createVerticalStrut(10));

        JPanel buttonBlock = new JPanel(new GridBagLayout());
        buttonBlock.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        buttonBlock.setAlignmentX(Component.CENTER_ALIGNMENT);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(0, 8, 8, 8);
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;

        // Row 0: Continue with detected (spans both columns)
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 2;
        gbc.anchor = GridBagConstraints.CENTER;
        buttonBlock.add(continueBtn, gbc);

        // Row 1: Select and Exit
        gbc.gridwidth = 1;
        gbc.gridy = 1;
        gbc.gridx = 0;
        gbc.anchor = GridBagConstraints.CENTER;
        buttonBlock.add(selectBtn, gbc);

        gbc.gridx = 1;
        buttonBlock.add(exitBtn, gbc);


        root.add(buttonBlock);

        dialog.setContentPane(root);

        dialog.setMinimumSize(new Dimension(460, 260));
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setResizable(false);

        dialog.setVisible(true);

        synchronized (lock) {
            while (dialog.isVisible()) {
                try { lock.wait(100); } catch (InterruptedException ignored) { break; }
            }
        }

        return result[0];
    }

    // ---------------- LAUNCH ----------------

    private static void launchApp(String[] args) throws Exception {
        log("Launching Main via reflection");

        Class.forName("com.github.serivesmejia.eocvsim.Main")
                .getMethod("main", String[].class)
                .invoke(null, (Object) args);
    }

    private static void relaunch(File javaHome, String[] args) throws IOException {
        String os = System.getProperty("os.name").toLowerCase();

        String javaBin = javaHome.getAbsolutePath()
                + File.separator + "bin"
                + File.separator + "java";

        if (os.contains("win")) javaBin += ".exe";

        File jar;
        try {
            jar = new File(
                    Bootstrap.class.getProtectionDomain()
                            .getCodeSource()
                            .getLocation()
                            .toURI()
            );
        } catch (Exception e) {
            jar = new File(
                    Bootstrap.class.getProtectionDomain()
                            .getCodeSource()
                            .getLocation()
                            .getPath()
            );
        }

        log("Relaunching:");
        log("  Java: " + javaBin);
        log("  Jar : " + jar.getAbsolutePath());

        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin);
        cmd.add("-cp");
        cmd.add(jar.getAbsolutePath());
        cmd.add("com.github.serivesmejia.eocvsim.Main");

        Collections.addAll(cmd, args);

        new ProcessBuilder(cmd).inheritIO().start();
        System.exit(0);
    }

    // ---------------- DETECTION ----------------

    private static File findJava25() {
        List<File> roots = new ArrayList<>();

        roots.add(new File(System.getProperty("user.home"), ".jdks"));

        String javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null && !javaHome.isEmpty()) {
            roots.add(new File(javaHome));
        }

        String osName = System.getProperty("os.name", "").toLowerCase();
        if (osName.contains("win")) {
            String pf = System.getenv("ProgramW6432");
            if (pf == null) {
                pf = System.getenv("ProgramFiles");
            }

            if (pf != null && !pf.isEmpty()) {
                roots.add(new File(pf, "Java"));
            }
        }

        for (File root : roots) {
            log("Scanning: " + root.getAbsolutePath());

            File detected = scan(root);
            if (detected != null) {
                return detected;
            }
        }

        return null;
    }

    private static File scan(File root) {
        return scan(root, 0);
    }

    private static File scan(File root, int depth) {
        if (root == null || !root.exists() || depth > 4) return null;

        File[] files = root.listFiles();
        if (files == null) return null;

        for (File f : files) {
            log("Checking: " + f.getName());
            if (isJava25OrNewer(f)) {
                log("Matched Java 25+: " + f.getAbsolutePath());
                return f;
            }

            if (f.isDirectory()) {
                File nested = scan(f, depth + 1);
                if (nested != null) {
                    return nested;
                }
            }
        }

        return null;
    }

    // ---------------- VERSION ----------------

    private static int getJavaMajorVersion(String version) {
        try {
            if (version.startsWith("1.")) return Integer.parseInt(version.split("\\.")[1]);
            return Integer.parseInt(version.split("\\.")[0]);
        } catch (Exception e) {
            return -1;
        }
    }

    private static int getJavaMajorVersion(File javaHome) {
        File bin = new File(javaHome, "bin/java");
        if (!bin.exists()) bin = new File(javaHome, "bin/java.exe");
        if (!bin.exists()) return -1;

        try {
            Process p = new ProcessBuilder(bin.getAbsolutePath(), "-version")
                    .redirectErrorStream(true)
                    .start();

            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = r.readLine();

            int q1 = line.indexOf('"');
            int q2 = line.indexOf('"', q1 + 1);

            String v = line.substring(q1 + 1, q2);

            if (v.startsWith("1.")) return Integer.parseInt(v.split("\\.")[1]);
            return Integer.parseInt(v.split("\\.")[0]);

        } catch (Exception e) {
            log("Failed reading version: " + javaHome);
            return -1;
        }
    }

    private static boolean isJava25OrNewer(File home) {
        return getJavaMajorVersion(home) >= 25;
    }

    private static boolean isSystemDarkMode() {
        try {
            Class<?> detectorClass = Class.forName("com.jthemedetecor.OsThemeDetector");
            Object detector = detectorClass.getMethod("getDetector").invoke(null);
            Object isDark = detectorClass.getMethod("isDark").invoke(detector);
            if (isDark instanceof Boolean) {
                return (Boolean) isDark;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    // ---------------- CONFIG ----------------

    public static class BootstrapConfig {
        public String javaHome;
    }

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private static File getBootstrapConfigFile() {
        return new File(new File(System.getProperty("user.home"), ".eocvsim"), "bootstrap.json");
    }

    private static File loadSavedJavaHome() {
        File file = getBootstrapConfigFile();
        if (!file.exists()) return null;

        try {
            BootstrapConfig cfg = JSON.readValue(file, BootstrapConfig.class);
            if (cfg == null || cfg.javaHome == null || cfg.javaHome.trim().isEmpty()) {
                return null;
            }
            return new File(cfg.javaHome);
        } catch (Exception e) {
            log("Failed to read bootstrap.json: " + e.getMessage());
            return null;
        }
    }

    private static void saveJavaHome(File javaHome) {
        if (javaHome == null) return;
        File file = getBootstrapConfigFile();

        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }

            BootstrapConfig cfg = new BootstrapConfig();
            cfg.javaHome = javaHome.getAbsolutePath();
            JSON.writeValue(file, cfg);
            log("Saved Java selection to " + file.getAbsolutePath());
        } catch (Exception e) {
            log("Failed to write bootstrap.json: " + e.getMessage());
        }
    }

    // ---------------- LOG ----------------

    private static void log(String msg) {
        System.out.println("[VisionBench/Bootstrap] " + msg);
    }
}