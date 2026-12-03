package com.qqqlink.updater;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;

/**
 * Swing implementation of {@link UpdaterWindow} in the QQQ brand style (dark-brown title bar with
 * the logo and gold title, parchment body, wooden button); loaded reflectively so java.desktop
 * stays optional.
 */
final class SwingUpdaterWindow extends UpdaterWindow {
    private static final Color BAR = new Color(0x4B, 0x2E, 0x2A);
    private static final Color BAR_BORDER = new Color(0x8B, 0x45, 0x13);
    private static final Color GOLD = new Color(0xFF, 0xD7, 0x00);
    private static final Color LIGHT = new Color(0xF0, 0xE6, 0xD6);
    private static final Color PAPER_TOP = new Color(0xFD, 0xFB, 0xDF);
    private static final Color PAPER_BOTTOM = new Color(0xF4, 0xE4, 0xBA);
    private static final Color INK = new Color(0x4B, 0x2E, 0x2A);
    private static final Color INK_DIM = new Color(0x6E, 0x5A, 0x47);
    private static final Color LINE = new Color(0xA5, 0x7C, 0x55);
    private static final Color TRACK = new Color(0xE8, 0xD5, 0xA8);
    private static final Color WOOD = new Color(0x8B, 0x45, 0x13);
    private static final Color WOOD_HOVER = new Color(0xA0, 0x52, 0x2D);
    private static final Color WOOD_EDGE = new Color(0x4B, 0x2D, 0x0B);
    private static final Color OK = new Color(0x2E, 0x7D, 0x32);
    private static final Color BAD = new Color(0xC6, 0x28, 0x28);

    private final CountDownLatch closed = new CountDownLatch(1);
    private JFrame frame;
    private JLabel status;
    private JLabel detail;
    private Bar bar;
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
        BufferedImage logo = readImage("/assets/qqq_link/icon.png");
        if (logo != null) frame.setIconImage(logo);

        // Title bar: logo, gold title, subtitle.
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setBackground(BAR);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 3, 0, BAR_BORDER), BorderFactory.createEmptyBorder(10, 16, 10, 16)));
        if (logo != null) {
            JLabel icon = new JLabel(new ImageIcon(logo.getScaledInstance(44, 44, Image.SCALE_FAST)));
            header.add(icon, BorderLayout.WEST);
        }
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        titles.add(Box.createVerticalGlue());
        titles.add(label("QQQ-LINK", GOLD, Font.BOLD, 22f));
        titles.add(label("MODPACK SYNCHRONIZATION · QQQ CRAFT", LIGHT, Font.PLAIN, 11f));
        titles.add(Box.createVerticalGlue());
        header.add(titles, BorderLayout.CENTER);

        // Parchment body.
        JPanel body = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g;
                g2.setPaint(new GradientPaint(0, 0, PAPER_TOP, getWidth(), getHeight(), PAPER_BOTTOM));
                g2.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        status = label("Preparing…", INK, Font.BOLD, 13f);
        detail = label(" ", INK_DIM, Font.PLAIN, 11f);
        bar = new Bar();
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 12));
        bar.setPreferredSize(new Dimension(400, 12));
        button = woodButton("Close");
        button.setVisible(false);
        button.addActionListener(e -> frame.dispose());

        body.add(status);
        body.add(Box.createVerticalStrut(4));
        body.add(detail);
        body.add(Box.createVerticalStrut(12));
        body.add(bar);
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(button, BorderLayout.EAST);
        south.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(Box.createVerticalStrut(12));
        body.add(south);

        JPanel root = new JPanel(new BorderLayout());
        root.setBorder(BorderFactory.createMatteBorder(0, 3, 3, 3, new Color(0x9E, 0x64, 0x4C)));
        root.add(header, BorderLayout.NORTH);
        root.add(body, BorderLayout.CENTER);

        frame.setContentPane(root);
        frame.setMinimumSize(new Dimension(460, 0));
        frame.pack();
        frame.setResizable(false);
        frame.setLocationRelativeTo(null);
        frame.setAlwaysOnTop(true);
        frame.setVisible(true);
    }

    private static BufferedImage readImage(String resource) {
        try (InputStream in = SwingUpdaterWindow.class.getResourceAsStream(resource)) {
            return in == null ? null : ImageIO.read(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static JLabel label(String text, Color color, int style, float size) {
        JLabel l = new JLabel(text);
        l.setForeground(color);
        l.setFont(l.getFont().deriveFont(style, size));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    /** The launcher's wooden button. */
    private static JButton woodButton(String text) {
        JButton b = new JButton(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight();
                g2.setColor(WOOD_EDGE);
                g2.fillRoundRect(0, 2, w, h - 2, 10, 10);
                g2.setColor(getModel().isRollover() ? WOOD_HOVER : WOOD);
                g2.fillRoundRect(0, 0, w, h - 3, 10, 10);
                g2.setColor(WOOD_EDGE);
                g2.drawRoundRect(0, 0, w - 1, h - 4, 10, 10);
                g2.setFont(getFont());
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(getModel().isRollover() ? GOLD : LIGHT);
                g2.drawString(getText(), (w - fm.stringWidth(getText())) / 2, (h - 3 - fm.getHeight()) / 2 + fm.getAscent());
                g2.dispose();
            }
        };
        b.setFont(b.getFont().deriveFont(Font.BOLD, 12f));
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setRolloverEnabled(true);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setPreferredSize(new Dimension(110, 30));
        return b;
    }

    /** Progress bar painted in the brand colours; indeterminate shows a sliding block. */
    private static final class Bar extends JComponent {
        private int value;
        private boolean indeterminate = true;
        private Color color = WOOD;
        private final Timer animation = new Timer(30, e -> repaint());

        Bar() { animation.start(); }

        void setValue(int v) { value = Math.max(0, Math.min(100, v)); repaint(); }

        void setIndeterminate(boolean b) { indeterminate = b; repaint(); }

        void setColor(Color c) { color = c; repaint(); }

        @Override protected void paintComponent(Graphics g) {
            int w = getWidth(), h = getHeight();
            g.setColor(TRACK);
            g.fillRect(0, 0, w, h);
            g.setColor(color);
            if (indeterminate) {
                int block = w / 4;
                int x = (int) ((System.currentTimeMillis() / 4) % (w + block)) - block;
                g.fillRect(Math.max(0, x), 1, Math.min(w, x + block) - Math.max(0, x), h - 2);
            } else {
                g.fillRect(0, 1, w * value / 100, h - 2);
                g.setColor(new Color(255, 255, 255, 60));
                g.fillRect(0, 1, w * value / 100, 1);
            }
            g.setColor(LINE);
            g.drawRect(0, 0, w - 1, h - 1);
        }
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
                bar.setColor(BAD);
                status.setForeground(BAD);
                status.setText("Installation failed — your previous files were restored");
                detail.setText("<html><body style='width:380px'>" + escape(result.message())
                        + "<br>Start Minecraft again to see the details.</body></html>");
            } else {
                bar.setColor(OK);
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
