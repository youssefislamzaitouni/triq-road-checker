package ma.emsi.triq.util;

import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;

/** Conversion between OpenCV Mat and Swing BufferedImage. */
public final class ImageUtils {

    private ImageUtils() {
    }

    public static BufferedImage toBufferedImage(Mat mat) {
        Mat src = mat;
        int type = BufferedImage.TYPE_BYTE_GRAY;
        if (mat.channels() == 3) {
            type = BufferedImage.TYPE_3BYTE_BGR;
        } else if (mat.channels() == 4) {
            src = new Mat();
            Imgproc.cvtColor(mat, src, Imgproc.COLOR_BGRA2BGR);
            type = BufferedImage.TYPE_3BYTE_BGR;
        }
        BufferedImage img = new BufferedImage(src.cols(), src.rows(), type);
        byte[] data = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
        src.get(0, 0, data);
        return img;
    }
}
