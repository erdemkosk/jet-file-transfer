package com.mycompany.filetransferwithui.helpers;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
import java.util.Map;
import javafx.scene.image.Image;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;

/** Turns a URL into a QR code drawn straight onto a JavaFX image. */
public final class QrCodeHelper {

    private QrCodeHelper() {
    }

    /**
     * @param text what the phone camera should read
     * @param size the side of the square image, in pixels
     * @return the QR code, or null if it could not be encoded
     */
    public static Image create(String text, int size) {
        if (text == null || text.isEmpty() || size <= 0) {
            return null;
        }

        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        // A phone reads this from a screen at arm's length, so the lowest
        // correction level keeps the modules as large as possible.
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L);
        hints.put(EncodeHintType.MARGIN, 1);

        try {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints);
            WritableImage image = new WritableImage(matrix.getWidth(), matrix.getHeight());
            PixelWriter pixels = image.getPixelWriter();
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    // Dark on white: cameras cope badly with an inverted code.
                    pixels.setArgb(x, y, matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF);
                }
            }
            return image;
        } catch (WriterException | IllegalArgumentException ex) {
            return null;
        }
        // A missing zxing cannot be caught here: this method's own catch
        // clause names a zxing type, so resolving it is what fails. The
        // caller guards against that instead.
    }
}
