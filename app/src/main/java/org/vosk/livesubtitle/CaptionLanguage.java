package org.vosk.livesubtitle;

import android.content.Context;

import java.io.File;

/** Spoken languages offered by the live caption screen, each with its small VOSK model. */
enum CaptionLanguage {
    POLISH("Polski", "pl", "vosk-model-small-pl-0.22"),
    ENGLISH("Angielski", "en-US", null), // bundled in the :models module
    GERMAN("Niemiecki", "de", "vosk-model-small-de-0.15"),
    SPANISH("Hiszpański", "es", "vosk-model-small-es-0.42"),
    FRENCH("Francuski", "fr", "vosk-model-small-fr-0.22"),
    ITALIAN("Włoski", "it", "vosk-model-small-it-0.22"),
    PORTUGUESE("Portugalski", "pt", "vosk-model-small-pt-0.3"),
    DUTCH("Niderlandzki", "nl", "vosk-model-small-nl-0.22"),
    CZECH("Czeski", "cs", "vosk-model-small-cs-0.4-rhasspy"),
    UKRAINIAN("Ukraiński", "uk", "vosk-model-small-uk-v3-small"),
    RUSSIAN("Rosyjski", "ru", "vosk-model-small-ru-0.22");

    final String label;
    final String code;
    private final String archive;

    CaptionLanguage(String label, String code, String archive) {
        this.label = label;
        this.code = code;
        this.archive = archive;
    }

    boolean isBundled() {
        return archive == null;
    }

    String url() {
        return "https://alphacephei.com/vosk/models/" + archive + ".zip";
    }

    /** Only exists once a download has been completely unpacked. */
    File directory(Context context) {
        return new File(context.getFilesDir(), "models/" + code);
    }

    boolean isReady(Context context) {
        return isBundled() || directory(context).isDirectory();
    }

    @Override
    public String toString() {
        return label;
    }
}
