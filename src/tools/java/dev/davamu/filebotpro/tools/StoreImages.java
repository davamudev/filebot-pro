package dev.davamu.filebotpro.tools;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import javax.imageio.ImageIO;

import org.imgscalr.Scalr;
import org.imgscalr.Scalr.Method;
import org.imgscalr.Scalr.Mode;

/**
 * Renders the logo in the sizes that a package for the Microsoft Store needs
 *
 * usage: StoreImages &lt;logo.png&gt; &lt;folder&gt;
 */
public class StoreImages {

	public static void main(String[] args) throws Exception {
		BufferedImage logo = ImageIO.read(Paths.get(args[0]).toFile());
		Path folder = Files.createDirectories(Paths.get(args[1]));

		for (int scale : new int[] { 100, 125, 150, 200, 400 }) {
			write(logo, folder, "StoreLogo.scale-" + scale, 50, scale, 0);
			write(logo, folder, "Square44x44Logo.scale-" + scale, 44, scale, 0.1);
			write(logo, folder, "Square150x150Logo.scale-" + scale, 150, scale, 0.2);
		}

		// Start menu and taskbar: unplated is without a square in the accent color behind the logo
		for (int size : new int[] { 16, 20, 24, 30, 32, 36, 40, 48, 60, 64, 72, 80, 96, 256 }) {
			for (String form : List.of("", "_altform-unplated", "_altform-lightunplated")) {
				write(logo, folder, "Square44x44Logo.targetsize-" + size + form, size, 100, 0);
			}
		}
	}

	private static void write(BufferedImage logo, Path folder, String name, int size, int scale, double margin) throws IOException {
		int width = Math.round(size * scale / 100f);
		int inner = (int) Math.round(width * (1 - 2 * margin));

		BufferedImage image = new BufferedImage(width, width, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.drawImage(Scalr.resize(logo, Method.ULTRA_QUALITY, Mode.FIT_EXACT, inner, inner), (width - inner) / 2, (width - inner) / 2, null);
		g.dispose();
		ImageIO.write(image, "png", folder.resolve(name + ".png").toFile());
	}

}
