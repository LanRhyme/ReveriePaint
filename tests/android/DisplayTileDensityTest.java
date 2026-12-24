// SPDX-License-Identifier: GPL-3.0-or-later
// Run with scripts/test_tile_density_android.sh on a device or emulator.

import android.graphics.Bitmap;
import android.graphics.Color;
import com.reverie.paint.core.DisplayTileCopier;
import com.reverie.paint.model.DisplayTileGrid;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class DisplayTileDensityTest {
    private static Bitmap buffer(int w, int h, int dpi) {
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bitmap.setDensity(dpi);
        bitmap.eraseColor(Color.MAGENTA);
        return bitmap;
    }

    private static void check(int border) {
        DisplayTileCopier copier = new DisplayTileCopier();
        // Include a one-pixel tail, interior gutters, transparency, and a pre-filled destination.
        DisplayTileGrid grid = new DisplayTileGrid(1025, 1031, 512, border);
        Bitmap expected = buffer(grid.getWidth(), grid.getHeight(), 420);
        int[] pixels = new int[expected.getWidth() * expected.getHeight()];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = i % 7 == 0 ? Color.TRANSPARENT : 0xff000000 | (i & 0xffffff);
        }
        expected.setPixels(pixels, 0, grid.getWidth(), 0, 0, grid.getWidth(), grid.getHeight());
        AtomicReferenceArray<Bitmap> tiles = new AtomicReferenceArray<>(grid.getTileCount());
        for (int y = 0; y < grid.getRows(); y++) {
            for (int x = 0; x < grid.getCols(); x++) {
                int i = grid.tileIndex(x, y);
                int w = grid.bufferWidth(x);
                int h = grid.bufferHeight(y);
                Bitmap source = buffer(w, h, 420);
                int offset = (grid.bufferTop(y) * grid.getWidth()) + grid.bufferLeft(x);
                source.setPixels(pixels, offset, grid.getWidth(), 0, 0, w, h);
                Bitmap spare = buffer(w, h, i % 2 == 0 ? 396 : 444);
                copier.copy(source, spare);
                if (!source.sameAs(spare)) throw new AssertionError("Tile copy changed pixels at " + i);
                // Poison the gutters so any overlap in the snapshot is observable.
                spare.eraseColor(Color.MAGENTA);
                int start = grid.tileTop(y) * grid.getWidth() + grid.tileLeft(x);
                spare.setPixels(pixels, start, grid.getWidth(), grid.tileLeft(x) - grid.bufferLeft(x),
                        grid.tileTop(y) - grid.bufferTop(y), grid.tileWidth(x), grid.tileHeight(y));
                tiles.set(i, spare);
            }
        }
        Bitmap snapshot = buffer(grid.getWidth(), grid.getHeight(), 420);
        copier.compose(grid, tiles, snapshot);
        if (!expected.sameAs(snapshot)) throw new AssertionError("Snapshot mismatch for border " + border);
    }

    public static void main(String[] args) {
        check(1);
        check(2);
        System.out.println("Display tile density tests passed");
    }
}
