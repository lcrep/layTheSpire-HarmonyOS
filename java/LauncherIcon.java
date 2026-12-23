import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.Path;

/** Crop a square from the centre of the supplied header at its original resolution. */
class LauncherIcon {
    public static void main(String[] args) throws Exception {
        BufferedImage header = ImageIO.read(Path.of(args[0]).toFile());
        if (header == null || header.getWidth() < header.getHeight()) {
            throw new IllegalArgumentException("Expected a landscape JPG or PNG");
        }
        int side = header.getHeight();
        int left = (header.getWidth() - side) / 2;
        BufferedImage icon = header.getSubimage(left, 0, side, side);
        if (!ImageIO.write(icon, "png", Path.of(args[1]).toFile())) throw new Exception("PNG output failed");
        System.out.println("Header " + header.getWidth() + "x" + side + " -> icon " + side + "x" + side + ", left " + left);
    }
}
