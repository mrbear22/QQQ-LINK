package com.qqqlink.updater;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.CountDownLatch;

/** Swing implementation of {@link UpdaterWindow}; loaded reflectively so java.desktop stays optional. */
final class SwingUpdaterWindow extends UpdaterWindow {
    private static final Color BG = new Color(0x12, 0x14, 0x19);
    private static final Color FG = new Color(0xE8, 0xE6, 0xE3);
    private static final Color DIM = new Color(0x9A, 0xA0, 0xA6);
    private static final Color ACCENT = new Color(0xE6, 0xB4, 0x50);
    private static final Color OK = new Color(0x5B, 0xD1, 0x7A);
    private static final Color BAD = new Color(0xE5, 0x63, 0x6B);

    private final CountDownLatch closed = new CountDownLatch(1);
    private JFrame frame;
    private JLabel status;
    private JLabel detail;
    private JProgressBar bar;
    private JButton button;

    SwingUpdaterWindow() throws Exception {
        if (java.awt.GraphicsEnvironment.isHeadless()) throw new java.awt.HeadlessException();
        SwingUtilities.invokeAndWait(this::build);
    }

    private void build() {
        frame = new JFrame("QQQ-LINK");
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { closed.countDown(); }
        });
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBackground(BG);
        root.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(3, 0, 0, 0, ACCENT), BorderFactory.createEmptyBorder(18, 22, 18, 22)));

        JLabel title = label("QQQ-LINK", ACCENT, Font.BOLD, 20f);
        JLabel subtitle = label("MODPACK SYNCHRONIZATION", DIM, Font.PLAIN, 11f);
        status = label("Preparing…", FG, Font.PLAIN, 13f);
        detail = label(" ", DIM, Font.PLAIN, 11f);
        bar = new JProgressBar(0, 100);
        bar.setIndeterminate(true);
        bar.setForeground(ACCENT);
        bar.setBackground(new Color(0x22, 0x26, 0x2E));
        bar.setBorderPainted(false);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 8));
        bar.setPreferredSize(new Dimension(380, 8));
        button = new JButton("Close");
        button.setVisible(false);
        button.addActionListener(e -> frame.dispose());

        root.add(title);
        root.add(subtitle);
        root.add(Box.createVerticalStrut(16));
        root.add(status);
        root.add(Box.createVerticalStrut(4));
        root.add(detail);
        root.add(Box.createVerticalStrut(12));
        root.add(bar);
        JPanel south = new JPanel(new BorderLayout());
        south.setBackground(BG);
        south.add(button, BorderLayout.EAST);
        south.setAlignmentX(Component.LEFT_ALIGNMENT);
        root.add(Box.createVerticalStrut(12));
        root.add(south);

        frame.setContentPane(root);
        frame.setMinimumSize(new Dimension(440, 0));
        frame.pack();
        frame.setResizable(false);
        frame.setLocationRelativeTo(null);
        frame.setAlwaysOnTop(true);
        frame.setVisible(true);
    }

    private static JLabel label(String text, Color color, int style, float size) {
        JLabel l = new JLabel(text);
        l.setForeground(color);
        l.setFont(l.getFont().deriveFont(style, size));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    @Override void status(String message, int percent) {
        System.out.println(message);
        SwingUtilities.invokeLater(() -> {
            status.setText("Installing the modpack update…");
            detail.setText(shorten(message));
            bar.setIndeterminate(percent < 0);
            if (percent >= 0) bar.setValue(percent);
        });
    }

    @Override void finish(Installer.Result result) {
        SwingUtilities.invokeLater(() -> {
            bar.setIndeterminate(false);
            bar.setValue(100);
            button.setVisible(true);
            if (result.status() == Installer.Status.FAILED) {
                bar.setForeground(BAD);
                status.setForeground(BAD);
                status.setText("Installation failed — your previous files were restored");
                detail.setText("<html><body style='width:380px'>" + escape(result.message())
                        + "<br>Start Minecraft again to see the details.</body></html>");
            } else {
                bar.setForeground(OK);
                status.setForeground(OK);
                status.setText(result.packVersion().isEmpty() ? "Done" : "Modpack " + result.packVersion() + " installed");
                detail.setText("You can start Minecraft again from your launcher.");
                Timer t = new Timer(8000, e -> frame.dispose());
                t.setRepeats(false);
                t.start();
            }
            frame.pack();
        });
    }

    @Override void close() { SwingUtilities.invokeLater(() -> frame.dispose()); }

    @Override void awaitClosed() { awaitQuietly(closed, 180); }

    private static String shorten(String s) { return s.length() > 70 ? "…" + s.substring(s.length() - 69) : s; }

    private static String escape(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
}
