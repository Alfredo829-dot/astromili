package com.alfredo.astromili;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/** Guarda en la galería: Pictures/AstroCam (JPEG alta calidad y PNG opcional). */
final class Saver {
    static Uri save(Context ctx, Bitmap bmp, String name, boolean png, String description) throws Exception {
        String mime = png ? "image/png" : "image/jpeg";
        String file = name + (png ? ".png" : ".jpg");
        Bitmap.CompressFormat fmt = png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, file);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AstroCam");
            v.put(MediaStore.Images.ImageColumns.DESCRIPTION, description);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = ctx.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception("No se pudo crear el archivo");
            try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                if (!bmp.compress(fmt, png ? 100 : 96, os)) throw new Exception("Error al comprimir");
            }
            v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, v, null, null);
            return uri;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "AstroCam");
            dir.mkdirs();
            File f = new File(dir, file);
            try (FileOutputStream os = new FileOutputStream(f)) { bmp.compress(fmt, png ? 100 : 96, os); }
            MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, new String[]{mime}, null);
            return Uri.fromFile(f);
        }
    }
}
