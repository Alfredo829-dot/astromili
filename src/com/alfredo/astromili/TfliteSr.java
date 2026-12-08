package com.alfredo.astromili;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import com.alfredo.astromili.core.Upscaler;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import org.tensorflow.lite.Interpreter;

/** ESRGAN 4x (TensorFlow Lite, en el cel, sin internet). Entrada 50x50 → 200x200. */
final class TfliteSr implements Upscaler.TileModel, AutoCloseable {
    private final Interpreter interp;
    private final ByteBuffer in, out;
    private final FloatBuffer inF, outF;

    TfliteSr(Context ctx) throws Exception {
        AssetFileDescriptor fd = ctx.getAssets().openFd("esrgan.tflite");
        MappedByteBuffer model;
        try (FileInputStream is = new FileInputStream(fd.getFileDescriptor())) {
            model = is.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
        }
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));
        interp = new Interpreter(model, o);
        in = ByteBuffer.allocateDirect(50 * 50 * 3 * 4).order(ByteOrder.nativeOrder()); inF = in.asFloatBuffer();
        out = ByteBuffer.allocateDirect(200 * 200 * 3 * 4).order(ByteOrder.nativeOrder()); outF = out.asFloatBuffer();
    }
    @Override public int tileIn() { return 50; }
    @Override public int scale() { return 4; }
    @Override public void run(float[] src, float[] dst) {
        inF.clear(); inF.put(src); in.rewind(); out.rewind();
        interp.run(in, out);
        outF.clear(); outF.get(dst);
    }
    @Override public void close() { interp.close(); }
}
