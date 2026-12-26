import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.*;
import javax.imageio.ImageIO;

/** Export the test captures after mvn test. Optional argument is the local satr-font project. */
class Boards {
    static BufferedImage image(String name) throws Exception {
        return ImageIO.read(new File("build/" + name + ".png"));
    }

    static BufferedImage page(int width, int height) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        return out;
    }

    static Graphics2D graphics(BufferedImage b) {
        Graphics2D g = b.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g;
    }

    public static void main(String[] args) throws Exception {
        for (String language : new String[] {"ar", "en"}) {
            BufferedImage sheet = page(1520, 820);
            Graphics2D g = graphics(sheet);
            g.setColor(new Color(0xDCE0E9));
            g.fillRect(0, 0, 1520, 820);
            int x = language.equals("ar") ? 1144 : 16;
            for (String screen : new String[] {"1-welcome", "5-home", "6-words", "8-gate"}) {
                g.drawImage(image("screens/" + language + "-" + screen), x, 20, 360, 780, null);
                x += language.equals("ar") ? -376 : 376;
            }
            g.dispose();
            ImageIO.write(sheet, "png", new File("docs/screens-" + language + ".png"));
        }
        Files.copy(Path.of("build/service-preview.png"), Path.of("docs/bars.png"), StandardCopyOption.REPLACE_EXISTING);
        BufferedImage icon = page(1024, 1024);
        Graphics2D g = graphics(icon);
        g.drawImage(image("app-icon"), 0, 0, null);
        g.dispose();
        ImageIO.write(icon, "png", new File("build/Sater-1024.png"));

        if (args.length == 0) return;
        Path fonts = Path.of(args[0]);
        if (!Files.isRegularFile(fonts.resolve("dist/Sater.ttf")) ||
                Files.mismatch(fonts.resolve("dist/Sater.ttf"), Path.of("build/assets/Sater.ttf")) != -1)
            throw new IllegalArgumentException("Rebuild with --font pointing to the same Sater.ttf before exporting previews");
        Path docs = fonts.resolve("docs");
        Files.copy(Path.of("build/font-preview.png"), docs.resolve("preview.png"), StandardCopyOption.REPLACE_EXISTING);
        Font face = Font.createFont(Font.TRUETYPE_FONT, new File("res/font/strong.ttf"));
        BufferedImage theme = page(1080, 1920);
        g = graphics(theme);
        g.drawImage(icon, 438, 300, 204, 204, null);
        g.setColor(new Color(0x26365E));
        g.setFont(face.deriveFont(78f));
        String title = "Sater   ·   ساتر";
        g.drawString(title, (1080 - g.getFontMetrics().stringWidth(title)) / 2, 636);
        g.drawImage(image("font-preview"), 0, 792, null);
        g.dispose();
        ImageIO.write(theme, "jpg", docs.resolve("theme-preview.jpg").toFile());
        BufferedImage small = page(285, 74);
        g = graphics(small);
        g.drawImage(icon, 6, 6, 62, 62, null);
        g.setColor(new Color(0x26365E));
        g.setFont(face.deriveFont(34f));
        g.drawString("Sater  ·  ساتر", 82, 49);
        g.dispose();
        ImageIO.write(small, "png", docs.resolve("theme-small.png").toFile());
    }
}
