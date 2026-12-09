package mapstyle.routing;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import javax.imageio.ImageIO;

/**
 * A tile pyramid, in the layout of {@link ComponentTiles}, of a class per sea tile: the drawing of
 * {@link SeaTiles}' pyramids. Zoomed out, a pixel takes the class most of its classed
 * tiles have.
 */
final class SeaClassTiles
{
	private SeaClassTiles()
	{
	}

	/** An indexed colour model: index 0 transparent, then each colour at {@code alpha}. */
	static IndexColorModel model(int[] rgb, int alpha)
	{
		int n = rgb.length + 1;
		byte[] r = new byte[n], g = new byte[n], b = new byte[n], a = new byte[n];
		for (int i = 1; i < n; i++)
		{
			r[i] = (byte) (rgb[i - 1] >> 16);
			g[i] = (byte) (rgb[i - 1] >> 8);
			b[i] = (byte) rgb[i - 1];
			a[i] = (byte) alpha;
		}
		return new IndexColorModel(4, n, r, g, b, a);
	}

	/**
	 * Every tile of the pyramid under {@code directory} with a classed tile in it, by path
	 * ({@code directory/[p1/]z/x/y.png}), from {@code squares}: per plane and map square ({@link #key}), a
	 * class + 1 per tile, 0 for none.
	 */
	static SortedMap<String, byte[]> pyramid(String directory, Map<Long, byte[]> squares, IndexColorModel model)
	{
		SortedMap<String, byte[]> files = new TreeMap<>();
		for (int z = ComponentTiles.NATIVE_ZOOM; z >= ComponentTiles.MIN_ZOOM; z--)
		{
			int span = 1 << (ComponentTiles.NATIVE_ZOOM - z);
			Set<Long> wanted = new HashSet<>();
			for (long square : squares.keySet())
			{
				wanted.add(key(plane(square), Math.floorDiv(sx(square) - ComponentTiles.ORIGIN_X, span),
					Math.floorDiv(sy(square) - ComponentTiles.ORIGIN_Y, span)));
			}
			for (long tile : wanted)
			{
				byte[] png = render(squares, plane(tile), sx(tile), sy(tile), z, model);
				if (png != null)
				{
					int plane = plane(tile);
					files.put(directory + "/" + (plane == 0 ? "" : "p" + plane + "/") + z + "/" + sx(tile) + "/" + sy(tile) + ".png", png);
				}
			}
		}
		return files;
	}

	/** Tile (c, r) at zoom z, or null when it has no sea. */
	private static byte[] render(Map<Long, byte[]> squares, int plane, int c, int r, int z, IndexColorModel model)
	{
		int size = ComponentTiles.SIZE, span = 1 << (ComponentTiles.NATIVE_ZOOM - z);
		double perPixel = (double) (64 * span) / size;
		int x0 = (ComponentTiles.ORIGIN_X + c * span) * 64, y0 = (ComponentTiles.ORIGIN_Y + r * span) * 64;
		BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY, model);
		var raster = image.getRaster();
		boolean any = false;
		int block = Math.max(1, (int) perPixel);
		int[] tally = new int[model.getMapSize()];
		for (int py = 0; py < size; py++)
		{
			for (int px = 0; px < size; px++)
			{
				int value;
				if (block == 1)
				{
					value = at(squares, plane, x0 + (int) Math.floor((px + 0.5) * perPixel), y0 + (int) Math.floor((size - py - 0.5) * perPixel));
				}
				else
				{
					// The class most of the pixel's sea tiles have
					java.util.Arrays.fill(tally, 0);
					int bx = x0 + px * block, by = y0 + (size - py - 1) * block;
					for (int dy = 0; dy < block; dy++)
					{
						for (int dx = 0; dx < block; dx++)
						{
							tally[at(squares, plane, bx + dx, by + dy)]++;
						}
					}
					value = 0;
					for (int i = 1; i < tally.length; i++)
					{
						if (tally[i] > tally[value] || value == 0 && tally[i] > 0) value = i;
					}
				}
				if (value != 0)
				{
					raster.setSample(px, py, 0, value);
					any = true;
				}
			}
		}
		if (!any)
		{
			return null;
		}
		try
		{
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ImageIO.write(image, "png", out);
			return out.toByteArray();
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
	}

	/** The class + 1 at a tile, or 0 where there is no sea. */
	private static int at(Map<Long, byte[]> squares, int plane, int wx, int wy)
	{
		byte[] square = squares.get(key(plane, wx >> 6, wy >> 6));
		return square == null ? 0 : square[(wy & 63) * 64 + (wx & 63)];
	}

	static long key(int plane, int x, int y)
	{
		return ((long) plane << 40) | ((long) (x & 0xFFFFF) << 20) | (y & 0xFFFFF);
	}

	private static int plane(long key)
	{
		return (int) (key >>> 40);
	}

	private static int sx(long key)
	{
		return (int) ((key >>> 20) & 0xFFFFF);
	}

	private static int sy(long key)
	{
		return (int) (key & 0xFFFFF);
	}
}
