package et.edu.dbu.iams.desktop.ui;

import javafx.scene.image.Image;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Generates crisp multi-resolution IAMS window icons matching the dark-slate/blue-teal
 * brand mark so the taskbar and title bars show the IAMS logo instead of the Java coffee cup.
 */
public final class AppIconFactory {

    private static final int[] SIZES = {16, 32, 48, 64, 128};
    private static volatile List<Image> cachedIcons;

    private AppIconFactory() {
    }

    public static List<Image> getIcons() {
        List<Image> local = cachedIcons;
        if (local == null) {
            synchronized (AppIconFactory.class) {
                local = cachedIcons;
                if (local == null) {
                    local = generateIcons();
                    cachedIcons = local;
                }
            }
        }
        return local;
    }

    public static void applyIcons(Stage stage) {
        if (stage == null) {
            return;
        }
        List<Image> icons = getIcons();
        if (!icons.isEmpty()) {
            stage.getIcons().setAll(icons);
        }
    }

    private static List<Image> generateIcons() {
        List<Image> result = new ArrayList<>(SIZES.length);
        for (int size : SIZES) {
            try {
                BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = img.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

                    float radius = size * 0.28f;
                    GradientPaint gp = new GradientPaint(
                            0, 0, new Color(0x3b, 0x82, 0xf6),
                            size, size, new Color(0x14, 0xb8, 0xa6));
                    g.setPaint(gp);
                    g.fill(new RoundRectangle2D.Float(0, 0, size, size, radius, radius));

                    g.setColor(Color.WHITE);
                    int fontSize = Math.max(8, Math.round(size * 0.48f));
                    g.setFont(new Font("SansSerif", Font.BOLD, fontSize));
                    FontMetrics fm = g.getFontMetrics();
                    String text = "IA";
                    int tx = (size - fm.stringWidth(text)) / 2;
                    int ty = (size - fm.getHeight()) / 2 + fm.getAscent();
                    g.drawString(text, tx, ty);
                } finally {
                    g.dispose();
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(img, "png", out);
                result.add(new Image(new ByteArrayInputStream(out.toByteArray())));
            } catch (Exception ignored) {
                // Skip size gracefully if headless font rendering fails.
            }
        }
        return List.copyOf(result);
    }
}
