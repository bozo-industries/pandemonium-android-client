package page.claras.pandemonium;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.json.JSONObject;

final class PersonalLifePhoto {
    static final int MAX_BYTES = 192_000;
    private static final int MAX_INPUT = 24 * 1024 * 1024;
    private static final int MAX_DIMENSION = 1600;

    static JSONObject read(ContentResolver resolver, Uri source) throws Exception {
        if (!"content".equals(source.getScheme())) throw new IOException("Invalid image source");
        byte[] sourceBytes;
        try (InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IOException("Missing image");
            sourceBytes = readBounded(input, MAX_INPUT);
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.length, bounds);
        if (bounds.outWidth < 1 || bounds.outHeight < 1) throw new IOException("Invalid image");
        Matrix transform = orientation(sourceBytes, bounds.outMimeType);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > MAX_DIMENSION * 2) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap = BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.length, options);
        if (bitmap == null) throw new IOException("Invalid image");
        try {
            int largest = Math.max(bitmap.getWidth(), bitmap.getHeight());
            if (largest > MAX_DIMENSION) {
                float scale = (float) MAX_DIMENSION / largest;
                transform.postScale(scale, scale);
            }
            if (!transform.isIdentity()) {
                Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
                if (oriented != bitmap) bitmap.recycle();
                bitmap = oriented;
            }
            if ("image/png".equals(bounds.outMimeType)) {
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, png) && png.size() <= MAX_BYTES) {
                    return payload("image/png", png.toByteArray());
                }
            }
            byte[] encoded = encode(bitmap);
            return payload("image/jpeg", encoded);
        } finally {
            bitmap.recycle();
        }
    }

    private static Matrix orientation(byte[] source, String mime) throws IOException {
        Matrix result = new Matrix();
        if (!"image/jpeg".equals(mime)) return result;
        int orientation = new ExifInterface(new ByteArrayInputStream(source))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: result.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: result.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: result.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: result.setRotate(90); result.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: result.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: result.setRotate(-90); result.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_270: result.setRotate(-90); break;
            default: break;
        }
        return result;
    }

    private static byte[] encode(Bitmap source) throws IOException {
        Bitmap bitmap = source;
        try {
            while (true) {
                for (int quality : new int[]{90, 75, 58}) {
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw new IOException("Image encoding failed");
                    if (output.size() <= MAX_BYTES) return output.toByteArray();
                }
                if (Math.max(bitmap.getWidth(), bitmap.getHeight()) < 512) throw new IOException("Image too large");
                Bitmap smaller = Bitmap.createScaledBitmap(bitmap, Math.max(1, bitmap.getWidth() * 3 / 4),
                    Math.max(1, bitmap.getHeight() * 3 / 4), true);
                if (bitmap != source) bitmap.recycle();
                bitmap = smaller;
            }
        } finally {
            if (bitmap != source) bitmap.recycle();
        }
    }

    private static JSONObject payload(String mime, byte[] bytes) throws Exception {
        return new JSONObject().put("mimeType", mime).put("dataBase64", Base64.encodeToString(bytes, Base64.NO_WRAP));
    }

    static byte[] readBounded(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > maxBytes) throw new IOException("Input too large");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }
}
