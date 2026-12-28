// SPDX-License-Identifier: GPL-2.0-or-later
package de.sfuhrm.schrumpf.business;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FileCallableTest {

    // Little-endian TIFF with one IFD entry for EXIF orientation (6).
    private static final byte[] EXIF = HexFormat.of()
            .parseHex("45786966000049492a0008000000010012010300010000000600000000000000");
    private static final byte[] XMP = "http://ns.adobe.com/xap/1.0/\0"
            .getBytes(StandardCharsets.US_ASCII);

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void preservesExifWhenResizingJpeg() throws Exception {
        File input = createJpeg(XMP, EXIF);

        File output = resize(input, null);

        assertArrayEquals(EXIF, firstApp1(output));
        assertDimensions(output);
    }

    @Test
    public void resizesAnImageEvenWhenItsMetadataIsUnreadable() throws Exception {
        File output = resize(createJpeg(2, XMP), null);

        assertDimensions(output);
    }

    @Test
    public void doesNotCopyOtherApp1Metadata() throws Exception {
        File input = createJpeg(XMP);

        File output = resize(input, null);

        assertNull(firstApp1(output));
        assertDimensions(output);
    }

    @Test
    public void convertsJpegWithExifToPng() throws Exception {
        File output = resize(createJpeg(EXIF), "png");

        assertTrue(output.getName().endsWith(".png"));
        assertDimensions(output);
    }

    private File createJpeg(byte[]... app1Payloads) throws IOException {
        return createJpeg(0, app1Payloads);
    }

    private File createJpeg(int insertAt, byte[]... app1Payloads) throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        BufferedImage image = new BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB);
        assertTrue(ImageIO.write(image, "jpeg", jpeg));
        byte[] original = jpeg.toByteArray();
        if (insertAt == 0) {
            ByteBuffer header = ByteBuffer.wrap(original);
            assertEquals(0xffe0, Short.toUnsignedInt(header.getShort(2)));
            insertAt = 4 + Short.toUnsignedInt(header.getShort(4));
        }

        File input = folder.newFile("image.jpg");
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(input.toPath()))) {
            out.write(original, 0, insertAt);
            for (byte[] payload : app1Payloads) {
                out.writeShort(0xffe1);
                out.writeShort(payload.length + 2);
                out.write(payload);
            }
            out.write(original, insertAt, original.length - insertAt);
        }
        return input;
    }

    private File resize(File input, String format) throws Exception {
        ResizeBean resize = new ResizeBean();
        resize.setChange(true);
        resize.setPreferredWidth(8);
        resize.setPreferredHeight(6);

        FormatBean outputFormat = new FormatBean();
        outputFormat.setChange(format != null);
        outputFormat.setFileFormatName(format);

        NamingBean naming = new NamingBean();
        naming.setHasDirectory(true);
        File outputDirectory = folder.newFolder();
        naming.setDirectory(outputDirectory.getPath());
        new FileCallable(input, resize, outputFormat, naming).call();

        File[] outputs = outputDirectory.listFiles();
        assertEquals(1, outputs.length);
        return outputs[0];
    }

    private static void assertDimensions(File output) throws IOException {
        BufferedImage image = ImageIO.read(output);
        assertEquals(8, image.getWidth());
        assertEquals(6, image.getHeight());
    }

    private static byte[] firstApp1(File jpeg) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(jpeg)) {
            assertEquals(0xffd8, in.readUnsignedShort());
            int marker;
            while ((marker = in.readUnsignedShort()) != 0xffda) {
                int length = in.readUnsignedShort() - 2;
                if (marker == 0xffe1) {
                    byte[] payload = new byte[length];
                    in.readFully(payload);
                    return payload;
                }
                in.skipBytes(length);
            }
            return null;
        }
    }
}
