package org.vosk.livesubtitle;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import java.io.File;

/** The optional model for {@link BookTranscriber}: NVIDIA Parakeet TDT 0.6B v3, 25 European languages. */
final class BookModel {
    static final String URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
            + "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2";
    static final int DOWNLOAD_MEGABYTES = 490;

    /** The model takes about 1 GB while it works, too much for phones with 4 GB or less. */
    private static final long MIN_MEMORY = 5_000_000_000L;

    private BookModel() {}

    static boolean isSupported(Context context) {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        return Build.SUPPORTED_64_BIT_ABIS.length > 0 && "arm64-v8a".equals(Build.SUPPORTED_64_BIT_ABIS[0])
                && memory.totalMem >= MIN_MEMORY;
    }

    static File directory(Context context) {
        return new File(context.getFilesDir(), "models/book");
    }

    static boolean isReady(Context context) {
        return directory(context).isDirectory();
    }
}
