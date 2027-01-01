// SPDX-License-Identifier: GPL-3.0-or-later
import com.reverie.paint.desktop.core.ReverieCoreBridge;
import com.reverie.paint.desktop.files.DocumentFiles;
import java.nio.file.Files;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.jetbrains.skia.Bitmap;

/** Compile with JDK 17 and run with the unpacked portable runtime and its lib/* classpath. */
public final class DesktopPreviewSmoke {
    private static final int W = 32, H = 24, INK = 0xff316bc2;

    private static void check(boolean ok, String step) {
        if (!ok) throw new AssertionError(step);
    }

    public static void main(String[] args) throws Exception {
        var library = System.mapLibraryName("reverie_desktop");
        check(ReverieCoreBridge.class.getResource("/" + library) != null, "Missing " + library);
        try (var bitmap = new Bitmap()) {
            check(bitmap.allocN32Pixels(4, 4, false), "Skiko allocation");
            bitmap.erase(INK);
            check(bitmap.getColor(2, 2) == INK, "Skiko rendering");
        }
        var core = ReverieCoreBridge.INSTANCE;
        var files = DocumentFiles.INSTANCE;
        var dir = Files.createTempDirectory("Reverie smoke ");
        var project = dir.resolve("Drawing.revp");
        var png = dir.resolve("Drawing.png");
        try {
            check(core.newDocument(W, H, -1, "Ink", "Paper"), "New document");
            check(core.beginStroke(4.5f, 12.5f, 1, INK, 6, ReverieCoreBridge.ROUND, 0, 0), "Pen down");
            check(core.moveStroke(new float[]{26.5f, 12.5f, 1}, 1, null, null) && core.endStroke(), "Stroke");
            var expected = new int[W * H];
            check(core.render(expected) && expected[12 * W + 16] == INK && expected[0] == -1, "Paint");
            check(core.undo() && core.pick(16, 12) == -1, "Undo");
            check(core.redo() && core.pick(16, 12) == INK, "Redo");
            files.save(project.toFile());
            core.closeDocument();
            check(files.open(project.toFile()), "Open saved REVP");
            var actual = new int[W * H];
            check(core.render(actual) && Arrays.equals(expected, actual), "REVP pixels");
            files.export(png.toFile(), null, null);
            var image = ImageIO.read(png.toFile());
            check(image != null && image.getWidth() == W && image.getHeight() == H, "PNG dimensions");
            check(Arrays.equals(expected, image.getRGB(0, 0, W, H, null, 0, W)), "PNG pixels");
            System.out.println("OK " + library + ", Skiko, stroke, undo/redo, REVP and PNG");
        } finally {
            core.closeDocument();
            Files.deleteIfExists(png);
            Files.deleteIfExists(project);
            Files.delete(dir);
        }
    }
}
