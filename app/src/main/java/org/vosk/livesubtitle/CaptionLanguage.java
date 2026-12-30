package org.vosk.livesubtitle;

import android.content.Context;

import java.io.File;

/** Spoken languages offered by the live caption screen, each with its small VOSK model and its TinyASR model. */
enum CaptionLanguage {
    POLISH("Polski", "pl", "vosk-model-small-pl-0.22", "pl", "pl-cs-sk"),
    ENGLISH("Angielski", "en-US", null, "en", "en-ru-uk"), // bundled in the :models module
    GERMAN("Niemiecki", "de", "vosk-model-small-de-0.15", "de", "fr-de"),
    SPANISH("Hiszpański", "es", "vosk-model-small-es-0.42", "es", "en-es-it-pt"),
    FRENCH("Francuski", "fr", "vosk-model-small-fr-0.22", "fr", "fr-de"),
    ITALIAN("Włoski", "it", "vosk-model-small-it-0.22", "it", "en-es-it-pt"),
    PORTUGUESE("Portugalski", "pt", "vosk-model-small-pt-0.3", "pt", "en-es-it-pt"),
    DUTCH("Niderlandzki", "nl", "vosk-model-small-nl-0.22", "nl", "nl-sv-no-da-is-af"),
    CZECH("Czeski", "cs", "vosk-model-small-cs-0.4-rhasspy", "cs", "pl-cs-sk"),
    UKRAINIAN("Ukraiński", "uk", "vosk-model-small-uk-v3-small", "uk", "en-ru-uk"),
    RUSSIAN("Rosyjski", "ru", "vosk-model-small-ru-0.22", "ru", "en-ru-uk");

    final String label;
    final String code;
    private final String archive;
    final String tinyCode;
    final String tinyPack;

    CaptionLanguage(String label, String code, String archive, String tinyCode, String tinyPack) {
        this.label = label;
        this.code = code;
        this.archive = archive;
        this.tinyCode = tinyCode;
        this.tinyPack = tinyPack;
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
