package org.vosk.livesubtitle;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/** A speech recognizer that shows words while they are spoken. Used on one thread. */
interface LiveCaptions extends Closeable {
    interface Listener {
        /** Text that will not change any more. */
        void onText(String forFile, String forOverlay) throws IOException;

        /** What seems to follow, until the next call. */
        void onPartial(String text);
    }

    void accept(short[] samples, int count, Listener listener) throws IOException;

    void finish(Listener listener) throws IOException;

    /** All words so far with their punctuation, or null if the recognizer writes none. */
    List<BookFormatter.Word> punctuatedWords();

    @Override
    void close();
}
