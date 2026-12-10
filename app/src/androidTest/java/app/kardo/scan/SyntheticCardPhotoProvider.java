package app.kardo.scan;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Test-APK-only provider. Generates fixtures in memory and never reads device photos.
 * Uses only platform/Java classes because this provider runs outside the instrumented process.
 */
public final class SyntheticCardPhotoProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new FileNotFoundException("Generated fixtures are read only");
        }
        final byte[] bytes;
        String kind = uri.getLastPathSegment();
        if ("blank".equals(kind) || "front".equals(kind) || "back".equals(kind)) {
            bytes = image(kind);
        } else if ("unreadable".equals(kind)) {
            bytes = new byte[] {0, 1, 2, 3, 4};
        } else {
            throw new FileNotFoundException("Unknown generated fixture");
        }

        final ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createPipe();
        } catch (IOException error) {
            Arrays.fill(bytes, (byte) 0);
            FileNotFoundException failure = new FileNotFoundException("Could not create fixture pipe");
            failure.initCause(error);
            throw failure;
        }
        Thread writer = new Thread(() -> {
            try (OutputStream stream = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                stream.write(bytes);
            } catch (IOException ignored) {
                // Cancellation can close the read end before writing finishes.
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }, "generated-card-photo");
        writer.setDaemon(true);
        writer.start();
        return pipe[0];
    }

    private static byte[] image(String kind) {
        Bitmap photo = Bitmap.createBitmap(1_000, 630, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(photo);
            canvas.drawColor(Color.WHITE);
            Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
            ink.setColor(Color.BLACK);
            ink.setTypeface(Typeface.MONOSPACE);
            ink.setTextSize(58f);
            if ("front".equals(kind)) {
                canvas.drawText("4111 1111 1111 1111", 108f, 310f, ink);
                ink.setTextSize(38f);
                canvas.drawText("VALID THRU 12/31", 110f, 420f, ink);
                canvas.drawText("RATNAKAR RAVADA", 110f, 505f, ink);
            } else if ("back".equals(kind)) {
                ink.setTextSize(46f);
                canvas.drawText("CVV 007", 650f, 390f, ink);
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!photo.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw new IllegalStateException("Could not encode generated fixture");
            }
            return output.toByteArray();
        } finally {
            photo.recycle();
        }
    }
}
